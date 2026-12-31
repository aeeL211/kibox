#include "NativeLibraryHook.h"

#include <android/log.h>
#include <cstdio>
#include <cstring>

#include "JniHook/JniHook.h"

namespace {
constexpr const char *kKiboxTag = "KIBOX";

// Java System.loadLibrary callers for these libraries tolerate a missing
// library: Crashlytics falls back to Java-only crash reporting and Firebase
// Sessions disables the DataStore shared counter. Everything else in the game
// ABI is required by Unity, PairIP, Discord or Firebase App.
constexpr const char *kBlockedLibraries[] = {
        "libcrashlytics.so",
        "libcrashlytics-common.so",
        "libcrashlytics-handler.so",
        "libcrashlytics-trampoline.so",
        "libdatastore_shared_counter.so",
};

bool isBlockedLibrary(const char *filename) {
    if (filename == nullptr) {
        return false;
    }
    const char *basename = strrchr(filename, '/');
    basename = basename != nullptr ? basename + 1 : filename;
    for (const char *blocked : kBlockedLibraries) {
        if (strcmp(basename, blocked) == 0) {
            return true;
        }
    }
    return false;
}
}  // namespace

HOOK_JNI(jstring, nativeLoad, JNIEnv *env, jclass clazz, jstring filename, jobject classLoader,
         jclass callerClass) {
    if (filename == nullptr) {
        return orig_nativeLoad(env, clazz, filename, classLoader, callerClass);
    }
    const char *filenameChars = env->GetStringUTFChars(filename, nullptr);
    if (filenameChars == nullptr) {
        return nullptr;
    }
    const bool blocked = isBlockedLibrary(filenameChars);
    if (!blocked) {
        env->ReleaseStringUTFChars(filename, filenameChars);
        return orig_nativeLoad(env, clazz, filename, classLoader, callerClass);
    }

    __android_log_print(ANDROID_LOG_INFO, kKiboxTag, "Blocked native library load: %s",
                        filenameChars);
    char error[256];
    snprintf(error, sizeof(error), "KIBOX blocked native library %s", filenameChars);
    env->ReleaseStringUTFChars(filename, filenameChars);

    jstring result = env->NewStringUTF(error);
    if (result == nullptr && !env->ExceptionCheck()) {
        jclass errorClass = env->FindClass("java/lang/UnsatisfiedLinkError");
        if (errorClass != nullptr) {
            env->ThrowNew(errorClass, error);
        }
    }
    return result;
}

void NativeLibraryHook::init(JNIEnv *env) {
    orig_nativeLoad = nullptr;
    JniHook::HookJniFun(env, "java/lang/Runtime", "nativeLoad",
                        "(Ljava/lang/String;Ljava/lang/ClassLoader;Ljava/lang/Class;)Ljava/lang/String;",
                        (void *) new_nativeLoad, (void **) (&orig_nativeLoad), true);
    __android_log_print(ANDROID_LOG_INFO, kKiboxTag, "Runtime.nativeLoad hook installed=%d",
                        orig_nativeLoad != nullptr ? 1 : 0);
}
