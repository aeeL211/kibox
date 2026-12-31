#pragma once

#include <jni.h>

// Called once from the menu entry point Bootstrap invokes after loading the
// library. The engine owns JNI_OnLoad, so the menu cannot start there: the
// container loads this library in every process, but the menu belongs to the
// game process only.
void setupMod(JavaVM* vm, JNIEnv* env);
