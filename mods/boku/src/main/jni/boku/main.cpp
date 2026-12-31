#include <jni.h>
#include <pthread.h>
#include <unistd.h>

#include "hook_manager.h"
#include "hooks/hooks.h"
#include "il2cpp_api.h"
#include "info.h"
#include "jni_bridge.h"
#include "log.h"
#include "mod.h"
#include "targets.h"
#include "toast.h"
#include "utils.hpp"

#if !defined(__aarch64__)
#error "Only arm64-v8a is supported"
#endif

namespace {

void* worker(void*) {
  LOGI("Worker started");
  // setupMod caches the activity class before this thread starts; the short
  // wait stays as a fallback for the rare load order that loses it.
  for (int i = 0; i < 10 && !klassUnityPlayer(); i++) usleep(100000);
  recordEnvironment();
  if (!initializeTargets()) return nullptr;

  // The menu asks IsGameLibLoaded() before showing the feature list, so this
  // wait also marks that libil2cpp.so is available.
  for (int i = 0; i < 120 && !isLibraryLoaded("libil2cpp.so"); i++) {
    sleep(1);
  }
  sleep(2);

  if (!bindApi()) {
    LOGE("IL2CPP API not found");
    return nullptr;
  }
  // ShadowHook installs its own SIGSEGV/SIGBUS handler for write protection.
  // The mod crash handler is installed first. ShadowHook is then initialized
  // after Unity has installed its handler, so the chain is
  // bytesig -> mod log -> Unity handler. The probes are installed after the
  // module table used to resolve them is captured.
  installCrashLog();
  // Initialization failure does not stop the mod. Each hook logs its own
  // failure, read-only field features keep working, and the game is left on
  // vanilla behavior.
  if (initializeHooks()) installCrashProbe();
  // libil2cpp and its companion libraries finish loading before this point,
  // so the module table is captured again so later crash frames can be named.
  refreshModules();
  LOGI("IL2CPP API bound");

  void* domain = nullptr;
  for (int i = 0; i < 60 && !(domain = apiIl2cpp().domain()); i++) {
    sleep(1);
  }
  if (!domain) {
    LOGE("IL2CPP domain not ready");
    return nullptr;
  }

  LOGI("Domain ready, scan starting");
  apiIl2cpp().attach(domain);
  int found = scan();
  LOGI("Scan complete: %d of %d methods found", found, T_COUNT);

  installIapHook();
  installMultiplayerHook();
  installChatHook();
  installTextFormatHook();
  installSensitiveHook();
  installTextInputHook();
  installProfileHook();
  installPasswordHook();
  installSkinRangeHook();
  installAboutHook();
  findLocalPlayerFields();
  installHandHook();
  installFoodHook();
  installPrivacyHook();
  findActionFields();
  installWeaponHook();
  installEffectsHook();
  installKnockbackHook();
  installFecesHook();
  installSkinHook();
  installSlotHook();
  installSpoofHook();
  installRoomHook();
  installWorldHook();
  installPlayerHook();
  refreshModules();
  LOGI("Hooks installed: %d", countHookInstalled());
  toastEnter();
  return nullptr;
}

}  // namespace

void setupMod(JavaVM* vm, JNIEnv* env) {
  setVmJava(vm);
  if (env) saveKlassUnityPlayer(env);

  // The library is loaded in every process that uses the container engine, but
  // the scan belongs to the game process. Starting it here, from the entry
  // point Java calls, keeps the launcher and the other guests free of a worker
  // that would wait two minutes for libil2cpp.
  static bool started = false;
  if (started) return;
  started = true;
  pthread_t t;
  if (pthread_create(&t, nullptr, worker, nullptr) == 0) {
    pthread_detach(t);
  } else {
    LOGE("Failed to create thread");
  }
}

__attribute__((constructor)) static void onLoad() { LOGI("Library loaded"); }
