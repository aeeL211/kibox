#include "menu/menu.hpp"

#include "bbr2/feature_registry.h"
#include "menu/feature_list.hpp"

void initMenu(JNIEnv *env, jobject thiz, jobject ctx, jobject title,
              jobject subtitle) {
  (void)thiz;
  (void)ctx;
  setHtmlText(env, title, "BBR2 Menu 1.0");
  setHtmlText(env, subtitle, "Beach Buggy Racing 2");
}

jstring getMenuIcon(JNIEnv *env, jobject thiz) {
  (void)thiz;
  // Stock menu icon, used until the user picks their own image source. The
  // 144x144 PNG below is converted to base64 as is.
  return env->NewStringUTF(
      "iVBORw0KGgoAAAANSUhEUgAAAJAAAACQCAYAAADnRuK4AAACaUlEQVR42u3dMUrDUBjAcSMi"
      "FFzs0mI3Hb1BryA4S8GrdOhVBA/gBdxE3B3t1lKXClIpuNTFMa/w9KUvSX+/"
      "Mdqi6Z8vfNjG4iBg0O1sDuDXbLkuyo4fOjX8h4AQEAJCQOyjInbbGo8unbUWm9y/"
      "mkC4hCEgBAQCIssWFrttfa9WzmaDHJ+cJNnOTCBcwhAQAkJAEOko9gGL+XuWH/"
      "TqZpTkeT6m09LjTy/P+/XKf36VHu6f9UwgXMIQEAICAVGrLSyX0PZ0en4e9Tyh7x8Gvn/"
      "vtjMTCAEhIAQEAsIWtnUbGkZuW7YzEwgBISAQEALCFmY7M4FwCQMBISAEhC0sVuhzW7k+"
      "hxV6/"
      "qvILSzW22Jdevyi3zGBQEAICAEhINjB38L8LckEAgEhIASEgGCXW1iu7SzVPRUxgRAQAkJAI"
      "CDquYVVfQ/Dqt9JiAmEgBAQAgIB0awtrOq7ZNRN6Oe/vY47PyYQLmEgIASEgLCFpWU72/"
      "77Nn07M4EQEAJCQAgI6raFpdrOcm1PtjMTCAEhIAQEAqIdW1jsdha6A3wqoXcS2s5MIASEgB"
      "AQCIh2b2EhVf+/rbq9c7Ip25kJhIAQEAJCQNDWLSyXpnyuLdd/"
      "izaBEBACQkAICGxhtjMTCAEhIBAQAsIWZjtLddeRu4dHEwiXMBAQAkJA2ML483aW6q4jVb/"
      "z0ARCQAgIAYGAsIW1Q67tyQRCQAgIAYGAaMoW1j/"
      "rlR5fzN+"
      "dzQYJvY4mEC5hCAgBgYCoWDHodjYxDxiPLp21Fpvcv5pAuIQhIAQEAqLSLSz0hdjtjHabLde"
      "FCYRLGAJCQCAgEvgBR+qDIvx9JwQAAAAASUVORK5CYII=");
}

jstring getMenuIconSource(JNIEnv *env, jobject thiz) {
  (void)env;
  (void)thiz;

  // Optional custom icon source: an image URL or a
  // "data:image/<type>;base64,<data>" string. Returning nullptr keeps the
  // stock image from getMenuIcon().
  return nullptr;
}

jobjectArray getSettingsList(JNIEnv *env, jobject activityObject) {
  (void)activityObject;
  return settingList(env);
}

jobjectArray getFeatureList(JNIEnv *env, jobject context) {
  (void)context;
  return featureList(env);
}

// Each switch only writes a value. The hook reads it on every call, so no hook
// is installed or removed while a feature is changed.
void changeFeatureValue(JNIEnv *env, jclass clazz, jint featureNumber,
                        jint value, jboolean enabled) {
  (void)env;
  (void)clazz;
  applyFeatureChange(featureNumber, enabled, value);
}
