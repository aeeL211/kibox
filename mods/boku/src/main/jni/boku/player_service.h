#pragma once

#include <cstddef>
#include <cstdint>

// Data shared between the game thread and the menu thread. The game thread
// writes a small copy here, the menu thread only reads that copy; no IL2CPP
// object ever crosses over.
namespace player {

constexpr int kMaxPlayer = 16;
constexpr int kLimitAction = 8;
constexpr std::size_t kCharacterKey = 40;
constexpr std::size_t kCharacterName = 96;

struct Summary {
  char name[kCharacterName];
  char key[kCharacterKey];
  char role[8];
  // Bit 1: skin copied and watched. Bit 2: portrait copied and watched.
  unsigned char watch;
};

struct Action {
  enum class Kind {
    Kick,
    KickPermanent,
    TakeoverHost,
    DisbandRoom,
    Copy,
    CopyAvatar,
    Visit,
    Follow,
    StopFollow,
    AuraLight,
    AuraHeavy,
    StopAura,
    // Added by the player menu overhaul. Existing values stay in place so a
    // stale Java screen can never turn one action into another.
    StopAuraLight,
    StopAuraHeavy,
    SpamSlap,
    StopSpamSlap,
    FecesRain,
    SetPermission,
    RoomDisconnect,
    RoomDisconnectPermanent
  };

  Kind type;
  char key[kCharacterKey];
  char name[kCharacterName];
  // Permission kind and value for SetPermission. The room module maps the
  // number to build, destroy, or save-world and never reorders it.
  int permission;
  bool allowed;
};

// One row of the per-player permission snapshot. The bit order matches the
// Java contract: 1 build, 2 destroy, 4 save-world.
struct PermissionRow {
  char key[kCharacterKey];
  unsigned char bits;
};

// Written once by the room hook after the guest list field is found.
void setReady(bool ready);

// Player list update window. Returns true when the game thread may build a
// fresh copy now; the caller decides its contents.
bool serveList();
void storeList(const Summary* data, int count);

// Keeps the game thread's list refresh window open while the menu polls.
void requestList();

// Bumped by storeList only when the stored list really changed, so the menu can
// return its last text and skip the parse on an unchanged room.
uint32_t listRevision();

// Lines of "name<TAB>key<TAB>role<TAB>watch", separated by newlines. The watch
// field is 0, 1 (skin), 2 (portrait), or 3 (both). Safe from the UI thread.
// Returns the revision of the copied list.
uint32_t copyList(char* output, std::size_t size);

// Menu action queue. Bounded queue that never blocks the UI thread.
bool enqueueKick(const char* key, const char* name, bool permanent);
bool enqueueTakeover(const char* name);
bool enqueueDisband();
bool enqueueCopy(const char* key, const char* name);
bool enqueueCopyAvatar(const char* key, const char* name);
bool enqueueVisit(const char* key, const char* name);
bool enqueueFollow(const char* key, const char* name);
bool enqueueStopFollow();
bool enqueueAura(const char* key, const char* name, bool heavy);
bool enqueueStopAura();
bool enqueueStopAuraMode(bool heavy);
bool enqueueSpamSlap(const char* key, const char* name);
bool enqueueStopSpamSlap();
bool enqueueFecesRain(const char* key, const char* name);
bool enqueuePermission(const char* key, const char* name, int permission,
                       bool allowed);
bool enqueueRoomDisconnect(const char* key, const char* name, bool permanent);
bool takeAction(Action& exit);

// Per-player build, destroy, and save-world flags read from the live guest
// list. The room hook fills this copy on the game thread; the menu only reads
// the copy. Lines are "key<TAB>bits", separated by newlines.
void storePermissionList(const PermissionRow* data, int count);
uint32_t copyPermissionList(char* output, std::size_t size);

// Window for updating the local player's position.
bool servePosition();
void storePosition(bool hasTile, float tileX, float tileY, float worldX,
                   float worldY);

// Line "tileX<TAB>tileY<TAB>worldX<TAB>worldY"; the tile part is empty when the
// game does not provide a tile field.
void copyPosition(char* output, std::size_t size);

}  // namespace player
