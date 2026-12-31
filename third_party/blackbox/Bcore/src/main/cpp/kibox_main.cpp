// libkibox.so has no translation unit of its own: JNI_OnLoad lives in
// BoxCore.cpp and is pulled in through the whole-archive link of the blackbox
// static library. This file only gives CMake a source for the shared target.
extern "C" __attribute__((visibility("hidden"))) void kibox_library_anchor() {}
