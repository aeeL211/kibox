#ifndef MENU_HPP
#define MENU_HPP

#include "jni.hpp"

void initMenu(JNIEnv *env, jobject thiz, jobject ctx, jobject title,
              jobject subtitle);

jstring getMenuIcon(JNIEnv *env, jobject thiz);

jstring getMenuIconSource(JNIEnv *env, jobject thiz);

jobjectArray getSettingsList(JNIEnv *env, jobject activityObject);

jobjectArray getFeatureList(JNIEnv *env, jobject context);

// Room section: returns an empty string until the room hooks are implemented.
jstring getPlayerList(JNIEnv *env, jclass clazz);

// Local player position line: returns an empty string until the hooks are
// implemented.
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
