



#include "IO.h"
#include "Log.h"

jmethodID getAbsolutePathMethodId;

list<IO::RelocateInfo> relocate_rule;

const char *replace(const char *str, const char *src, const char *dst) {
    const char *pos = str;
    int count = 0;
    while ((pos = strstr(pos, src))) {
        count++;
        pos += strlen(src);
    }

    size_t lengthSrc = strlen(src);
    size_t lengthDst = strlen(dst);
    size_t result_len = strlen(str) + 1;
    if (lengthDst > lengthSrc)
        result_len += (lengthDst - lengthSrc) * count;

    char *result = (char *) malloc(result_len);
    if (!result)
        return str;
    memset(result, 0, result_len);

    const char *left = str;
    const char *right = nullptr;

    while ((right = strstr(left, src))) {
        strncat(result, left, right - left);
        strcat(result, dst);
        right += strlen(src);
        left = right;
    }
    strcat(result, left);
    return result;
}

const char *IO::redirectPath(const char *__path) {
    
    if (strstr(__path, "resource-cache")) {
        ALOGD("Blocking resource-cache path: %s", __path);
        return "/dev/null";
    }
    
    
    if (strstr(__path, "@idmap")) {
        ALOGD("Blocking idmap path: %s", __path);
        return "/dev/null";
    }
    
    
    if (strstr(__path, "systemui") && (strstr(__path, ".frro") || strstr(__path, "-accent-") || strstr(__path, "-dynamic-") || strstr(__path, "-neutral-"))) {
        ALOGD("Blocking systemui problematic path: %s", __path);
        return "/dev/null";
    }
    
    
    if (strstr(__path, "data@resource-cache@")) {
        ALOGD("Blocking data@resource-cache@ pattern: %s", __path);
        return "/dev/null";
    }
    
    
    if (strstr(__path, ".frro")) {
        ALOGD("Blocking .frro file: %s", __path);
        return "/dev/null";
    }
    
    
    if (strstr(__path, "systemui")) {
        ALOGD("Blocking systemui path: %s", __path);
        return "/dev/null";
    }

    const char *bestTarget = nullptr;
    const char *bestRelocate = nullptr;
    size_t bestLength = 0;
    for (const IO::RelocateInfo &info : relocate_rule) {
        if (!strstr(__path, info.targetPath) || strstr(__path, "/blackbox/"))
            continue;
        // Redirects overlap (/sdcard and /sdcard/Android/data/<pkg>), so the
        // longest matching prefix wins instead of the first rule added.
        size_t length = strlen(info.targetPath);
        if (!bestTarget || length > bestLength) {
            bestTarget = info.targetPath;
            bestRelocate = info.relocatePath;
            bestLength = length;
        }
    }
    if (bestTarget)
        return replace(__path, bestTarget, bestRelocate);
    return __path;
}

jstring IO::redirectPath(JNIEnv *env, jstring path) {




    return BoxCore::redirectPathString(env, path);
}

jobject IO::redirectPath(JNIEnv *env, jobject path) {






    return BoxCore::redirectPathFile(env, path);
}

void IO::addRule(const char *targetPath, const char *relocatePath) {
    IO::RelocateInfo info{};
    info.targetPath = targetPath;
    info.relocatePath = relocatePath;
    relocate_rule.push_back(info);
}

void IO::init(JNIEnv *env) {
    jclass tmpFile = env->FindClass("java/io/File");
    if (tmpFile == nullptr) {
        ALOGE("java/io/File not found");
        return;
    }
    getAbsolutePathMethodId = env->GetMethodID(tmpFile, "getAbsolutePath", "()Ljava/lang/String;");
    env->DeleteLocalRef(tmpFile);
}
