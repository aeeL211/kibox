#include <cstdint>
#include <cstdio>
#include <cstring>

#include "clock.h"
#include "hook_manager.h"
#include "hooks.h"
#include "il2cpp_api.h"
#include "log.h"
#include "player_service.h"
#include "room_internal.h"
#include "targets.h"
#include "toast.h"

namespace room {
namespace {

// The aura drives the game's own explosion component and local body. Only the
// methods that are not targets are resolved by name.
Field fieldPlayerPhysics = {};
Field fieldManagerTile = {};
Field fieldTileExplode = {};
void* methodSingleStep = nullptr;
bool auraReady = false;
// A light aura without this hook would still destroy tiles, so the light mode
// stays off when the hook cannot be installed.
bool lightAuraReady = false;
// The game spawns an explosion effect when a tile is removed, not every frame.
// The aura uses the same rhythm so the effect animation can play and the effect
// pool does not fill up. A zero time makes the first update spawn at once.
constexpr double kAuraEffectInterval = 0.12;
double auraNextEffect = 0;

// Aura ledakan keeps the target key and the chosen mode. An empty key means the
// aura is off.
char auraKey[player::kCharacterKey] = {};
bool auraHeavy = false;
bool auraSelf = false;

bool keyIs(void* key, const char* text) {
  char value[player::kCharacterKey] = {};
  return key && text && text[0] && toUtf8(key, value, sizeof(value)) &&
         !strcmp(value, text);
}

// The private step picker returns the radius class the game uses for a range
// update. The value 1 is the smallest range and keeps the blast usable when the
// method is not available.
int32_t auraStep(void* explode, float x, float y) {
  if (!methodSingleStep) return 1;
  auto single = reinterpret_cast<int32_t (*)(void*, float, float, void*)>(
      addressMethod(methodSingleStep));
  return single ? single(explode, x, y, methodSingleStep) : 1;
}

// The light aura runs the same range update as the destructive one. Only the
// tile removal is muted, so the effect ring stays and the tile survives.
// shortcut: any tile removal is muted while the light aura runs, not only its
// own blast; scoping it to the aura frame would need a second hook.
void hookTileRemoveCheck(void* self, float x, float y, int32_t dir,
                         int32_t type, bool destroy, void* method) {
  if (auraKey[0] && !auraHeavy) return;
  auto original =
      reinterpret_cast<void (*)(void*, float, float, int32_t, int32_t, bool,
                                void*)>(target(T_TILE_REMOVE_CHECK).orig);
  if (original) original(self, x, y, dir, type, destroy, method);
}

// Both modes call the same range update the game runs for an explosion. The
// next Tile__Explode update removes the tiles, the objects, and the players
// around the target; the hook above keeps the tiles for the light mode.
void auraRange(void* explode, int32_t zone, float x, float y) {
  Target& apply = target(T_EXPLODE_APPLY);
  if (!apply.addr) return;
  auto range =
      reinterpret_cast<void (*)(void*, int32_t, float, float, int32_t, void*)>(
          apply.addr);
  range(explode, zone, x, y, auraStep(explode, x, y), apply.method);
}

void stopAura(const char* reason) {
  if (!auraKey[0]) return;
  char message[128];
  snprintf(message, sizeof(message), "Aura ledakan berhenti: %s", reason);
  showToast(message);
  LOGI("Aura stopped: %s", reason);
  auraKey[0] = '\0';
  auraHeavy = false;
  auraSelf = false;
  auraNextEffect = 0;
}

}  // namespace

// The aura needs the live Tile__Explode component, the local body, and the tile
// removal check that the light mode mutes. The guest body and zone fields come
// from the visit setup.
bool installAuraHooks() {
  if (!visitReady) return false;
  if (!findField(classOf("Player__Manager"), "phy", fieldPlayerPhysics))
    return false;
  void* managerClass = fieldClass(fieldManagerGuest);
  if (!findField(managerClass, "tile", fieldManagerTile)) return false;
  if (!findField(fieldClass(fieldManagerTile), "explode", fieldTileExplode))
    return false;

  methodSingleStep = findMethod(classOf("Tile__Explode"), "Single_Step", 1);
  auraReady = target(T_EXPLODE_APPLY).addr &&
              target(T_TILE_REMOVE_CHECK).addr && methodStatusSingle;
  if (!auraReady) {
    LOGE("Aura ledakan targets not found; button inactive");
    return false;
  }
  lightAuraReady = installHook(target(T_TILE_REMOVE_CHECK),
                               reinterpret_cast<void*>(hookTileRemoveCheck));
  LOGI("Aura ledakan ready%s, light %s",
       methodSingleStep ? "" : " (step fallback)",
       lightAuraReady ? "ready" : "off");
  return true;
}

void startAura(void* managerGuest, const player::Action& action, bool heavy) {
  char message[player::kCharacterName + 64];
  if (!auraReady) {
    showToast("Aura ledakan tidak tersedia");
    LOGE("Aura skipped: explosion targets not found");
    return;
  }
  if (!heavy && !lightAuraReady) {
    showToast("Aura ringan tidak tersedia");
    LOGE("Aura light skipped: tile guard hook not installed");
    return;
  }
  void* manager = readPtr(managerGuest, fieldManagerGuest);
  void* multi = readPtr(manager, fieldMultiManager);
  if (!manager || !roomActive(multi, guestsInRoom(managerGuest))) {
    showToast("Aura ledakan gagal karena room tidak ada");
    LOGE("Aura skipped: room no longer exists");
    return;
  }
  void* player = readPtr(manager, fieldPlayerManager);
  void* own = safePlayerKey(player);
  bool self = keyIs(own, action.key);
  void* zone = readPtr(manager, fieldManagerZone);
  int32_t current = zone ? readInt(zone, fieldZoneCurrent) : 0;
  if (!self) {
    void* guest = findGuest(managerGuest, action.key);
    if (!guest) {
      showToast("Aura ledakan gagal karena pemain tidak ditemukan");
      LOGE("Aura failed: guest key not in the list");
      return;
    }
    if (readInt(guest, fieldGuestZone) != current) {
      snprintf(message, sizeof(message),
               "Aura ledakan gagal karena %s ada di zona lain", action.name);
      showToast(message);
      LOGE("Aura rejected: guest zone differs from local zone %d", current);
      return;
    }
  }
  if (auraKey[0]) LOGI("Aura target switched");
  snprintf(auraKey, sizeof(auraKey), "%s", action.key);
  auraHeavy = heavy;
  auraSelf = self;
  auraNextEffect = 0;
  snprintf(message, sizeof(message), "Aura ledakan %s dimulai untuk %s",
           heavy ? "merusak" : "ringan", action.name);
  showToast(message);
  LOGI("Aura started: %s target %s zone %d", heavy ? "heavy" : "light",
       action.key, current);
}

// Runs on every guest update, so the bomb follows the target as fast as the
// game ticks. The target is looked up again because the guest list can rebuild
// on a zone change. The aura ends when the room closes, the guest leaves, or
// the target moves to another zone.
void tickAura(void* managerGuest) {
  if (!auraKey[0]) return;
  void* manager = readPtr(managerGuest, fieldManagerGuest);
  void* multi = readPtr(manager, fieldMultiManager);
  if (!manager || !roomActive(multi, guestsInRoom(managerGuest))) {
    stopAura("room sudah bubar");
    return;
  }
  // A zone load still reports the old body tile, so the bomb waits for the
  // new zone to be live.
  if (visitZoneReady && transitionBusy(manager)) return;
  void* zone = readPtr(manager, fieldManagerZone);
  int32_t current = zone ? readInt(zone, fieldZoneCurrent) : 0;
  void* physics = nullptr;
  int32_t targetZone = current;
  if (auraSelf) {
    physics = readPtr(readPtr(manager, fieldPlayerManager), fieldPlayerPhysics);
  } else {
    void* guest = findGuest(managerGuest, auraKey);
    if (!guest) {
      stopAura("pemain keluar");
      return;
    }
    physics = readPtr(guest, fieldGuestPhysics);
    targetZone = readInt(guest, fieldGuestZone);
  }
  if (targetZone != current) {
    stopAura("pemain pindah zona");
    return;
  }
  float x = 0.0f;
  float y = 0.0f;
  if (!readPhysicsTile(physics, x, y)) return;
  void* tile = readPtr(manager, fieldManagerTile);
  void* explode = readPtr(tile, fieldTileExplode);
  if (!explode) {
    stopAura("ledakan tidak tersedia");
    return;
  }
  double now = nowSeconds();
  if (now < auraNextEffect) return;
  auraNextEffect = now + kAuraEffectInterval;
  auraRange(explode, current, x, y);
}

void stopAuraFromMenu() {
  if (!auraKey[0]) return;
  auraKey[0] = '\0';
  auraHeavy = false;
  auraSelf = false;
  auraNextEffect = 0;
  showToast("Berhenti aura ledakan");
  LOGI("Aura stopped from the menu");
}

}  // namespace room
