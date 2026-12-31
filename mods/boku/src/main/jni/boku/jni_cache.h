#pragma once

#include <jni.h>

// Java classes and methods used by the menu bridge are bound once as global
// references. Name lookups are therefore not repeated on every toast,
// and a missing class is only logged once.

struct ClassMethod {
  jclass klass;
  jmethodID method;
};

struct ToastClass {
  jclass klass;
  jmethodID create;
  jmethodID show;
};

// Fills the cache early, right after the menu entry point registers its
// natives. One class failing does not stop the others; callers check their own
// result.
void prepareJniCache(JNIEnv* env);

jclass klassString(JNIEnv* env);

const ToastClass* cacheToast(JNIEnv* env);
const ClassMethod* cacheHtml(JNIEnv* env);
const ClassMethod* cacheTextView(JNIEnv* env);
