#include "jni_bridge.h"

#include <dlfcn.h>

#include <atomic>

namespace {

std::atomic<JavaVM*> vmSaved{nullptr};

}  // namespace

JavaVM* vmJava() { return vmSaved.load(std::memory_order_acquire); }

void setVmJava(JavaVM* vm) { vmSaved.store(vm, std::memory_order_release); }

jclass klassUnityPlayer() { return nullptr; }

void saveKlassUnityPlayer(JNIEnv* env) { (void)env; }

JavaVM* findVmJava() {
  JavaVM* saved = vmSaved.load(std::memory_order_acquire);
  if (saved) return saved;
  typedef jint (*GetVms)(JavaVM**, jsize, jsize*);
  auto getVm =
      reinterpret_cast<GetVms>(dlsym(RTLD_DEFAULT, "JNI_GetCreatedJavaVMs"));
  if (!getVm) return nullptr;
  JavaVM* vm = nullptr;
  jsize count = 0;
  if (getVm(&vm, 1, &count) != JNI_OK || count < 1) return nullptr;
  vmSaved.store(vm, std::memory_order_release);
  return vm;
}

bool attachJni(JNIEnv** env, bool* release) {
  JavaVM* vm = findVmJava();
  if (!vm) return false;
  *release = false;
  if (vm->GetEnv(reinterpret_cast<void**>(env), JNI_VERSION_1_6) == JNI_OK)
    return true;
  if (vm->AttachCurrentThread(env, nullptr) != JNI_OK) return false;
  *release = true;
  return true;
}
