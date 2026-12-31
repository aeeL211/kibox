#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstring>

#include "feature_flags.h"
#include "il2cpp_api.h"
#include "log.h"
#include "player_service.h"
#include "room_internal.h"

namespace room {
namespace {

// Guest__Main._interaction holds the three interaction permissions the game
// reads for every other player: friendship, love, and violence. The gameplay
// checks read the setting bool directly, so forcing it on the local copy opens
// the interaction without calling the game's own set path, which would send a
// packet. The raw value is kept per guest and put back when feature 29 turns
// off.
constexpr int kKindCount = 3;
constexpr int kWatchMax = 32;

const char* const kKindName[kKindCount] = {"friendship", "love", "violence"};

Field fieldGuestInteraction = {};
Field fieldInteractionKind[kKindCount] = {};
Field fieldInteractionSetting[kKindCount] = {};
bool interactionReady = false;
bool watchFullLogged = false;

// The guest pointer and its key identify a live guest. Entries are dropped as
// soon as the guest leaves the list, so a stale pointer is never dereferenced
// and a new guest that reuses the address starts with its own raw values.
struct GuestWatch {
  void* guest;
  char key[player::kCharacterKey];
  bool saved[kKindCount];
  bool raw[kKindCount];
  bool logged;
};

GuestWatch watchList[kWatchMax] = {};
int watchCount = 0;

int rawValue(const GuestWatch& watch, int kind) {
  if (!watch.saved[kind]) return -1;
  return watch.raw[kind] ? 1 : 0;
}

void readKey(void* guest, char* output, size_t size) {
  output[0] = '\0';
  if (!guest) return;
  void* key = readPtr(guest, guestKeyField);
  if (!key || !toUtf8(key, output, size)) output[0] = '\0';
}

int findWatch(void* guest, const char* key) {
  for (int i = 0; i < watchCount; i++) {
    if (watchList[i].guest != guest) continue;
    if (key[0] && watchList[i].key[0] &&
        strcmp(watchList[i].key, key) != 0)
      continue;
    return i;
  }
  return -1;
}

// Reads the raw setting before the first write. A kind whose subobject is not
// created yet stays unsaved and is captured on a later tick.
bool forceGuest(GuestWatch& watch, void* guest) {
  void* interaction = readPtr(guest, fieldGuestInteraction);
  if (!interaction) return false;
  bool captured = false;
  for (int kind = 0; kind < kKindCount; kind++) {
    void* block = readPtr(interaction, fieldInteractionKind[kind]);
    if (!block) continue;
    if (!watch.saved[kind]) {
      watch.raw[kind] = readBool(block, fieldInteractionSetting[kind]);
      watch.saved[kind] = true;
      captured = true;
    }
    writeBool(block, fieldInteractionSetting[kind], true);
  }
  return captured;
}

int restoreGuest(const GuestWatch& watch, void* guest) {
  void* interaction = readPtr(guest, fieldGuestInteraction);
  if (!interaction) return 0;
  int restored = 0;
  for (int kind = 0; kind < kKindCount; kind++) {
    void* block = readPtr(interaction, fieldInteractionKind[kind]);
    if (!block || !watch.saved[kind]) continue;
    writeBool(block, fieldInteractionSetting[kind], watch.raw[kind]);
    restored++;
  }
  return restored;
}

void logForced(const GuestWatch& watch) {
  LOGI("Guest interaction forced: %s friendship=%d love=%d violence=%d",
       watch.key[0] ? watch.key : "guest", rawValue(watch, 0),
       rawValue(watch, 1), rawValue(watch, 2));
}

void logRestored(const GuestWatch& watch) {
  LOGI("Guest interaction restored: %s friendship=%d love=%d violence=%d",
       watch.key[0] ? watch.key : "guest", rawValue(watch, 0),
       rawValue(watch, 1), rawValue(watch, 2));
}

void dropUnseen(const bool* seen) {
  int kept = 0;
  for (int i = 0; i < watchCount; i++) {
    if (seen[i]) {
      if (kept != i) watchList[kept] = watchList[i];
      kept++;
    } else {
      LOGI("Guest interaction watch dropped: %s left",
           watchList[i].key[0] ? watchList[i].key : "guest");
    }
  }
  watchCount = kept;
  if (watchCount < kWatchMax) watchFullLogged = false;
}

}  // namespace

bool findFieldInteraction() {
  interactionReady = false;
  void* klassGuest = fieldElementClass(fieldItemGuest);
  if (!klassGuest) return false;
  if (!findField(klassGuest, "_interaction", fieldGuestInteraction))
    return false;
  void* klassInteraction = fieldClass(fieldGuestInteraction);
  if (!klassInteraction) return false;
  for (int kind = 0; kind < kKindCount; kind++) {
    if (!findField(klassInteraction, kKindName[kind],
                   fieldInteractionKind[kind]))
      return false;
    void* klassBlock = fieldClass(fieldInteractionKind[kind]);
    if (!klassBlock ||
        !findField(klassBlock, "setting", fieldInteractionSetting[kind]))
      return false;
  }
  interactionReady = true;
  return true;
}

// Runs on the game thread from both the player update and the guest update.
// With feature 29 on it keeps every live guest's three setting flags true; with
// the feature off it puts the saved raw values back and clears the table. No
// game method runs here, so no packet is sent.
void applyInteractionPermission(void* manager) {
  if (!interactionReady || !manager) return;
  bool force = features().permissionRoomOther.load();
  if (!force && watchCount == 0) return;

  int32_t count = guestsInManager(manager);
  char* data = nullptr;
  if (count > 0) {
    void* list = readPtr(manager, fieldGuestManager);
    void* item = list ? readPtr(list, fieldItemGuest) : nullptr;
    data = item ? arrayData(item) : nullptr;
    if (!data) count = 0;
  }

  bool seen[kWatchMax] = {};
  int restoredCount = 0;
  for (int32_t i = 0; i < count; i++) {
    void* guest = *reinterpret_cast<void**>(
        data + static_cast<size_t>(i) * sizeof(void*));
    if (!guest) continue;
    char key[player::kCharacterKey] = {};
    readKey(guest, key, sizeof(key));
    int slot = findWatch(guest, key);
    if (force) {
      if (slot < 0) {
        if (watchCount >= kWatchMax) {
          if (!watchFullLogged) {
            watchFullLogged = true;
            LOGE("Guest interaction watch full: extra guests stay vanilla");
          }
          continue;
        }
        slot = watchCount++;
        watchList[slot] = {};
        watchList[slot].guest = guest;
        snprintf(watchList[slot].key, sizeof(watchList[slot].key), "%s", key);
      }
      if (seen[slot]) continue;
      seen[slot] = true;
      if (forceGuest(watchList[slot], guest) && !watchList[slot].logged) {
        watchList[slot].logged = true;
        logForced(watchList[slot]);
      }
    } else {
      if (slot < 0 || seen[slot]) continue;
      seen[slot] = true;
      if (restoreGuest(watchList[slot], guest) > 0) {
        restoredCount++;
        logRestored(watchList[slot]);
      }
    }
  }

  if (!force) {
    int droppedCount = 0;
    for (int i = 0; i < watchCount; i++) {
      if (!seen[i]) droppedCount++;
    }
    watchCount = 0;
    watchFullLogged = false;
    if (restoredCount > 0 || droppedCount > 0)
      LOGI("Guest interactions off: restored %d, dropped %d", restoredCount,
           droppedCount);
    return;
  }
  dropUnseen(seen);
}

void tickInteraction(void* managerGuest) {
  if (!interactionReady) return;
  if (!features().permissionRoomOther.load() && watchCount == 0) return;
  void* manager = readPtr(managerGuest, fieldManagerGuest);
  applyInteractionPermission(manager);
}

}  // namespace room
