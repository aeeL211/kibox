#include "hook_manager.h"

#include <kihook.h>

#include <atomic>
#include <mutex>

#include "log.h"

namespace {

std::atomic<int> countInstalled{0};
std::atomic<bool> hookReady{false};
// kihook keeps its own init result, so a failure here is permanent. It is
// remembered so later hooks do not try again and do not flood logcat with the
// same message.
std::atomic<bool> hookFail{false};

// Only one thread may call kihook_init. The flags above handle the fast
// path; this lock closes the race when the first two callers arrive together.
std::mutex keyInit;

#ifdef BBR2_HOOK_DEBUG
constexpr bool kDebugHook = true;
#else
constexpr bool kDebugHook = false;
#endif

}  // namespace

// kihook must be initialized once before the first hook. Multi mode is used
// because every proxy here calls its original through the pointer the caller
// owns. The cost equals unique mode, but the library still accepts and chains
// two installs on one address instead of failing. Shared mode is not used
// because its proxies must use KIHOOK_CALL_PREV and KIHOOK_STACK_SCOPE.
bool initializeHooks() {
  if (hookReady.load(std::memory_order_acquire)) return true;
  if (hookFail.load(std::memory_order_acquire)) return false;

  std::lock_guard<std::mutex> hold(keyInit);
  if (hookReady.load(std::memory_order_relaxed)) return true;
  if (hookFail.load(std::memory_order_relaxed)) return false;

  int code = kihook_init(KIHOOK_MODE_MULTI, kDebugHook);
  if (code != KIHOOK_ERRNO_OK) {
    hookFail.store(true, std::memory_order_release);
    LOGE("kihook failed to initialize: %d %s", code,
         kihook_to_errmsg(code));
    return false;
  }
  hookReady.store(true, std::memory_order_release);
  LOGI("kihook ready (%s, multi mode)", kihook_get_version());
  // The sh_linker.c patch skips the dlopen monitor because
  // libkihook_nothing.so is not bundled. All hook sites live in libraries
  // that are already loaded and never unloaded, so hooks do not depend on it.
  LOGI("dlopen monitor not used");
  return true;
}

bool installAddrHook(uintptr_t address, void* replacement, void** original,
                     const char* name) {
  const char* label = name ? name : "unnamed";
  if (!address) {
    LOGE("Hook address not found: %s", label);
    return false;
  }
  if (!replacement || !original) {
    LOGE("Hook invalid: %s", label);
    return false;
  }
  // A hook site is installed only once, so do not chain the same proxy twice.
  if (*original) return true;
  if (!initializeHooks()) return false;

  void* stub = kihook_hook_func_addr_2(
      reinterpret_cast<void*>(address), replacement, original,
      KIHOOK_HOOK_WITH_MULTI_MODE);
  if (!stub) {
    int code = kihook_get_errno();
    LOGE("Hook failed: %s (kihook %d: %s)", label, code,
         kihook_to_errmsg(code));
    return false;
  }
  countInstalled.fetch_add(1, std::memory_order_relaxed);
  return true;
}

int countHookInstalled() {
  return countInstalled.load(std::memory_order_relaxed);
}

bool installProbeHook(void* address, void* replacement, void** original,
                      const char* name) {
  const char* label = name ? name : "unnamed";
  if (!address) {
    LOGE("Probe not found: %s", label);
    return false;
  }
  if (!replacement || !original) {
    LOGE("Probe invalid: %s", label);
    return false;
  }
  // The probe is installed only once, so do not chain the same proxy twice.
  if (*original) return true;
  if (!initializeHooks()) return false;

  void* stub = kihook_hook_func_addr_2(address, replacement, original,
                                           KIHOOK_HOOK_WITH_MULTI_MODE);
  if (!stub) {
    int code = kihook_get_errno();
    LOGE("Probe failed: %s (kihook %d: %s)", label, code,
         kihook_to_errmsg(code));
    return false;
  }
  return true;
}
