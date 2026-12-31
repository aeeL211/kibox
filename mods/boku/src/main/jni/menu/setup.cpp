#include "boku/jni_cache.h"
#include "boku/jni_util.h"
#include "boku/log.h"
#include "boku/mod.h"
#include "menu/menu.hpp"
#include "utils.hpp"

namespace {

int registerNativeMethods(JNIEnv *env, const char *name,
                          JNINativeMethod *methods, int count) {
  LocalRef<jclass> clazz(env, env->FindClass(name));
  if (!clazz) {
    clearException(env, "FindClass menu");
    return JNI_ERR;
  }
  if (env->RegisterNatives(clazz.get(), methods, count) != 0) {
    clearException(env, "RegisterNatives menu");
    return JNI_ERR;
  }
  return JNI_OK;
}

}  // namespace

int registerBridge(JNIEnv *env) {
  JNINativeMethod methods[] = {
      {"init",
       "(Landroid/content/Context;Landroid/widget/TextView;"
       "Landroid/widget/TextView;)V",
       reinterpret_cast<void *>(initMenu)},
      {"loadIcon", "()Ljava/lang/String;",
       reinterpret_cast<void *>(getMenuIcon)},
      {"loadIconSource", "()Ljava/lang/String;",
       reinterpret_cast<void *>(getMenuIconSource)},
      {"loadFeatureList", "()[Ljava/lang/String;",
       reinterpret_cast<void *>(getFeatureList)},
      {"loadSettingsList", "()[Ljava/lang/String;",
       reinterpret_cast<void *>(getSettingsList)},
      {"isGameLibraryLoaded", "()Z", reinterpret_cast<void *>(isGameLibLoaded)},
      {"loadPlayerList", "()Ljava/lang/String;",
       reinterpret_cast<void *>(getPlayerList)},
      {"loadPlayerPosition", "()Ljava/lang/String;",
       reinterpret_cast<void *>(getPlayerPosition)},
      {"kickPlayer", "(Ljava/lang/String;Ljava/lang/String;Z)Z",
       reinterpret_cast<void *>(kickPlayer)},
      {"takeoverHost", "(Ljava/lang/String;)Z",
       reinterpret_cast<void *>(takeoverHost)},
      {"disbandRoom", "()Z", reinterpret_cast<void *>(disbandRoom)},
      {"copyPlayerSkin", "(Ljava/lang/String;Ljava/lang/String;)Z",
       reinterpret_cast<void *>(copyPlayerSkin)},
      {"copyPlayerAvatar", "(Ljava/lang/String;Ljava/lang/String;)Z",
       reinterpret_cast<void *>(copyPlayerAvatar)},
      {"visitPlayer", "(Ljava/lang/String;Ljava/lang/String;)Z",
       reinterpret_cast<void *>(visitPlayer)},
      {"followPlayer", "(Ljava/lang/String;Ljava/lang/String;)Z",
       reinterpret_cast<void *>(followPlayer)},
      {"stopFollowPlayer", "()Z", reinterpret_cast<void *>(stopFollowPlayer)},
      {"explosionAura", "(Ljava/lang/String;Ljava/lang/String;Z)Z",
       reinterpret_cast<void *>(explosionAura)},
      {"stopExplosionAura", "()Z", reinterpret_cast<void *>(stopExplosionAura)},
  };

  return registerNativeMethods(
      env, "aeeL/mods/natives/Bridge", methods,
      static_cast<int>(sizeof(methods) / sizeof(methods[0])));
}

int registerFeatures(JNIEnv *env) {
  JNINativeMethod methods[] = {
      {"change", "(IIZ)V", reinterpret_cast<void *>(changeFeatureValue)},
  };
  return registerNativeMethods(
      env, "aeeL/mods/natives/Features", methods,
      static_cast<int>(sizeof(methods) / sizeof(methods[0])));
}

int registerLog(JNIEnv *env) {
  JNINativeMethod methods[] = {
      {"init", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Z)V",
       reinterpret_cast<void *>(logNativeInit)},
      {"closeForRotation", "()V",
       reinterpret_cast<void *>(logNativeCloseForRotation)},
      {"reopen", "(Ljava/lang/String;)V",
       reinterpret_cast<void *>(logNativeReopen)},
      {"debugCrash", "(I)V", reinterpret_cast<void *>(logNativeDebugCrash)},
  };
  return registerNativeMethods(
      env, "aeeL/mods/natives/LogNative", methods,
      static_cast<int>(sizeof(methods) / sizeof(methods[0])));
}

extern "C" JNIEXPORT void JNICALL
Java_aeeL_mods_BootstrapKt_nativeStart(JNIEnv *env, jclass) {
  JavaVM *vm = nullptr;
  if (env->GetJavaVM(&vm) != JNI_OK) return;
  // The engine owns JNI_OnLoad because the container loads this library in
  // every process. The menu starts only when Bootstrap calls this, which is
  // after the game process exists and the Unity activity is up.
  setupMod(vm, env);

  // The menu classes exist only when an APK merged with the template loads this
  // library. If the library is injected into the stock game, they are not
  // registered. The hooks must still run with their default switches, so the
  // code logs a failed registration and does not abort loading.
  bool menuRegistered = true;
  if (registerBridge(env) != 0) menuRegistered = false;
  if (registerFeatures(env) != 0) menuRegistered = false;
  if (registerLog(env) != 0) menuRegistered = false;
  // Helper classes are bound after registration. If the menu classes are
  // missing, each cache entry fails on its own and its caller uses the safe
  // path without JNI.
  prepareJniCache(env);
  if (!menuRegistered)
    LOGI("Menu class not registered, features run without a menu");
}
