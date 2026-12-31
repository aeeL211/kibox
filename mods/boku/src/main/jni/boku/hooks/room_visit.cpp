#include <cstdint>
#include <cstdio>
#include <cstring>

#include "clock.h"
#include "feature_flags.h"
#include "hooks.h"
#include "il2cpp_api.h"
#include "log.h"
#include "player_service.h"
#include "room_internal.h"
#include "targets.h"
#include "toast.h"

namespace room {
namespace {

// Cross-zone visit drives the game's own door transfer and only asks for the
// guest tile once the new zone is live. The load state and the door zone state
// are read from the game's own constant objects at install time.
Field fieldManagerMain = {};
Field fieldManagerData = {};
Field fieldDataWorld = {};
Field fieldWorldLoad = {};
Field fieldLoadZone = {};
Field fieldLoadState = {};
Field fieldLoadStep = {};
Field fieldLoadStepValue = {};
Field fieldZoneId = {};
Field fieldZoneState = {};
Field fieldZoneStates = {};
Field fieldZoneStateDoor = {};
Field fieldStateZoneAdd = {};
Field fieldStepEnd = {};
Field fieldMainState = {};
Field fieldStateGp = {};
Field fieldGameplayDoor = {};
Field fieldDoorAcross = {};
Field fieldAcrossLoad = {};
Field fieldAcrossEnd = {};
void* klassState = nullptr;

// Follow mode keeps the free camera on the selected guest. The key is empty
// while follow is off, so the guest update tick has no work.
char followKey[player::kCharacterKey] = {};

// A cross-zone visit keeps only plain values: the guest key, the planned zone,
// and the tile read before the load. The live guest object is looked up again
// after the transition, because the zone load rebuilds the guest list.
constexpr double kVisitZoneWait = 45.0;
constexpr double kVisitSettle = 0.5;
constexpr double kVisitRetryGap = 0.25;
constexpr double kVisitTileWait = 3.0;

struct PendingVisit {
  bool active;
  bool follow;
  bool hasTile;
  bool arrived;
  char key[player::kCharacterKey];
  char name[player::kCharacterName];
  int32_t zone;
  float tileX;
  float tileY;
  double deadline;
  double settle;
  double nextTry;
  double tileDeadline;
};
PendingVisit visitPending = {};

const char* pendingAction() {
  return visitPending.follow ? "Ikuti pemain" : "Kunjungi";
}

const char* pendingLog() { return visitPending.follow ? "Follow" : "Visit"; }

void toastPending(const char* suffix) {
  char message[96];
  snprintf(message, sizeof(message), "%s %s", pendingAction(), suffix);
  showToast(message);
}

void* worldLoad(void* manager) {
  void* data = readPtr(manager, fieldManagerData);
  void* world = data ? readPtr(data, fieldDataWorld) : nullptr;
  return world ? readPtr(world, fieldWorldLoad) : nullptr;
}

// _State is a static class: its gp field holds the gameplay constant object,
// which owns the door transfer constants.
void* stateAcross() {
  void* data = dataFieldStatic(klassState);
  void* gp = data ? readPtr(data, fieldStateGp) : nullptr;
  void* door = gp ? readPtr(gp, fieldGameplayDoor) : nullptr;
  return door ? readPtr(door, fieldDoorAcross) : nullptr;
}

int32_t mainState(void* manager) {
  void* main = readPtr(manager, fieldManagerMain);
  return main ? readInt(main, fieldMainState) : 0;
}

// The load step ends at _step.end; Main leaves the load constant only after
// Across__End has spawned the body in the new zone.
bool loadSettled(void* manager) {
  void* load = worldLoad(manager);
  if (!load || !fieldLoadStepValue.field) return false;
  void* step = readPtr(load, fieldLoadStep);
  return step &&
         readInt(load, fieldLoadStepValue) == readInt(step, fieldStepEnd);
}

bool zoneArrived(void* manager) {
  if (!loadSettled(manager)) return false;
  void* across = stateAcross();
  if (!across) return false;
  int32_t state = mainState(manager);
  return state != readInt(across, fieldAcrossLoad) &&
         state != readInt(across, fieldAcrossEnd);
}

// The same sequence that the door uses for a cross-zone transfer. The zone
// state is set to door so Across__End returns to gameplay. The menu branch
// stops in the zone menu instead.
bool beginZoneVisit(void* manager, int32_t zone) {
  void* load = worldLoad(manager);
  void* zoneManager = readPtr(manager, fieldManagerZone);
  void* main = readPtr(manager, fieldManagerMain);
  void* across = stateAcross();
  if (!load || !zoneManager || !main || !across) return false;
  void* loadZone = readPtr(load, fieldLoadZone);
  void* loadState = readPtr(load, fieldLoadState);
  void* step = readPtr(load, fieldLoadStep);
  void* zoneStates = loadZone ? readPtr(loadZone, fieldZoneStates) : nullptr;
  if (!loadZone || !loadState || !step || !zoneStates) return false;
  int32_t door = readInt(zoneStates, fieldZoneStateDoor);
  int32_t zoneAdd = readInt(loadState, fieldStateZoneAdd);
  auto acrossStart =
      reinterpret_cast<void (*)(void*, void*)>(target(T_ZONE_ACROSS).addr);
  auto acrossCarry = reinterpret_cast<void (*)(void*, void*)>(
      target(T_ZONE_ACROSS_CARRY).addr);
  auto loadStart = reinterpret_cast<void (*)(void*, int32_t, void*)>(
      target(T_WORLD_LOAD_START).addr);
  if (!acrossStart || !acrossCarry || !loadStart) return false;
  writeInt(loadZone, fieldZoneId, zone);
  writeInt(loadZone, fieldZoneState, door);
  acrossStart(zoneManager, target(T_ZONE_ACROSS).method);
  acrossCarry(zoneManager, target(T_ZONE_ACROSS_CARRY).method);
  // Main.State__Set writes only this field.
  writeInt(main, fieldMainState, readInt(across, fieldAcrossLoad));
  loadStart(load, zoneAdd, target(T_WORLD_LOAD_START).method);
  return true;
}

// Fills the shared pending entry and asks the game to load the target zone. The
// caller has already checked the transition fields and the busy state.
bool beginZoneChange(void* manager, const player::Action& action, int32_t zone,
                     bool follow, bool hasTile, float tileX, float tileY,
                     const char* toastFailed, const char* logFailed) {
  visitPending = {};
  visitPending.active = true;
  visitPending.follow = follow;
  visitPending.hasTile = hasTile;
  visitPending.tileX = tileX;
  visitPending.tileY = tileY;
  visitPending.zone = zone;
  visitPending.deadline = nowSeconds() + kVisitZoneWait;
  snprintf(visitPending.key, sizeof(visitPending.key), "%s", action.key);
  snprintf(visitPending.name, sizeof(visitPending.name), "%s", action.name);
  if (beginZoneVisit(manager, zone)) return true;
  visitPending = {};
  showToast(toastFailed);
  LOGE("%s", logFailed);
  return false;
}

// The key is cleared together with the camera, so a stale follow never outlives
// its mode.
void clearFollow(const char* reason) {
  if (!followKey[0]) return;
  stopFollowPlayer(reason);
  followKey[0] = '\0';
}

void finishZoneVisit(float tileX, float tileY, const char* source) {
  char message[player::kCharacterName + 64];
  if (visitPending.follow) {
    if (!startFollowPlayer()) {
      showToast("Ikuti pemain tidak tersedia");
      LOGE("Follow failed after zone change: free cam unavailable");
      visitPending = {};
      return;
    }
    updateFollowPlayer(tileX, tileY);
    snprintf(followKey, sizeof(followKey), "%s", visitPending.key);
    snprintf(message, sizeof(message), "Mengikuti %s", visitPending.name);
    showToast(message);
    LOGI("Follow queued after zone change from %s: %s tile=(%.2f, %.2f)",
         source, visitPending.key, tileX, tileY);
    visitPending = {};
    return;
  }
  requestVisitTile(tileX, tileY);
  snprintf(message, sizeof(message), "Kunjungi %s dimulai", visitPending.name);
  showToast(message);
  LOGI("Visit queued after zone change from %s: %s tile=(%.2f, %.2f)", source,
       visitPending.key, tileX, tileY);
  visitPending = {};
}

// Many classes are named _State, and most of them own a gp field as well. The
// mod therefore picks the gameplay constant by its door.across chain, not by
// the name.
bool findStateAcrossFields() {
  Api& api = apiIl2cpp();
  void* domain = api.domain ? api.domain() : nullptr;
  if (!domain || !api.assemblies || !api.image || !api.classAt ||
      !api.className)
    return false;
  size_t countAssembly = 0;
  void** assemblies = api.assemblies(domain, &countAssembly);
  if (!assemblies) return false;
  for (size_t i = 0; i < countAssembly; i++) {
    void* image = api.image(assemblies[i]);
    if (!image) continue;
    size_t countKlass = api.classCount(image);
    for (size_t j = 0; j < countKlass; j++) {
      void* klass = api.classAt(image, j);
      const char* name = klass ? api.className(klass) : nullptr;
      if (!name || strcmp(name, "_State")) continue;
      if (!findField(klass, "gp", fieldStateGp)) continue;
      if (!findField(fieldClass(fieldStateGp), "door", fieldGameplayDoor))
        continue;
      if (!findField(fieldClass(fieldGameplayDoor), "across", fieldDoorAcross))
        continue;
      if (!findField(fieldClass(fieldDoorAcross), "load", fieldAcrossLoad) ||
          !findField(fieldClass(fieldDoorAcross), "end", fieldAcrossEnd))
        continue;
      klassState = klass;
      return true;
    }
  }
  return false;
}

}  // namespace

bool transitionBusy(void* manager) {
  if (!loadSettled(manager)) return true;
  void* across = stateAcross();
  if (!across) return true;
  int32_t state = mainState(manager);
  return state == readInt(across, fieldAcrossLoad) ||
         state == readInt(across, fieldAcrossEnd);
}

// A guest in another zone has its own tile coordinates, so the mod switches
// zones with the game's own door transfer first. The direct teleport stays for
// a guest already in this zone.
void startVisit(void* managerGuest, const player::Action& action) {
  char message[player::kCharacterName + 64];
  if (!visitReady) {
    showToast("Kunjungi tidak tersedia");
    LOGE("Visit skipped: guest position fields not found");
    return;
  }
  if (visitPending.active) {
    showToast("Kunjungi sedang berjalan");
    LOGI("Visit skipped: another cross-zone visit is still running");
    return;
  }
  if (guestsInRoom(managerGuest) <= 0) {
    showToast("Kunjungi gagal karena room tidak ada");
    LOGE("Visit skipped: room no longer exists");
    return;
  }
  void* guest = findGuest(managerGuest, action.key);
  if (!guest) {
    showToast("Kunjungi gagal karena pemain tidak ditemukan");
    LOGE("Visit failed: guest key not in the list");
    return;
  }
  void* manager = readPtr(managerGuest, fieldManagerGuest);
  void* zone = readPtr(manager, fieldManagerZone);
  int32_t current = zone ? readInt(zone, fieldZoneCurrent) : 0;
  int32_t guestZone = readInt(guest, fieldGuestZone);
  void* physics = readPtr(guest, fieldGuestPhysics);
  float tileX = 0.0f;
  float tileY = 0.0f;
  bool hasTile = readPhysicsTile(physics, tileX, tileY);
  if (guestZone == current) {
    if (!hasTile) {
      showToast("Kunjungi gagal karena posisi pemain belum terbaca");
      LOGE("Visit failed: guest physics tile unreadable");
      return;
    }
    // Visit moves the body, so an active follow would fight the camera.
    clearFollow("visit");
    requestVisitTile(tileX, tileY);
    snprintf(message, sizeof(message), "Kunjungi %s dimulai", action.name);
    showToast(message);
    LOGI("Visit queued: %s zone %d tile=(%.2f, %.2f)", action.key, current,
         tileX, tileY);
    return;
  }
  if (!visitZoneReady) {
    snprintf(message, sizeof(message),
             "Kunjungi gagal karena %s ada di zona lain", action.name);
    showToast(message);
    LOGE(
        "Visit rejected: guest zone %d, local zone %d, transition fields "
        "missing",
        guestZone, current);
    return;
  }
  if (transitionBusy(manager)) {
    showToast("Kunjungi gagal karena transisi zona sedang berjalan");
    LOGI("Visit skipped: a zone transition is already running");
    return;
  }
  clearFollow("visit");
  if (!beginZoneChange(manager, action, guestZone, false, hasTile, tileX, tileY,
                       "Kunjungi gagal karena transisi zona tidak tersedia",
                       "Visit failed: zone load fields are no longer readable"))
    return;
  snprintf(message, sizeof(message), "Kunjungi %s. Mod memuat zona %d",
           action.name, guestZone);
  showToast(message);
  LOGI("Visit zone change started: %s zone %d from %d", action.key, guestZone,
       current);
}

// Runs once per guest update. The code looks the guest object up again because
// the zone load rebuilds the list. The fresh tile wins. The tile read before
// the load is the fallback while the guest position sync catches up.
void tickZoneVisit(void* managerGuest) {
  if (!visitPending.active) return;
  double now = nowSeconds();
  if (now >= visitPending.deadline) {
    toastPending("gagal karena zona belum selesai dimuat");
    LOGE("%s zone change timed out for %s", pendingLog(), visitPending.key);
    visitPending = {};
    return;
  }
  void* manager = readPtr(managerGuest, fieldManagerGuest);
  if (!manager) {
    LOGE("%s zone change cancelled: manager unreadable", pendingLog());
    visitPending = {};
    return;
  }
  if (!zoneArrived(manager)) return;
  void* zone = readPtr(manager, fieldManagerZone);
  int32_t current = zone ? readInt(zone, fieldZoneCurrent) : 0;
  if (!visitPending.arrived) {
    visitPending.arrived = true;
    visitPending.settle = now + kVisitSettle;
    visitPending.tileDeadline = now + kVisitTileWait;
    LOGI("%s zone change arrived: %s zone %d", pendingLog(), visitPending.key,
         current);
    return;
  }
  void* guest = findGuest(managerGuest, visitPending.key);
  if (!guest) {
    // The zone load can rebuild the guest list, so a missing guest is only
    // final after the same window used for the tile.
    if (now < visitPending.tileDeadline) return;
    toastPending("gagal karena pemain tidak ditemukan");
    LOGI("%s zone change cancelled: guest left the room", pendingLog());
    visitPending = {};
    return;
  }
  int32_t guestZone = readInt(guest, fieldGuestZone);
  if (current != visitPending.zone || guestZone != visitPending.zone) {
    toastPending("gagal karena pemain pindah zona");
    LOGI("%s zone change cancelled: guest zone %d, local zone %d, planned %d",
         pendingLog(), guestZone, current, visitPending.zone);
    visitPending = {};
    return;
  }
  if (now < visitPending.settle || now < visitPending.nextTry) return;
  visitPending.nextTry = now + kVisitRetryGap;
  void* physics = readPtr(guest, fieldGuestPhysics);
  float tileX = 0.0f;
  float tileY = 0.0f;
  if (readPhysicsTile(physics, tileX, tileY)) {
    finishZoneVisit(tileX, tileY, "fresh tile");
    return;
  }
  if (now < visitPending.tileDeadline) return;
  if (visitPending.hasTile) {
    finishZoneVisit(visitPending.tileX, visitPending.tileY,
                    "tile before the load");
    return;
  }
  toastPending("gagal karena posisi pemain belum terbaca");
  LOGE("%s failed after zone change: guest physics tile unreadable",
       pendingLog());
  visitPending = {};
}

// Follow uses the free camera so the body stays where it was. A guest in this
// zone is fed to the camera every guest update. A guest in another zone loads
// that zone first, the same path as Kunjungi, then starts the follow.
void startFollow(void* managerGuest, const player::Action& action) {
  char message[player::kCharacterName + 64];
  if (!visitReady) {
    showToast("Ikuti pemain tidak tersedia");
    LOGE("Follow skipped: guest position fields not found");
    return;
  }
  if (!freeCamAvailable()) {
    showToast("Ikuti pemain tidak tersedia");
    LOGE("Follow skipped: free cam not ready");
    return;
  }
  if (visitPending.active) {
    showToast("Ikuti pemain sedang berjalan");
    LOGI("Follow skipped: a zone change is still running");
    return;
  }
  if (guestsInRoom(managerGuest) <= 0) {
    showToast("Ikuti pemain gagal karena room tidak ada");
    LOGE("Follow skipped: room no longer exists");
    return;
  }
  void* guest = findGuest(managerGuest, action.key);
  if (!guest) {
    showToast("Ikuti pemain gagal karena pemain tidak ditemukan");
    LOGE("Follow failed: guest key not in the list");
    return;
  }
  void* manager = readPtr(managerGuest, fieldManagerGuest);
  void* zone = readPtr(manager, fieldManagerZone);
  int32_t current = zone ? readInt(zone, fieldZoneCurrent) : 0;
  int32_t guestZone = readInt(guest, fieldGuestZone);
  void* physics = readPtr(guest, fieldGuestPhysics);
  float tileX = 0.0f;
  float tileY = 0.0f;
  bool hasTile = readPhysicsTile(physics, tileX, tileY);

  if (followKey[0]) {
    // A zone load while the free camera holds the body is not safe. The
    // player stops the current follow first before crossing a zone.
    if (guestZone != current) {
      showToast("Hentikan ikuti dulu untuk pindah zona");
      LOGI("Follow skipped: target is in another zone while follow is active");
      return;
    }
    clearFollow("switch target");
  }

  if (guestZone == current) {
    if (!hasTile) {
      showToast("Ikuti pemain gagal karena posisi pemain belum terbaca");
      LOGE("Follow failed: guest physics tile unreadable");
      return;
    }
    if (!startFollowPlayer()) {
      showToast("Ikuti pemain tidak tersedia");
      LOGE("Follow failed: free cam unavailable");
      return;
    }
    updateFollowPlayer(tileX, tileY);
    snprintf(followKey, sizeof(followKey), "%s", action.key);
    snprintf(message, sizeof(message), "Mengikuti %s", action.name);
    showToast(message);
    LOGI("Follow started: %s zone %d tile=(%.2f, %.2f)", action.key, current,
         tileX, tileY);
    return;
  }

  if (!visitZoneReady) {
    snprintf(message, sizeof(message),
             "Ikuti pemain gagal karena %s ada di zona lain", action.name);
    showToast(message);
    LOGE(
        "Follow rejected: guest zone %d, local zone %d, transition fields "
        "missing",
        guestZone, current);
    return;
  }
  if (features().freeCam.load()) {
    showToast("Matikan kamera bebas dulu untuk pindah zona");
    LOGI("Follow skipped: free cam is on and the guest is in another zone");
    return;
  }
  if (transitionBusy(manager)) {
    showToast("Ikuti pemain gagal karena transisi zona sedang berjalan");
    LOGI("Follow skipped: a zone transition is already running");
    return;
  }
  if (!beginZoneChange(manager, action, guestZone, true, hasTile, tileX, tileY,
                       "Ikuti pemain gagal karena transisi zona tidak tersedia",
                       "Follow failed: zone load fields are no longer readable"))
    return;
  snprintf(message, sizeof(message), "Mengikuti %s. Mod memuat zona %d",
           action.name, guestZone);
  showToast(message);
  LOGI("Follow zone change started: %s zone %d from %d", action.key, guestZone,
       current);
}

// A pending follow during a zone load is cancelled too, so the follow does not
// start after the new zone is live.
void stopFollowAction() {
  bool pending = visitPending.active && visitPending.follow;
  bool active = followKey[0] != '\0';
  if (!pending && !active) return;
  if (pending) visitPending = {};
  if (active) clearFollow("menu");
  showToast("Berhenti mengikuti pemain");
  LOGI("Follow stopped from the menu%s", pending ? " during zone change" : "");
}

// Runs once per guest update. The guest list can rebuild on a zone change, so
// the key is looked up again. A missing guest or a guest in another zone ends
// the follow; the camera returns to the body when free cam is off.
void tickFollow(void* managerGuest) {
  if (!followKey[0]) return;
  void* manager = readPtr(managerGuest, fieldManagerGuest);
  if (!manager || guestsInRoom(managerGuest) <= 0) {
    clearFollow("room closed");
    showToast("Pemain yang diikuti keluar");
    LOGI("Follow stopped: room no longer exists");
    return;
  }
  void* guest = findGuest(managerGuest, followKey);
  if (!guest) {
    clearFollow("guest left");
    showToast("Pemain yang diikuti keluar");
    LOGI("Follow stopped: guest left the room");
    return;
  }
  void* zone = readPtr(manager, fieldManagerZone);
  int32_t current = zone ? readInt(zone, fieldZoneCurrent) : 0;
  int32_t guestZone = readInt(guest, fieldGuestZone);
  if (guestZone != current) {
    clearFollow("guest changed zone");
    showToast("Ikuti berhenti karena pemain pindah zona");
    LOGI("Follow stopped: guest zone %d, local zone %d", guestZone, current);
    return;
  }
  void* physics = readPtr(guest, fieldGuestPhysics);
  float tileX = 0.0f;
  float tileY = 0.0f;
  if (readPhysicsTile(physics, tileX, tileY)) updateFollowPlayer(tileX, tileY);
}

// Visit reads the guest body, the guest zone, and the local zone on the same
// manager. The guest set is already resolved by findFieldMenu.
bool findFieldVisit() {
  void* klassGuest = fieldElementClass(fieldItemGuest);
  if (!klassGuest) return false;
  if (!findField(klassGuest, "phy", fieldGuestPhysics) ||
      !findField(klassGuest, "zone", fieldGuestZone))
    return false;
  if (!findField(fieldClass(fieldManagerGuest), "zone", fieldManagerZone))
    return false;
  return findField(fieldClass(fieldManagerZone), "current", fieldZoneCurrent);
}

// Cross-zone visit reads the live load object and the constant objects the
// door transfer uses. Every field is resolved through its owner type, so the
// nested state classes do not depend on their simple names.
bool findFieldVisitZone() {
  void* managerClass = fieldClass(fieldManagerGuest);
  if (!findField(managerClass, "main", fieldManagerMain) ||
      !findField(managerClass, "data", fieldManagerData))
    return false;
  if (!findField(fieldClass(fieldManagerData), "world", fieldDataWorld))
    return false;
  if (!findField(fieldClass(fieldDataWorld), "load", fieldWorldLoad))
    return false;
  void* loadClass = fieldClass(fieldWorldLoad);
  if (!findField(loadClass, "_zone", fieldLoadZone) ||
      !findField(loadClass, "_state", fieldLoadState) ||
      !findField(loadClass, "_step", fieldLoadStep) ||
      !findField(loadClass, "step", fieldLoadStepValue))
    return false;
  void* zoneClass = fieldClass(fieldLoadZone);
  if (!findField(zoneClass, "id", fieldZoneId) ||
      !findField(zoneClass, "state", fieldZoneState) ||
      !findField(zoneClass, "_state", fieldZoneStates))
    return false;
  if (!findField(fieldClass(fieldZoneStates), "door", fieldZoneStateDoor) ||
      !findField(fieldClass(fieldLoadState), "zone__Add", fieldStateZoneAdd) ||
      !findField(fieldClass(fieldLoadStep), "end", fieldStepEnd) ||
      !findField(fieldClass(fieldManagerMain), "state", fieldMainState))
    return false;

  if (!findStateAcrossFields()) return false;
  return target(T_ZONE_ACROSS).addr && target(T_ZONE_ACROSS_CARRY).addr &&
         target(T_WORLD_LOAD_START).addr;
}

}  // namespace room
