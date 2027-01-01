#include <jni.h>
#include <pthread.h>
#include <unistd.h>

#include "hook_manager.h"
#include "hooks.h"
#include "info.h"
#include "jni_bridge.h"
#include "log.h"
#include "mod.h"
#include "toast.h"
#include "utils.hpp"

#if !defined(__aarch64__)
#error "Only arm64-v8a is supported"
#endif

namespace {

void* worker(void*) {
  LOGI("Worker started");
  recordEnvironment();
  installCrashLog();

  // The menu asks isGameLibraryLoaded() before showing the feature list, so
  // this wait also marks that libmain.so is available.
  for (int i = 0; i < 120 && !isLibraryLoaded("libmain.so"); i++) {
    sleep(1);
  }

  installBbr2Hooks();
  if (countHookInstalled() > 0) installCrashProbe();
  // libmain and its companion libraries finish loading before this point, so
  // the module table is captured again so crash frames can be named.
  refreshModules();
  LOGI("Hooks installed: %d", countHookInstalled());
  toastEnter();
  return nullptr;
}

}  // namespace

void setupMod(JavaVM* vm, JNIEnv* env) {
  (void)env;
  setVmJava(vm);

  // The library is loaded in every process that uses the container engine, but
  // the worker belongs to the game process. Starting it here, from the entry
  // point Java calls, keeps the launcher and the other guests free of a worker
  // that would wait two minutes for libmain.so.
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
