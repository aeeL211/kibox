#include "feature_flags.h"
#include "hook_manager.h"
#include "hooks.h"
#include "il2cpp_api.h"
#include "log.h"
#include "room_internal.h"
#include "targets.h"

namespace {

Field componentSize = {};
Field tileManager = {};
Field worldSizeTile = {};
Field worldSizeLimit = {};
Field multiSizeWorld = {};
Field widthLimit = {};
Field heightLimit = {};
Field presetTop = {};
Field widthPreset = {};
Field heightPreset = {};
Field limitMulti = {};
bool limitReady = false;
// The tile manager lowers the world size limit to this device tier at boot.
// The values read before the first raise are the ones to put back when the
// switch turns off.
bool limitSaved = false;
int32_t limitWidthBase = 0;
int32_t limitHeightBase = 0;
int32_t limitMultiBase = 0;
Field explodeManager = {};
Field managerZone = {};
Field zoneActive = {};
bool zoneReady = false;

Field fieldPlayerManager = {};
Field fieldManagerMulti = {};
Field fieldMultiClient = {};
Field fieldClientPermission = {};
Field fieldPermissionBuild = {};
Field fieldPermissionDestroy = {};
Field fieldPermissionSave = {};
Field fieldManagerDoll = {};
Field fieldDollPermission = {};
Field fieldDollInteract = {};
Field fieldDollMove = {};
Field fieldDollSetting = {};
bool permissionReady = false;
bool dollPermissionReady = false;

// The host owns build, destroy, and save-world permission. The hooks force the
// local flags on while the feature is active, so the last host value is kept
// here. A field is only written back when the host sent it.
bool hostKnownBuild = false;
bool hostKnownDestroy = false;
bool hostKnownSave = false;
bool hostBuild = false;
bool hostDestroy = false;
bool hostSave = false;

// The host also owns the three doll permissions. Keep the raw values so the
// local fields can be put back when the switch turns off.
bool hostKnownDollInteract = false;
bool hostKnownDollMove = false;
bool hostKnownDollSetting = false;
bool hostDollInteract = false;
bool hostDollMove = false;
bool hostDollSetting = false;

// Borrowed host answer. Only the calling thread sees it, and only while one
// wrapped room action runs, so UI and session checks keep the real answer.
thread_local int hostBorrowDepth = 0;

// Hides the borrow for one call. The host dispatcher accepts only the request
// form of a tile removal; the broadcast form is ignored there, so a borrowed
// send would remove the block on this device and nowhere else. With the borrow
// hidden the send facade takes the guest path, which builds the request the
// host already knows how to apply and rebroadcast. Outside a borrow this does
// nothing.
class HostBorrowSuspend {
 public:
  HostBorrowSuspend() : depth(hostBorrowDepth) { hostBorrowDepth = 0; }
  ~HostBorrowSuspend() { hostBorrowDepth = depth; }
  HostBorrowSuspend(const HostBorrowSuspend&) = delete;
  HostBorrowSuspend& operator=(const HostBorrowSuspend&) = delete;

 private:
  int depth;
};

// The host holds build, destroy, and save-world permission and rejects anything
// guests try outside that. The mod therefore forces all three flags on the
// client as well. Without the local flags the build and destroy input never
// sends a packet, and the Enforce and Across hooks below would have nothing to
// rewrite. The host sends the save flag once at the start, and the guest gets
// no other chance to enable it. The save flag follows the same switch. The raw
// host value is kept so turning the switch off puts the local flags back.
void hookPermissionStart(void* self, bool build, bool destroy, bool save,
                         void* method) {
  hostBuild = build;
  hostDestroy = destroy;
  hostSave = save;
  hostKnownBuild = true;
  hostKnownDestroy = true;
  hostKnownSave = true;
  LOGI("Permission: game start build=%d destroy=%d", build, destroy);
  auto original = reinterpret_cast<void (*)(void*, bool, bool, bool, void*)>(
      target(T_PERMISSION_START).orig);
  if (!original) return;
  bool roomOther = features().permissionRoomOther;
  original(self, roomOther ? true : build, roomOther ? true : destroy,
           roomOther ? true : save, method);
}

// The host can change either permission while the room is running. The local
// flag is forced again on every receive so the input stays available.
void hookPermissionBuild(void* self, bool permission, void* method) {
  hostBuild = permission;
  hostKnownBuild = true;
  auto original = reinterpret_cast<void (*)(void*, bool, void*)>(
      target(T_PERMISSION_BUILD).orig);
  if (!original) return;
  original(self, features().permissionRoomOther ? true : permission, method);
}

void hookPermissionDestroy(void* self, bool permission, void* method) {
  hostDestroy = permission;
  hostKnownDestroy = true;
  auto original = reinterpret_cast<void (*)(void*, bool, void*)>(
      target(T_PERMISSION_DESTROY).orig);
  if (!original) return;
  original(self, features().permissionRoomOther ? true : permission, method);
}

void hookPermissionSave(void* self, bool permission, void* method) {
  hostSave = permission;
  hostKnownSave = true;
  LOGI("Permission: save world accepted");
  auto original = reinterpret_cast<void (*)(void*, bool, void*)>(
      target(T_PERMISSION_SAVE).orig);
  if (!original) return;
  original(self, features().permissionRoomOther ? true : permission, method);
}

// The host owns interact, move, and setting for every doll in the room. The
// hooks force all three local flags on while the feature is active, keeping the
// raw host values so the switch can restore them. The receive methods ignore a
// value equal to the current field, so the restore writes the fields directly
// in applyRoomPermission instead of calling back into the game.
void hookDollPermissionStart(void* self, bool interact, bool move, bool setting,
                             void* method) {
  hostDollInteract = interact;
  hostDollMove = move;
  hostDollSetting = setting;
  hostKnownDollInteract = true;
  hostKnownDollMove = true;
  hostKnownDollSetting = true;
  LOGI("Doll permission: game start interact=%d move=%d setting=%d", interact,
       move, setting);
  auto original = reinterpret_cast<void (*)(void*, bool, bool, bool, void*)>(
      target(T_DOLL_PERMISSION_START).orig);
  if (!original) return;
  bool force = features().permissionRoomOther;
  original(self, force ? true : interact, force ? true : move,
           force ? true : setting, method);
}

void hookDollPermissionInteract(void* self, bool permission, void* method) {
  hostDollInteract = permission;
  hostKnownDollInteract = true;
  auto original = reinterpret_cast<void (*)(void*, bool, void*)>(
      target(T_DOLL_PERMISSION_INTERACT).orig);
  if (!original) return;
  original(self, features().permissionRoomOther ? true : permission, method);
}

void hookDollPermissionMove(void* self, bool permission, void* method) {
  hostDollMove = permission;
  hostKnownDollMove = true;
  auto original = reinterpret_cast<void (*)(void*, bool, void*)>(
      target(T_DOLL_PERMISSION_MOVE).orig);
  if (!original) return;
  original(self, features().permissionRoomOther ? true : permission, method);
}

void hookDollPermissionSetting(void* self, bool permission, void* method) {
  hostDollSetting = permission;
  hostKnownDollSetting = true;
  auto original = reinterpret_cast<void (*)(void*, bool, void*)>(
      target(T_DOLL_PERMISSION_SETTING).orig);
  if (!original) return;
  original(self, features().permissionRoomOther ? true : permission, method);
}

int permissionValue(bool known, bool value) {
  return known ? (value ? 1 : 0) : -1;
}

// Host answer while a wrapped room action runs. The game uses this answer to
// choose between the local apply plus broadcast (host) and a request to the
// real host (guest). Menu, disconnect, and room close checks run outside a
// borrow, so they still see the real answer.
bool hookStatusHost(void* self, void* method) {
  if (hostBorrowDepth > 0) return true;
  auto original =
      reinterpret_cast<bool (*)(void*, void*)>(target(T_STATUS_HOST).orig);
  return original ? original(self, method) : false;
}

// Admin is the answer the tile, door, and world checks use. The real Admin also
// reads the host's hack flag, which would still deny a borrowed guest, so the
// borrow answers here directly and leaves every call outside a borrow alone.
bool hookStatusAdmin(void* self, void* method) {
  if (hostBorrowDepth > 0) return true;
  auto original =
      reinterpret_cast<bool (*)(void*, void*)>(target(T_STATUS_ADMIN).orig);
  return original ? original(self, method) : false;
}

// The build and protection-block entries reject a client before the host branch
// runs, so the guest would still see the refusal message even when Host and
// Admin answer true. During a borrow the local player is the host, so Client
// answers false.
bool hookStatusClient(void* self, void* method) {
  if (hostBorrowDepth > 0) return false;
  auto original =
      reinterpret_cast<bool (*)(void*, void*)>(target(T_STATUS_CLIENT).orig);
  return original ? original(self, method) : false;
}

// Doll placement asks the doll manager whether the caller owns the world. The
// game never asks Host here, so the borrow has to answer this one directly.
bool hookDollOwner(void* self, void* method) {
  if (hostBorrowDepth > 0) return true;
  auto original =
      reinterpret_cast<bool (*)(void*, void*)>(target(T_DOLL_OWNER).orig);
  return original ? original(self, method) : false;
}

// When the player becomes a guest, the host decides on its own whether tile and
// object changes are accepted. These five hooks force the flag the host trusts
// on the packets the client sends: Enforce for tiles and Across for objects.
// The other flags are passed through as-is.
//
// The same hooks borrow the host answer, so the send facade takes its broadcast
// path instead of asking the real host. That is what makes an edit that the
// game applied locally reach the host and every other guest.
//
// Free cam keeps the local body out of the sender's view, so the game's own
// name effect on other devices must be suppressed as well. Enforce (tiles) and
// name (objects) are the game's own flags for that, and they work on the
// receiving clients, which is what a local SetActive cannot do.
void hookSendTileAdd(void* self, float x, float y, int id, void* str, int font,
                     bool eff, bool enforce, bool callback, void* method) {
  auto original = reinterpret_cast<void (*)(void*, float, float, int, void*,
                                            int, bool, bool, bool, void*)>(
      target(T_SEND_TILE_ADD).orig);
  if (!original) return;
  HostBorrow host;
  bool force = features().permissionRoomOther.load() || freeCamEngaged();
  original(self, x, y, id, str, font, eff, force ? true : enforce, callback,
           method);
}

void hookSendTileReplace(void* self, float rx, float ry, int rid, void* rstr,
                         int rfont, float ax, float ay, int aid, void* astr,
                         int afont, bool eff, bool enforce, bool callback,
                         void* method) {
  auto original = reinterpret_cast<void (*)(
      void*, float, float, int, void*, int, float, float, int, void*, int, bool,
      bool, bool, void*)>(target(T_SEND_TILE_REPLACE).orig);
  if (!original) return;
  HostBorrow host;
  // Free cam hides the local body, so the tile name effect must not betray the
  // sender either. Enforce makes the receiving clients skip that effect.
  bool force = features().permissionRoomOther.load() || freeCamEngaged();
  original(self, rx, ry, rid, rstr, rfont, ax, ay, aid, astr, afont, eff,
           force ? true : enforce, callback, method);
}

// The host only applies the request form of this packet. The borrow is hidden
// for this send, even when a room action around it borrows the host answer, so
// the game builds the request instead of a broadcast the host ignores. The host
// then applies the removal and sends it to every guest.
void hookSendTileRemove(void* self, float x, float y, int id, void* str,
                        int effType, bool enforce, bool destroy, bool callback,
                        void* method) {
  auto original = reinterpret_cast<void (*)(void*, float, float, int, void*,
                                            int, bool, bool, bool, void*)>(
      target(T_SEND_TILE_REMOVE).orig);
  if (!original) return;
  bool force = features().permissionRoomOther.load() || freeCamEngaged();
  HostBorrowSuspend suspend;
  original(self, x, y, id, str, effType, force ? true : enforce, destroy,
           callback, method);
}

void hookSendObjAdd(void* self, int z, int id, void* key, float x, float y,
                    int dir, bool eff, bool name, bool across, void* method) {
  auto original = reinterpret_cast<void (*)(
      void*, int, int, void*, float, float, int, bool, bool, bool, void*)>(
      target(T_SEND_OBJ_ADD).orig);
  if (!original) return;
  HostBorrow host;
  original(self, z, id, key, x, y, dir, eff, freeCamEngaged() ? false : name,
           features().permissionRoomOther ? true : across, method);
}

void hookSendObjRemove(void* self, int id, void* key, bool eff, bool name,
                       bool across, void* method) {
  auto original =
      reinterpret_cast<void (*)(void*, int, void*, bool, bool, bool, void*)>(
          target(T_SEND_OBJ_REMOVE).orig);
  if (!original) return;
  HostBorrow host;
  original(self, id, key, eff, freeCamEngaged() ? false : name,
           features().permissionRoomOther ? true : across, method);
}

// Local edit entries. The game checks the host answer inside these calls, so a
// borrow makes it apply the change locally and then broadcast it. The eraser
// and item entries carry the protected-area check; the build entry carries the
// tile placement. With the switch off the calls run unchanged.
void hookTileChange(void* self, float worldX, float worldY, float tileX,
                    float tileY, bool paint, void* method) {
  HostBorrow host;
  auto original =
      reinterpret_cast<void (*)(void*, float, float, float, float, bool,
                                void*)>(target(T_TILE_CHANGE).orig);
  if (original) original(self, worldX, worldY, tileX, tileY, paint, method);
}

void hookTileChangeItem(void* self, int toolbar, float worldX, float worldY,
                        float tileX, float tileY, bool paint, void* method) {
  HostBorrow host;
  auto original =
      reinterpret_cast<void (*)(void*, int, float, float, float, float, bool,
                                void*)>(target(T_TILE_CHANGE_ITEM).orig);
  if (original)
    original(self, toolbar, worldX, worldY, tileX, tileY, paint, method);
}

void hookTileChangeEraser(void* self, float worldX, float worldY, float tileX,
                          float tileY, bool paint, void* method) {
  HostBorrow host;
  auto original =
      reinterpret_cast<void (*)(void*, float, float, float, float, bool,
                                void*)>(target(T_TILE_CHANGE_ERASER).orig);
  if (original) original(self, worldX, worldY, tileX, tileY, paint, method);
}

// Door editor. End is the commit entry; it checks the host answer before it
// changes the local door and sends the new link.
void hookDoorEnd(void* self, void* method) {
  HostBorrow host;
  auto original =
      reinterpret_cast<void (*)(void*, void*)>(target(T_DOOR_END).orig);
  if (original) original(self, method);
}

// World settings. The storage panel asks this before it enables its world
// buttons, and Enable opens the host-only page. Change is the host path that
// applies the new background, period, or weather locally and broadcasts it.
bool hookStorageHostButton(void* self, void* method) {
  HostBorrow host;
  auto original = reinterpret_cast<bool (*)(void*, void*)>(
      target(T_STORAGE_HOST_BUTTON).orig);
  return original ? original(self, method) : false;
}

void hookWindowEnable(void* self, int type, void* method) {
  HostBorrow host;
  auto original = reinterpret_cast<void (*)(void*, int, void*)>(
      target(T_WINDOW_ENABLE).orig);
  if (original) original(self, type, method);
}

void hookBackgroundChange(void* self, int id, void* method) {
  HostBorrow host;
  auto original =
      reinterpret_cast<void (*)(void*, int, void*)>(target(T_BG_CHANGE).orig);
  if (original) original(self, id, method);
}

void hookPeriodChange(void* self, int id, void* method) {
  HostBorrow host;
  auto original = reinterpret_cast<void (*)(void*, int, void*)>(
      target(T_PERIOD_CHANGE).orig);
  if (original) original(self, id, method);
}

void hookWeatherChange(void* self, int id, bool sound, void* method) {
  HostBorrow host;
  auto original = reinterpret_cast<void (*)(void*, int, bool, void*)>(
      target(T_WEATHER_CHANGE).orig);
  if (original) original(self, id, sound, method);
}

// Host-only send facades. The door send carries the new link, and the two
// explosion sends carry the player tumble and camera shake. Borrowing the host
// answer turns each one into a broadcast.
void hookSendDoor(void* self, int zone, int x, int y, int id, int type,
                  void* name, int targetType, int targetZone, int targetX,
                  int targetY, void* method) {
  HostBorrow host;
  auto original =
      reinterpret_cast<void (*)(void*, int, int, int, int, int, void*, int, int,
                                int, int, void*)>(target(T_SEND_DOOR).orig);
  if (original)
    original(self, zone, x, y, id, type, name, targetType, targetZone, targetX,
             targetY, method);
}

void hookSendExplodePlayer(void* self, int zone, float x, float y, int step,
                           void* method) {
  HostBorrow host;
  auto original =
      reinterpret_cast<void (*)(void*, int, float, float, int, void*)>(
          target(T_SEND_EXPLODE_PLAYER).orig);
  if (original) original(self, zone, x, y, step, method);
}

void hookSendExplodeShake(void* self, float x, float y, void* method) {
  HostBorrow host;
  auto original = reinterpret_cast<void (*)(void*, float, float, void*)>(
      target(T_SEND_EXPLODE_SHAKE).orig);
  if (original) original(self, x, y, method);
}

// The TNT explosion does not use the Tile__Remove packet but Explosion_Range,
// which the host rejects when the guest has no destroy permission. The admin
// path inside Update__Range_ instead calls Update__Range__ on the local device.
// From there the game sends the tile and object removal requests that the hooks
// above already force. When the feature is on, that local path is used. On the
// host and in single player the result matches vanilla.
void hookExplodeRange(void* self, float x, float y, int step, void* method) {
  auto original = reinterpret_cast<void (*)(void*, float, float, int, void*)>(
      target(T_EXPLODE_RANGE).orig);
  if (!original) return;
  Target& apply = target(T_EXPLODE_APPLY);
  if (!features().permissionRoomOther || !zoneReady || !apply.addr ||
      !apply.method) {
    original(self, x, y, step, method);
    return;
  }
  void* zone = readPtr(readPtr(self, explodeManager), managerZone);
  if (!zone) {
    original(self, x, y, step, method);
    return;
  }
  // addr is the code address of the method; method is only the MethodInfo that
  // is the last hidden argument. Calling the MethodInfo as a function would
  // jump into data and hang the game.
  auto local = reinterpret_cast<void (*)(void*, int, float, float, int, void*)>(
      apply.addr);
  local(self, readInt(zone, zoneActive), x, y, step, apply.method);
}

// The range call only queues the blast. On the next frames _Update removes the
// queued tiles and objects, and that removal asks Admin. The borrow has to
// cover the update, not the queue call, or a guest blast never reaches the
// tiles.
void hookExplodeUpdate(void* self, void* method) {
  HostBorrow host;
  auto original =
      reinterpret_cast<void (*)(void*, void*)>(target(T_EXPLODE_UPDATE).orig);
  if (original) original(self, method);
}

// The room list drops every room whose world size is above this device's limit.
// The join panel and the info panel use the same test. Answering true keeps
// that room listed whatever its size.
bool hookSizeRoom(void* self, int width, int height, void* method) {
  if (!features().roomSize) {
    auto original = reinterpret_cast<bool (*)(void*, int, int, void*)>(
        target(T_ROOM_SIZE).orig);
    return original ? original(self, width, height, method) : false;
  }
  return true;
}

// The size page reads max.w and max.h as the slider limits. The tile manager
// lowers that limit to this device tier at boot, long before the hook exists.
// Restoring the game's top preset each time the page opens loosens that limit
// without invented numbers. The room area follows the new limit. The values
// read before the first raise are kept so the switch can put the device limit
// back.
void raiseLimitWorld(void* self) {
  if (!limitReady) return;
  void* manager = readPtr(self, componentSize);
  void* tile = readPtr(manager, tileManager);
  void* world = readPtr(tile, worldSizeTile);
  void* limit = readPtr(world, worldSizeLimit);
  void* preset = readPtr(limit, presetTop);
  if (!preset) return;
  int32_t width = readInt(preset, widthPreset);
  int32_t height = readInt(preset, heightPreset);
  if (width <= 0 || height <= 0) return;
  int32_t widthOld = readInt(limit, widthLimit);
  int32_t heightOld = readInt(limit, heightLimit);
  if (!limitSaved) {
    limitSaved = true;
    limitWidthBase = widthOld;
    limitHeightBase = heightOld;
    limitMultiBase = readInt(readPtr(world, multiSizeWorld), limitMulti);
  }
  if (widthOld >= width && heightOld >= height) return;
  writeInt(limit, widthLimit, width);
  writeInt(limit, heightLimit, height);
  writeInt(readPtr(world, multiSizeWorld), limitMulti, width * height);
  LOGI("World size limit raised from %dx%d to %dx%d", widthOld, heightOld,
       width, height);
}

// With the switch off, the page must build the vanilla slider again. Only
// values read before the first raise are written back, never a guess.
void resetLimitWorld(void* self) {
  if (!limitReady || !limitSaved) return;
  void* manager = readPtr(self, componentSize);
  void* tile = readPtr(manager, tileManager);
  void* world = readPtr(tile, worldSizeTile);
  void* limit = readPtr(world, worldSizeLimit);
  if (!limit) return;
  if (readInt(limit, widthLimit) == limitWidthBase &&
      readInt(limit, heightLimit) == limitHeightBase)
    return;
  writeInt(limit, widthLimit, limitWidthBase);
  writeInt(limit, heightLimit, limitHeightBase);
  writeInt(readPtr(world, multiSizeWorld), limitMulti, limitMultiBase);
  LOGI("World size limit restored to %dx%d", limitWidthBase, limitHeightBase);
}

// This page builds the slider and the current size inside this call. The limit
// is therefore changed before the original runs, so the first open already sees
// it.
void hookLimit(void* self, void* method) {
  if (features().roomSize)
    raiseLimitWorld(self);
  else
    resetLimitWorld(self);
  auto original =
      reinterpret_cast<void (*)(void*, void*)>(target(T_WORLD_CAP).orig);
  if (original) original(self, method);
}

bool findFieldSizeWorld() {
  if (!findField(classOf("UI__Menu__World__New__Setting__Size"), "a",
                 componentSize))
    return false;
  void* managerClass = fieldClass(componentSize);
  if (!findField(managerClass, "tile", tileManager)) return false;
  void* klassTile = fieldClass(tileManager);
  if (!findField(klassTile, "_world_Size", worldSizeTile)) return false;
  void* klassWorld = fieldClass(worldSizeTile);
  if (!findField(klassWorld, "max", worldSizeLimit) ||
      !findField(klassWorld, "multi", multiSizeWorld))
    return false;
  void* klassLimit = fieldClass(worldSizeLimit);
  if (!findField(klassLimit, "w", widthLimit) ||
      !findField(klassLimit, "h", heightLimit) ||
      !findField(klassLimit, "_3", presetTop))
    return false;
  void* klassPreset = fieldClass(presetTop);
  return findField(klassPreset, "w", widthPreset) &&
         findField(klassPreset, "h", heightPreset) &&
         findField(fieldClass(multiSizeWorld), "max", limitMulti);
}

bool findFieldZoneExplode() {
  if (!findField(classOf("Tile__Explode"), "a", explodeManager)) return false;
  if (!findField(fieldClass(explodeManager), "zone", managerZone)) return false;
  return findField(fieldClass(managerZone), "current", zoneActive);
}

bool findFieldPermission() {
  void* playerClass = classOf("Player__Manager");
  if (!findField(playerClass, "a", fieldPlayerManager)) return false;
  void* managerClass = fieldClass(fieldPlayerManager);
  if (!findField(managerClass, "multi", fieldManagerMulti)) return false;
  void* multiClass = fieldClass(fieldManagerMulti);
  if (!findField(multiClass, "client", fieldMultiClient)) return false;
  if (!findField(fieldClass(fieldMultiClient), "_permission",
                 fieldClientPermission))
    return false;
  void* permissionClass = fieldClass(fieldClientPermission);
  return findField(permissionClass, "build", fieldPermissionBuild) &&
         findField(permissionClass, "destroy_", fieldPermissionDestroy) &&
         findField(permissionClass, "save_World", fieldPermissionSave);
}

bool findFieldDollPermission() {
  void* playerClass = classOf("Player__Manager");
  if (!findField(playerClass, "a", fieldPlayerManager)) return false;
  void* managerClass = fieldClass(fieldPlayerManager);
  if (!findField(managerClass, "doll", fieldManagerDoll)) return false;
  void* dollClass = fieldClass(fieldManagerDoll);
  if (!findField(dollClass, "_permission", fieldDollPermission)) return false;
  void* permissionClass = fieldClass(fieldDollPermission);
  return findField(permissionClass, "interact", fieldDollInteract) &&
         findField(permissionClass, "move", fieldDollMove) &&
         findField(permissionClass, "setting", fieldDollSetting);
}

}  // namespace

HostBorrow::HostBorrow() : active(features().permissionRoomOther.load()) {
  if (active) ++hostBorrowDepth;
}

HostBorrow::~HostBorrow() {
  if (active) --hostBorrowDepth;
}

// Called from the player update hook, on the game thread. The local flags only
// drive the build, destroy, save, and doll permission checks, so writing the
// fields is enough. Guest interaction settings are forced or restored through
// a direct field write too. No receive method runs here and no packet is sent.
void applyRoomPermission(void* playerManager) {
  if (!features().permissionApply.exchange(false) || !playerManager) return;
  bool force = features().permissionRoomOther;
  void* manager = readPtr(playerManager, fieldPlayerManager);
  if (!manager) return;
  if (permissionReady) {
    void* multi = readPtr(manager, fieldManagerMulti);
    void* client = multi ? readPtr(multi, fieldMultiClient) : nullptr;
    void* permission =
        client ? readPtr(client, fieldClientPermission) : nullptr;
    if (permission) {
      if (force) {
        writeBool(permission, fieldPermissionBuild, true);
        writeBool(permission, fieldPermissionDestroy, true);
        writeBool(permission, fieldPermissionSave, true);
      } else {
        if (hostKnownBuild)
          writeBool(permission, fieldPermissionBuild, hostBuild);
        if (hostKnownDestroy)
          writeBool(permission, fieldPermissionDestroy, hostDestroy);
        if (hostKnownSave)
          writeBool(permission, fieldPermissionSave, hostSave);
        LOGI("Permission: local flags restored build=%d destroy=%d save=%d",
             permissionValue(hostKnownBuild, hostBuild),
             permissionValue(hostKnownDestroy, hostDestroy),
             permissionValue(hostKnownSave, hostSave));
      }
    }
  }
  if (dollPermissionReady) {
    void* doll = readPtr(manager, fieldManagerDoll);
    void* dollPermission = doll ? readPtr(doll, fieldDollPermission) : nullptr;
    if (dollPermission) {
      if (force) {
        writeBool(dollPermission, fieldDollInteract, true);
        writeBool(dollPermission, fieldDollMove, true);
        writeBool(dollPermission, fieldDollSetting, true);
      } else {
        if (hostKnownDollInteract)
          writeBool(dollPermission, fieldDollInteract, hostDollInteract);
        if (hostKnownDollMove)
          writeBool(dollPermission, fieldDollMove, hostDollMove);
        if (hostKnownDollSetting)
          writeBool(dollPermission, fieldDollSetting, hostDollSetting);
        LOGI("Doll permission: restored interact=%d move=%d setting=%d",
             permissionValue(hostKnownDollInteract, hostDollInteract),
             permissionValue(hostKnownDollMove, hostDollMove),
             permissionValue(hostKnownDollSetting, hostDollSetting));
      }
    }
  }
  room::applyInteractionPermission(manager);
}

void installMultiplayerHook() {
  permissionReady = findFieldPermission();
  LOGI("Permission fields %s",
       permissionReady ? "OK" : "missing, off waits for host");
  dollPermissionReady = findFieldDollPermission();
  LOGI("Doll permission fields %s",
       dollPermissionReady ? "OK" : "missing, off waits for host");
  installHook(target(T_STATUS_HOST), reinterpret_cast<void*>(hookStatusHost));
  installHook(target(T_STATUS_ADMIN), reinterpret_cast<void*>(hookStatusAdmin));
  installHook(target(T_STATUS_CLIENT),
              reinterpret_cast<void*>(hookStatusClient));
  installHook(target(T_DOLL_OWNER), reinterpret_cast<void*>(hookDollOwner));
  installHook(target(T_EXPLODE_UPDATE),
              reinterpret_cast<void*>(hookExplodeUpdate));
  installHook(target(T_PERMISSION_START),
              reinterpret_cast<void*>(hookPermissionStart));
  installHook(target(T_PERMISSION_BUILD),
              reinterpret_cast<void*>(hookPermissionBuild));
  installHook(target(T_PERMISSION_DESTROY),
              reinterpret_cast<void*>(hookPermissionDestroy));
  installHook(target(T_PERMISSION_SAVE),
              reinterpret_cast<void*>(hookPermissionSave));
  installHook(target(T_DOLL_PERMISSION_START),
              reinterpret_cast<void*>(hookDollPermissionStart));
  installHook(target(T_DOLL_PERMISSION_INTERACT),
              reinterpret_cast<void*>(hookDollPermissionInteract));
  installHook(target(T_DOLL_PERMISSION_MOVE),
              reinterpret_cast<void*>(hookDollPermissionMove));
  installHook(target(T_DOLL_PERMISSION_SETTING),
              reinterpret_cast<void*>(hookDollPermissionSetting));
  installHook(target(T_ROOM_SIZE), reinterpret_cast<void*>(hookSizeRoom));
  limitReady = findFieldSizeWorld();
  LOGI("World size field %s",
       limitReady ? "OK" : "missing, limit stays per device");
  installHook(target(T_WORLD_CAP), reinterpret_cast<void*>(hookLimit));
  installHook(target(T_SEND_TILE_ADD),
              reinterpret_cast<void*>(hookSendTileAdd));
  installHook(target(T_SEND_TILE_REPLACE),
              reinterpret_cast<void*>(hookSendTileReplace));
  installHook(target(T_SEND_TILE_REMOVE),
              reinterpret_cast<void*>(hookSendTileRemove));
  installHook(target(T_SEND_OBJ_ADD), reinterpret_cast<void*>(hookSendObjAdd));
  installHook(target(T_SEND_OBJ_REMOVE),
              reinterpret_cast<void*>(hookSendObjRemove));
  installHook(target(T_TILE_CHANGE), reinterpret_cast<void*>(hookTileChange));
  installHook(target(T_TILE_CHANGE_ITEM),
              reinterpret_cast<void*>(hookTileChangeItem));
  installHook(target(T_TILE_CHANGE_ERASER),
              reinterpret_cast<void*>(hookTileChangeEraser));
  installHook(target(T_DOOR_END), reinterpret_cast<void*>(hookDoorEnd));
  installHook(target(T_STORAGE_HOST_BUTTON),
              reinterpret_cast<void*>(hookStorageHostButton));
  installHook(target(T_WINDOW_ENABLE),
              reinterpret_cast<void*>(hookWindowEnable));
  installHook(target(T_BG_CHANGE),
              reinterpret_cast<void*>(hookBackgroundChange));
  installHook(target(T_PERIOD_CHANGE),
              reinterpret_cast<void*>(hookPeriodChange));
  installHook(target(T_WEATHER_CHANGE),
              reinterpret_cast<void*>(hookWeatherChange));
  installHook(target(T_SEND_DOOR), reinterpret_cast<void*>(hookSendDoor));
  installHook(target(T_SEND_EXPLODE_PLAYER),
              reinterpret_cast<void*>(hookSendExplodePlayer));
  installHook(target(T_SEND_EXPLODE_SHAKE),
              reinterpret_cast<void*>(hookSendExplodeShake));
  zoneReady = findFieldZoneExplode();
  LOGI("Explosion zone field %s",
       zoneReady ? "OK" : "missing, explosion still goes through host");
  installHook(target(T_EXPLODE_RANGE),
              reinterpret_cast<void*>(hookExplodeRange));
}
