#pragma once

#include <jni.h>

#include <cstddef>

// The log path, toasts, and the version suffix use JNI, so the VM handle lives
// outside the logging guard.
JavaVM* vmJava();
void setVmJava(JavaVM* vm);

// The game is not a Unity player, so this class stays empty.
jclass klassUnityPlayer();
void saveKlassUnityPlayer(JNIEnv* env);

// The menu hands over its context once. A toast falls back to it when the game
// classes are out of reach, which is the normal case inside the container.
jobject cachedContext();
void saveContext(JNIEnv* env, jobject context);

JavaVM* findVmJava();
bool attachJni(JNIEnv** env, bool* release);

// getExternalStorageDirectory is the only root that also works for paths owned
// by another app, so the log backup and name files both use it.
bool rootStorageExternal(char* out, size_t size);

// The package name is read from /proc/self/cmdline instead of being written
// into the source, so a renamed or cloned game still finds its own files.
bool packageApplication(char* out, size_t size);
