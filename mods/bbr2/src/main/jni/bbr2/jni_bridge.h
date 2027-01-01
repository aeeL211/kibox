#pragma once

#include <jni.h>

// The log path and the version suffix use JNI, so the VM handle lives outside
// the logging guard.
JavaVM* vmJava();
void setVmJava(JavaVM* vm);

// The game is not a Unity player, so this class stays empty.
jclass klassUnityPlayer();
void saveKlassUnityPlayer(JNIEnv* env);

JavaVM* findVmJava();
bool attachJni(JNIEnv** env, bool* release);
