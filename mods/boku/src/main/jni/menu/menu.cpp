#include "menu/menu.hpp"

#include <cstdint>
#include <mutex>

#include "boku/feature_registry.h"
#include "boku/jni_bridge.h"
#include "boku/jni_util.h"
#include "boku/player_service.h"
#include "menu/feature_list.hpp"

namespace {

// The player list is polled once per second while its section is open. The Java
// string is only rebuilt when the game thread stored a different list, so an
// unchanged room crosses JNI as one cached reference and the menu skips the
// parse.
std::mutex listTextKey;
jstring listText = nullptr;  // Global reference, kept for the process lifetime.
uint32_t listTextVersion = 0;

// The queue copies the text itself, so the Java string borrow only lives for
// the duration of this call.
jboolean enqueueKick(JNIEnv *env, jstring key, jstring name, bool permanent) {
  StringUtf keyText(env, key);
  if (!keyText) return JNI_FALSE;

  StringUtf nameText(env, name);
  const char *playerName = nameText ? nameText.get() : nullptr;
  bool accepted = player::enqueueKick(keyText.get(), playerName, permanent);
  return accepted ? JNI_TRUE : JNI_FALSE;
}

jboolean enqueueTakeover(JNIEnv *env, jstring name) {
  StringUtf nameText(env, name);
  const char *hostName = nameText ? nameText.get() : nullptr;
  return player::enqueueTakeover(hostName) ? JNI_TRUE : JNI_FALSE;
}

jboolean enqueueCopy(JNIEnv *env, jstring key, jstring name) {
  StringUtf keyText(env, key);
  if (!keyText) return JNI_FALSE;

  StringUtf nameText(env, name);
  const char *playerName = nameText ? nameText.get() : nullptr;
  return player::enqueueCopy(keyText.get(), playerName) ? JNI_TRUE : JNI_FALSE;
}

jboolean enqueueCopyAvatar(JNIEnv *env, jstring key, jstring name) {
  StringUtf keyText(env, key);
  if (!keyText) return JNI_FALSE;

  StringUtf nameText(env, name);
  const char *playerName = nameText ? nameText.get() : nullptr;
  return player::enqueueCopyAvatar(keyText.get(), playerName) ? JNI_TRUE
                                                              : JNI_FALSE;
}

jboolean enqueueVisit(JNIEnv *env, jstring key, jstring name) {
  StringUtf keyText(env, key);
  if (!keyText) return JNI_FALSE;

  StringUtf nameText(env, name);
  const char *playerName = nameText ? nameText.get() : nullptr;
  return player::enqueueVisit(keyText.get(), playerName) ? JNI_TRUE : JNI_FALSE;
}

jboolean enqueueFollow(JNIEnv *env, jstring key, jstring name) {
  StringUtf keyText(env, key);
  if (!keyText) return JNI_FALSE;

  StringUtf nameText(env, name);
  const char *playerName = nameText ? nameText.get() : nullptr;
  return player::enqueueFollow(keyText.get(), playerName) ? JNI_TRUE
                                                          : JNI_FALSE;
}

jboolean enqueueAura(JNIEnv *env, jstring key, jstring name, bool heavy) {
  StringUtf keyText(env, key);
  if (!keyText) return JNI_FALSE;

  StringUtf nameText(env, name);
  const char *playerName = nameText ? nameText.get() : nullptr;
  return player::enqueueAura(keyText.get(), playerName, heavy) ? JNI_TRUE
                                                               : JNI_FALSE;
}

}  // namespace

void initMenu(JNIEnv *env, jobject thiz, jobject ctx, jobject title,
              jobject subtitle) {
  (void)thiz;
  saveContext(env, ctx);
  setHtmlText(env, title, "BOKU Menu 1.4");
  setHtmlText(env, subtitle,
              "Pertama kali buat mod menu, totally broken for multiplayer");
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

// The menu only forwards a copy prepared by the game thread, so no IL2CPP
// object is touched from the UI thread.
jstring getPlayerList(JNIEnv *env, jclass clazz) {
  (void)clazz;
  // The poll keeps the game thread's refresh window open even when the cached
  // text is returned.
  player::requestList();

  std::lock_guard<std::mutex> hold(listTextKey);
  if (listText && player::listRevision() == listTextVersion) return listText;

  char text[4096] = {};
  uint32_t version = player::copyList(text, sizeof(text));
  LocalRef<jstring> fresh(env, env->NewStringUTF(text));
  if (!fresh) {
    clearException(env, "NewStringUTF player list");
    return nullptr;
  }
  // The copy is handed to Java as one global reference, so an unchanged list
  // costs no allocation after the first read.
  auto global = static_cast<jstring>(env->NewGlobalRef(fresh.get()));
  if (!global) return fresh.release();
  if (listText) env->DeleteGlobalRef(listText);
  listText = global;
  listTextVersion = version;
  return listText;
}

jstring getPlayerPosition(JNIEnv *env, jclass clazz) {
  (void)clazz;
  char text[128] = {};
  player::copyPosition(text, sizeof(text));
  return env->NewStringUTF(text);
}

jboolean kickPlayer(JNIEnv *env, jclass clazz, jstring key, jstring name,
                    jboolean permanent) {
  (void)clazz;
  return enqueueKick(env, key, name, permanent == JNI_TRUE);
}

jboolean takeoverHost(JNIEnv *env, jclass clazz, jstring name) {
  (void)clazz;
  return enqueueTakeover(env, name);
}

jboolean disbandRoom(JNIEnv *env, jclass clazz) {
  (void)clazz;
  (void)env;
  return player::enqueueDisband() ? JNI_TRUE : JNI_FALSE;
}

jboolean copyPlayerSkin(JNIEnv *env, jclass clazz, jstring key, jstring name) {
  (void)clazz;
  return enqueueCopy(env, key, name);
}

jboolean copyPlayerAvatar(JNIEnv *env, jclass clazz, jstring key,
                          jstring name) {
  (void)clazz;
  return enqueueCopyAvatar(env, key, name);
}

jboolean visitPlayer(JNIEnv *env, jclass clazz, jstring key, jstring name) {
  (void)clazz;
  return enqueueVisit(env, key, name);
}

jboolean followPlayer(JNIEnv *env, jclass clazz, jstring key, jstring name) {
  (void)clazz;
  return enqueueFollow(env, key, name);
}

jboolean stopFollowPlayer(JNIEnv *env, jclass clazz) {
  (void)env;
  (void)clazz;
  return player::enqueueStopFollow() ? JNI_TRUE : JNI_FALSE;
}

jboolean explosionAura(JNIEnv *env, jclass clazz, jstring key, jstring name,
                       jboolean heavy) {
  (void)clazz;
  return enqueueAura(env, key, name, heavy == JNI_TRUE);
}

jboolean stopExplosionAura(JNIEnv *env, jclass clazz) {
  (void)env;
  (void)clazz;
  return player::enqueueStopAura() ? JNI_TRUE : JNI_FALSE;
}

// Each switch only writes a value. The hook reads it on every call, so no hook
// is installed or removed while a feature is changed.
void changeFeatureValue(JNIEnv *env, jclass clazz, jint featureNumber,
                        jint value, jboolean enabled) {
  (void)env;
  (void)clazz;
  applyFeatureChange(featureNumber, enabled, value);
}
