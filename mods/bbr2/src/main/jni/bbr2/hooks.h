#pragma once

// Marks profile/feature work as pending and records which progress input
// changed last. Called from the settings poller thread; hooks apply it later
// on the game thread.
void requestBbr2Sync(bool changed, bool xpChanged, bool levelChanged);

void installBbr2Hooks();
