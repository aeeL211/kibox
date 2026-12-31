#ifndef MENU_HPP
#define MENU_HPP

#include "jni.hpp"

void initMenu(JNIEnv *env, jobject thiz, jobject ctx, jobject title,
              jobject subtitle);

jstring getMenuIcon(JNIEnv *env, jobject thiz);

jstring getMenuIconSource(JNIEnv *env, jobject thiz);

jobjectArray getSettingsList(JNIEnv *env, jobject activityObject);

jobjectArray getFeatureList(JNIEnv *env, jobject context);

// Room section: "name<TAB>key<TAB>role" text per guest, separated by newlines.
// The same String instance is returned while the list is unchanged.
jstring getPlayerList(JNIEnv *env, jclass clazz);

// Local player position line: "tileX<TAB>tileY<TAB>worldX<TAB>worldY".
jstring getPlayerPosition(JNIEnv *env, jclass clazz);

jboolean kickPlayer(JNIEnv *env, jclass clazz, jstring key, jstring name,
                    jboolean permanent);

jboolean takeoverHost(JNIEnv *env, jclass clazz, jstring name);

jboolean disbandRoom(JNIEnv *env, jclass clazz);

jboolean copyPlayerSkin(JNIEnv *env, jclass clazz, jstring key, jstring name);

jboolean copyPlayerAvatar(JNIEnv *env, jclass clazz, jstring key, jstring name);

jboolean visitPlayer(JNIEnv *env, jclass clazz, jstring key, jstring name);

jboolean followPlayer(JNIEnv *env, jclass clazz, jstring key, jstring name);

jboolean stopFollowPlayer(JNIEnv *env, jclass clazz);

jboolean explosionAura(JNIEnv *env, jclass clazz, jstring key, jstring name,
                       jboolean heavy);

jboolean stopExplosionAura(JNIEnv *env, jclass clazz);

void changeFeatureValue(JNIEnv *env, jclass clazz, jint featureNumber,
                        jint value, jboolean enabled);

#endif
