#include "jni_cache.h"

#include <atomic>
#include <mutex>

namespace {

std::mutex cacheKey;

jclass getClass(JNIEnv* env, const char* name) {
  jclass local = env->FindClass(name);
  if (!local) {
    env->ExceptionClear();
    return nullptr;
  }
  auto global = static_cast<jclass>(env->NewGlobalRef(local));
  env->DeleteLocalRef(local);
  if (!global) env->ExceptionClear();
  return global;
}

jmethodID getStaticMethod(JNIEnv* env, jclass klass, const char* name,
                          const char* mark) {
  if (!klass) return nullptr;
  jmethodID method = env->GetStaticMethodID(klass, name, mark);
  if (!method) env->ExceptionClear();
  return method;
}

jmethodID getMethod(JNIEnv* env, jclass klass, const char* name,
                    const char* mark) {
  if (!klass) return nullptr;
  jmethodID method = env->GetMethodID(klass, name, mark);
  if (!method) env->ExceptionClear();
  return method;
}

ToastClass toast = {};
std::atomic<bool> toastReady{false};

ClassMethod html = {};
std::atomic<bool> htmlReady{false};

ClassMethod textView = {};
std::atomic<bool> textViewReady{false};

jclass klassStringGlobal = nullptr;
std::atomic<bool> stringReady{false};

}  // namespace

jclass klassString(JNIEnv* env) {
  if (stringReady.load(std::memory_order_acquire)) return klassStringGlobal;
  if (!env) return nullptr;
  std::lock_guard<std::mutex> hold(cacheKey);
  if (!stringReady.load(std::memory_order_relaxed)) {
    klassStringGlobal = getClass(env, "java/lang/String");
    stringReady.store(true, std::memory_order_release);
  }
  return klassStringGlobal;
}

const ToastClass* cacheToast(JNIEnv* env) {
  if (toastReady.load(std::memory_order_acquire))
    return toast.klass ? &toast : nullptr;
  if (!env) return nullptr;
  std::lock_guard<std::mutex> hold(cacheKey);
  if (!toastReady.load(std::memory_order_relaxed)) {
    toast.klass = getClass(env, "android/widget/Toast");
    toast.create =
        getStaticMethod(env, toast.klass, "makeText",
                        "(Landroid/content/Context;Ljava/lang/CharSequence;I)"
                        "Landroid/widget/Toast;");
    toast.show = getMethod(env, toast.klass, "show", "()V");
    toastReady.store(true, std::memory_order_release);
  }
  return toast.klass ? &toast : nullptr;
}

const ClassMethod* cacheHtml(JNIEnv* env) {
  if (htmlReady.load(std::memory_order_acquire))
    return html.klass ? &html : nullptr;
  if (!env) return nullptr;
  std::lock_guard<std::mutex> hold(cacheKey);
  if (!htmlReady.load(std::memory_order_relaxed)) {
    html.klass = getClass(env, "android/text/Html");
    html.method = getStaticMethod(env, html.klass, "fromHtml",
                                  "(Ljava/lang/String;)Landroid/text/Spanned;");
    htmlReady.store(true, std::memory_order_release);
  }
  return html.klass ? &html : nullptr;
}

const ClassMethod* cacheTextView(JNIEnv* env) {
  if (textViewReady.load(std::memory_order_acquire))
    return textView.klass ? &textView : nullptr;
  if (!env) return nullptr;
  std::lock_guard<std::mutex> hold(cacheKey);
  if (!textViewReady.load(std::memory_order_relaxed)) {
    textView.klass = getClass(env, "android/widget/TextView");
    textView.method = getMethod(env, textView.klass, "setText",
                                "(Ljava/lang/CharSequence;)V");
    textViewReady.store(true, std::memory_order_release);
  }
  return textView.klass ? &textView : nullptr;
}

void prepareJniCache(JNIEnv* env) {
  if (!env) return;
  klassString(env);
  cacheToast(env);
  cacheHtml(env);
  cacheTextView(env);
}
