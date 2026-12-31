#include "jni.hpp"

#include "boku/jni_cache.h"
#include "boku/jni_util.h"

void setHtmlText(JNIEnv *env, jobject view, const char *text) {
  const ClassMethod *html = cacheHtml(env);
  const ClassMethod *textView = cacheTextView(env);
  if (!view || !html || !html->method || !textView || !textView->method) return;

  LocalRef<jstring> jText(env, env->NewStringUTF(text));
  if (!jText) {
    clearException(env, "Html.fromHtml string");
    return;
  }
  LocalRef<jobject> spanned(
      env, env->CallStaticObjectMethod(html->klass, html->method, jText.get()));
  if (!spanned) {
    clearException(env, "Html.fromHtml");
    return;
  }
  env->CallVoidMethod(view, textView->method, spanned.get());
  clearException(env, "TextView.setText");
}
