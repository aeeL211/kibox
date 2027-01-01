#ifndef MENU_HPP
#define MENU_HPP

#include "jni.hpp"

void initMenu(JNIEnv *env, jobject thiz, jobject ctx, jobject title,
              jobject subtitle);

jstring getMenuIcon(JNIEnv *env, jobject thiz);

jstring getMenuIconSource(JNIEnv *env, jobject thiz);

jobjectArray getSettingsList(JNIEnv *env, jobject activityObject);

jobjectArray getFeatureList(JNIEnv *env, jobject context);

void changeFeatureValue(JNIEnv *env, jclass clazz, jint featureNumber,
                        jint value, jboolean enabled);

#endif
