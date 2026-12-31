#ifndef BLACKBOX_ASSETMANAGERHOOK_H
#define BLACKBOX_ASSETMANAGERHOOK_H


#include "BaseHook.h"
#include <jni.h>

class AssetManagerHook : public BaseHook {
public:
    static void init(JNIEnv *env);
};

#endif
