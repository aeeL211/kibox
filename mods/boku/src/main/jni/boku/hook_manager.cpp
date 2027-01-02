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

#ifdef BOKU_HOOK_DEBUG
constexpr bool kDebugHook = true;
#else
constexpr bool kDebugHook = false;
#endif

}  // namespace

// kihook must be initialized once before the first hook. Multi mode is used
// because every proxy here always calls its original through Target::orig. The
// cost equals unique mode, but the library still accepts and chains two
// installs on one address instead of failing. Shared mode is not used because
// its proxies must use KIHOOK_CALL_PREV and KIHOOK_STACK_SCOPE.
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
  // libkihook_nothing.so is not bundled. All targets live in libraries that
  // are already loaded and never unloaded, so hooks do not depend on it.
  LOGI("dlopen monitor not used");
  return true;
}

bool installHook(Target& entry, void* replacement) {
  if (!entry.addr) {
    LOGE("Target not found: %s.%s", entry.cls, entry.name);
    return false;
  }
  // Two files can name the same method. The target remembers its first install
  // so the multi chain does not call the same proxy twice.
  if (entry.installed) return true;
  if (!initializeHooks()) return false;

  void* stub = kihook_hook_func_addr_2(entry.addr, replacement, &entry.orig,
                                           KIHOOK_HOOK_WITH_MULTI_MODE);
  if (!stub) {
    int code = kihook_get_errno();
    LOGE("Hook failed: %s.%s (kihook %d: %s)", entry.cls, entry.name, code,
         kihook_to_errmsg(code));
    return false;
  }
  entry.stub = stub;
  entry.installed = true;
  countInstalled.fetch_add(1, std::memory_order_relaxed);
  return true;
}

int countHookInstalled() {
  return countInstalled.load(std::memory_order_relaxed);
}

bool installProbeHook(void* address, void* replacement, void** original,
                      const char* name) {
  if (!address) {
    LOGE("Probe not found: %s", name);
    return false;
  }
  if (!replacement || !original) {
    LOGE("Probe invalid: %s", name);
    return false;
  }
  // The probe is installed only once, so do not chain the same proxy twice.
  if (*original) return true;
  if (!initializeHooks()) return false;

  void* stub = kihook_hook_func_addr_2(address, replacement, original,
                                           KIHOOK_HOOK_WITH_MULTI_MODE);
  if (!stub) {
    int code = kihook_get_errno();
    LOGE("Probe failed: %s (kihook %d: %s)", name, code,
         kihook_to_errmsg(code));
    return false;
  }
  return true;
}
