#pragma once

#include <jni.h>

void installBbr2Hooks();

// Marks profile/feature work as pending and records which progress input the
// user changed last (XP or level). Called from applyFeatureChange on the UI
// thread; hooks apply it later on the game thread.
void syncBbr2Features(jint featureNumber, jint target);
