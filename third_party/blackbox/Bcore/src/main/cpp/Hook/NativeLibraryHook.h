#ifndef BLACKBOX_NATIVELIBRARYHOOK_H
#define BLACKBOX_NATIVELIBRARYHOOK_H


#include "BaseHook.h"
#include <jni.h>

class NativeLibraryHook : public BaseHook {
public:
    static void init(JNIEnv *env);
};

#endif
