#ifndef ANDROID_MOD_MENU_JNI_HPP
#define ANDROID_MOD_MENU_JNI_HPP

#include <jni.h>

// Sets a TextView from plain text through Html.fromHtml, so existing callers
// can keep passing inline HTML.
void setHtmlText(JNIEnv *env, jobject view, const char *text);

#endif  // ANDROID_MOD_MENU_JNI_HPP
