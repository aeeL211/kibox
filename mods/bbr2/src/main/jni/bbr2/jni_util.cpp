#include "jni_util.h"

#include "jni_bridge.h"
#include "log.h"

EnvScope::EnvScope() {
  if (!attachJni(&env_, &release_)) {
    env_ = nullptr;
    release_ = false;
  }
}

EnvScope::~EnvScope() {
  if (!release_ || !env_) return;
  JavaVM* vm = findVmJava();
  if (vm) vm->DetachCurrentThread();
}

void clearException(JNIEnv* env, const char* context) {
  if (!env || !env->ExceptionCheck()) return;
  env->ExceptionClear();
  LOGW("JNI exception cleared: %s", context ? context : "without context");
}
