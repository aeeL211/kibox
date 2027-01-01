#include "AssetManagerHook.h"

#include <android/log.h>
#include <cstring>

#include "JniHook/JniHook.h"

namespace {
constexpr const char *kKiboxTag = "KIBOX";
constexpr const char *kAudienceNetworkDir = "audience_network";
constexpr size_t kAudienceNetworkDirLen = 16;
constexpr const char *kAudienceNetworkPrefix = "audience_network/";
constexpr size_t kAudienceNetworkPrefixLen = 17;
constexpr const char *kAudienceNetworkDex = "audience_network.dex";

const char *skipLeadingSlashes(const char *path) {
    if (path == nullptr) {
        return nullptr;
    }
    while (*path == '/') {
        ++path;
    }
    return path;
}

bool isAudienceNetworkDir(const char *path) {
    path = skipLeadingSlashes(path);
    if (path == nullptr) {
        return false;
    }
    size_t len = strlen(path);
    while (len > 0 && path[len - 1] == '/') {
        --len;
    }
    return len == kAudienceNetworkDirLen &&
           memcmp(path, kAudienceNetworkDir, kAudienceNetworkDirLen) == 0;
}

bool isAudienceNetworkAsset(const char *path) {
    path = skipLeadingSlashes(path);
    if (path == nullptr) {
        return false;
    }
    return strncmp(path, kAudienceNetworkPrefix, kAudienceNetworkPrefixLen) == 0 ||
           strcmp(path, kAudienceNetworkDex) == 0;
}
}  // namespace

HOOK_JNI(jobjectArray, nativeList, JNIEnv *env, jclass clazz, jlong assetManager, jstring path) {
    if (path != nullptr) {
        const char *pathChars = env->GetStringUTFChars(path, nullptr);
        if (pathChars == nullptr) {
            return nullptr;
        }
        const bool blocked = isAudienceNetworkDir(pathChars);
        if (blocked) {
            __android_log_print(ANDROID_LOG_INFO, kKiboxTag,
                                "Blocked audience_network asset listing; dex will not load");
        }
        env->ReleaseStringUTFChars(path, pathChars);
        if (blocked) {
            jclass stringClass = env->FindClass("java/lang/String");
            if (stringClass == nullptr) {
                env->ExceptionClear();
                return nullptr;
            }
            jobjectArray empty = env->NewObjectArray(0, stringClass, nullptr);
            env->DeleteLocalRef(stringClass);
            return empty;
        }
    }
    return orig_nativeList(env, clazz, assetManager, path);
}

HOOK_JNI(jlong, nativeOpenAsset, JNIEnv *env, jclass clazz, jlong assetManager, jstring fileName,
         jint accessMode) {
    if (fileName != nullptr) {
        const char *nameChars = env->GetStringUTFChars(fileName, nullptr);
        if (nameChars == nullptr) {
            return 0;
        }
        const bool blocked = isAudienceNetworkAsset(nameChars);
        if (blocked) {
            __android_log_print(ANDROID_LOG_INFO, kKiboxTag,
                                "Blocked audience_network asset open: %s", nameChars);
        }
        env->ReleaseStringUTFChars(fileName, nameChars);
        if (blocked) {
            return 0;
        }
    }
    return orig_nativeOpenAsset(env, clazz, assetManager, fileName, accessMode);
}

HOOK_JNI(jobject, nativeOpenAssetFd, JNIEnv *env, jclass clazz, jlong assetManager,
         jstring fileName, jlongArray outOffsets) {
    if (fileName != nullptr) {
        const char *nameChars = env->GetStringUTFChars(fileName, nullptr);
        if (nameChars == nullptr) {
            return nullptr;
        }
        const bool blocked = isAudienceNetworkAsset(nameChars);
        if (blocked) {
            __android_log_print(ANDROID_LOG_INFO, kKiboxTag,
                                "Blocked audience_network asset fd open: %s", nameChars);
        }
        env->ReleaseStringUTFChars(fileName, nameChars);
        if (blocked) {
            return nullptr;
        }
    }
    return orig_nativeOpenAssetFd(env, clazz, assetManager, fileName, outOffsets);
}

void AssetManagerHook::init(JNIEnv *env) {
    const char *className = "android/content/res/AssetManager";
    orig_nativeList = nullptr;
    orig_nativeOpenAsset = nullptr;
    orig_nativeOpenAssetFd = nullptr;
    JniHook::HookJniFun(env, className, "nativeList",
                        "(JLjava/lang/String;)[Ljava/lang/String;",
                        (void *) new_nativeList, (void **) (&orig_nativeList), true);
    JniHook::HookJniFun(env, className, "nativeOpenAsset", "(JLjava/lang/String;I)J",
                        (void *) new_nativeOpenAsset, (void **) (&orig_nativeOpenAsset), true);
    JniHook::HookJniFun(env, className, "nativeOpenAssetFd",
                        "(JLjava/lang/String;[J)Landroid/os/ParcelFileDescriptor;",
                        (void *) new_nativeOpenAssetFd, (void **) (&orig_nativeOpenAssetFd), true);
    __android_log_print(ANDROID_LOG_INFO, kKiboxTag,
                        "AssetManager hooks installed: list=%d open=%d openFd=%d",
                        orig_nativeList != nullptr ? 1 : 0,
                        orig_nativeOpenAsset != nullptr ? 1 : 0,
                        orig_nativeOpenAssetFd != nullptr ? 1 : 0);
}
