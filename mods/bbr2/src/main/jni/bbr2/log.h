#pragma once

#include <jni.h>

// File logging is optional: -DBBR2_LOG=OFF drops every log call and the crash
// handler, producing the smallest .so.
#ifdef BBR2_LOG

void printLog(char level, const char* file, const char* fmt, ...);

// Path, header fields and debug flag come from Java after System.loadLibrary.
// The crash handler is installed here, before ShadowHook and before any hook.
void logNativeInit(JNIEnv* env, jclass, jstring path, jstring headerPrefix,
                   jstring headerSuffix, jboolean debug);
void logNativeCloseForRotation(JNIEnv* env, jclass);
void logNativeReopen(JNIEnv* env, jclass, jstring path);
void logNativeDebugCrash(JNIEnv* env, jclass, jint type);

// Refreshes the executable module table. The crash handler resolves offsets
// only against this table, never through the linker.
void refreshModules();

// Refreshes the module table and installs the signal handlers. The first call
// comes from logNativeInit; main.cpp calls it again before ShadowHook so the
// chain ends at the existing handler instead of the default action.
void installCrashLog();

// Records the caller of abort() and __stack_chk_fail() so the next SIGABRT
// names the code that decided to kill the process. Call after ShadowHook is
// ready.
void installCrashProbe();

// Path opened by logNativeInit, or nullptr before the first init.
const char* logFilePath();

#ifndef __FILE_NAME__
#define __FILE_NAME__ __FILE__
#endif

#define LOGD(...) printLog('D', __FILE_NAME__, __VA_ARGS__)
#define LOGI(...) printLog('I', __FILE_NAME__, __VA_ARGS__)
#define LOGW(...) printLog('W', __FILE_NAME__, __VA_ARGS__)
#define LOGE(...) printLog('E', __FILE_NAME__, __VA_ARGS__)

#else

inline void logNativeInit(JNIEnv*, jclass, jstring, jstring, jstring,
                          jboolean) {}
inline void logNativeCloseForRotation(JNIEnv*, jclass) {}
inline void logNativeReopen(JNIEnv*, jclass, jstring) {}
inline void logNativeDebugCrash(JNIEnv*, jclass, jint) {}
inline void installCrashLog() {}
inline void refreshModules() {}
inline void installCrashProbe() {}
inline const char* logFilePath() { return nullptr; }

#define LOGD(...) ((void)0)
#define LOGI(...) ((void)0)
#define LOGW(...) ((void)0)
#define LOGE(...) ((void)0)

#endif
