#pragma once

#include <cstddef>

#include "targets_generated.h"

struct Target {
  const char* cls;
  const char* name;
  const char* paramType;
  int argc;
  void* addr;
  void* method;
  void* orig;
  // ShadowHook's stub for unhooking. The mod never releases it while the mod
  // runs. It stays so the installation can be traced and unhooked correctly if
  // that is ever needed.
  void* stub;
  bool installed;
};

Target& target(TargetId id);

// Fills the target table from the generated plain name table. Target names are
// ordinary string constants shipped in the library.
bool initializeTargets();

// Finds every target by class name, method name, and parameter count. Returns
// how many were found, which equals T_COUNT when everything is healthy.
int scan();
