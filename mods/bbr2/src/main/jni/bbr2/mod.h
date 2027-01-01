#pragma once

#include <jni.h>

// Called once from the mod entry class after loading the library in the guest
// game process.
void setupMod(JavaVM* vm, JNIEnv* env);
