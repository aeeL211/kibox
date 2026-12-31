#pragma once

#include <cstddef>

void showToast(const char* text);
void toastEnter();
// Reads the user name file the mod and the game both use. The path is the
// game's own Setting/User_Name.txt, with the older .mods layout as a fallback.
bool readUserName(char* out, size_t size);
