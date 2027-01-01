#pragma once

#include <cstdint>

// Thin ShadowHook wrapper. Every hook goes through here so initialization, mode
// and failures are logged in one place; callers can leave that feature on
// vanilla behavior.
bool initializeHooks();

// Hooks a raw address. The caller keeps the original function pointer and any
// installed flag, and the call counts as an installed hook.
bool installAddrHook(uintptr_t address, void* replacement, void** original,
                     const char* name);

// Hooks a raw address for the crash probes. The probe is installed only once
// and does not count as a feature hook.
bool installProbeHook(void* address, void* replacement, void** original,
                      const char* name);

// Number of hooks currently installed.
int countHookInstalled();
