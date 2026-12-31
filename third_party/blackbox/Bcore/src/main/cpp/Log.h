#include <android/log.h>

#define TAG "NativeCore"

// KIBOX_RELEASE is set by the CMake build. Debug logs sit on the IO and
// class-loader hook paths, so they are compiled out instead of being formatted
// and dropped at runtime.
#ifdef KIBOX_RELEASE
#define log_print_debug(...) ((void) 0)
#else
#define log_print_debug(...) __android_log_print(ANDROID_LOG_DEBUG, TAG, __VA_ARGS__)
#endif

#define log_print_error(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

#define ALOGE(...) log_print_error(__VA_ARGS__)
#define ALOGD(...) log_print_debug(__VA_ARGS__)

#ifndef SPEED_LOG_H
#define SPEED_LOG_H 1

#endif
