#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>

#include "feature_flags.h"
#include "hook_manager.h"
#include "hooks.h"
#include "il2cpp_api.h"
#include "log.h"
#include "player_internal.h"
#include "player_service.h"
#include "targets.h"

namespace {

// Teleport rejects a tile far outside any world before it writes anything.
constexpr int32_t kLimitTeleport = 1024;

// World height is used to translate menu Y into the game UI Y.
// Tile__Manager.Display__Y computes UI Y = tile Y - h/2, so
// tile Y = UI Y + h/2.
Field fieldActorTile = {};
Field worldSizeField = {};
Field fieldHeightWorld = {};

// The game's tile position lives in Physics.pos, separate from the Unity
// Transform. The Transform is only a visual rewritten every frame, so teleport
// writes the physics position together with all of its trail points.
Field fieldTrail = {};
Field fieldTrailPrev = {};
Field fieldTrailCheck = {};
Field fieldTrailNew = {};
Field fieldTrailEnd = {};

// The initial teleport scale comes from the game tile size, with the player
// collider as fallback. The `size` field is the size in world units, while
// `tile_Size` is the number of tiles occupied.
Field fieldCollider = {};
Field fieldSizeCollider = {};
Field fieldSizeTile = {};
Field fieldSizeTileW = {};
Field fieldSizeTileH = {};
Field fieldSizePixel = {};
// Two different classes use the name _Tile. The hook binds the class that has
// pixel_Size once at install. The full scan is not repeated every frame.
void* klassTile = nullptr;

// A tile can be a fractional Vector2 or a Vector2Int. The field type is read
// once when the hook is installed so writes do not guess the width of each
// field.
bool tileRound = false;

struct VerifyTeleport {
  int remaining;
  const char* label;
  float tileX;
  float tileY;
  body::Vector2 world;
};
VerifyTeleport verify = {};

int logSpeed = -1;
int logGravity = -1;
int logHeightWorld = -1;

bool tryScaleInitial(void* physics);

}  // namespace

namespace body {

Field fieldActorPlayer = {};
Field localPlayerField = {};
Field fieldPhysics = {};
Field fieldPosition = {};
Field fieldWorld = {};
Field fieldTile = {};

// Teleport clears the extra speed before a write, so the next frame does not
// pull the body back. Motion scaling uses the same fields.
Field fieldSpeed = {};
Field fieldSpeedX = {};
Field fieldSpeedY = {};
Field fieldSpeedAdd = {};
Field fieldSpeedAddX = {};
Field fieldSpeedAddY = {};
Field fieldFresh = {};
Field fieldMargin = {};

// The down+jump descent and free cam input share the key keep field.
Field fieldKeyKeep = {};

Calibration calibration = {};

bool localPlayer(void* manager) {
  void* global = readPtr(manager, fieldActorPlayer);
  return global && readPtr(global, localPlayerField) == manager;
}

bool readVector(void* object, const Field& field, Vector2& value) {
  if (!object || !field.field) return false;
  Field y = field;
  y.offset += sizeof(float);
  value.x = readFloat(object, field);
  value.y = readFloat(object, y);
  return std::isfinite(value.x) && std::isfinite(value.y);
}

void writeVector(void* object, Field field, const Vector2& value) {
  if (!object || !field.field) return;
  writeFloat(object, field, value.x);
  field.offset += sizeof(float);
  writeFloat(object, field, value.y);
}

bool readTile(void* position, Vector2& value) {
  if (!position || !fieldTile.field) return false;
  if (!tileRound) return readVector(position, fieldTile, value);
  Field y = fieldTile;
  y.offset += sizeof(int32_t);
  value.x = static_cast<float>(readInt(position, fieldTile));
  value.y = static_cast<float>(readInt(position, y));
  return std::isfinite(value.x) && std::isfinite(value.y);
}

// Rounded tiles must not use library rounding. The value is written to an int32
// field, so shift by half toward the right direction before truncating.
int32_t roundTile(float value) {
  return static_cast<int32_t>(value >= 0.0f ? value + 0.5f : value - 0.5f);
}

void writeTile(void* position, float x, float y) {
  if (!position || !fieldTile.field) return;
  if (!tileRound) {
    Vector2 value = {x, y};
    writeVector(position, fieldTile, value);
    return;
  }
  writeInt(position, fieldTile, roundTile(x));
  Field fieldY = fieldTile;
  fieldY.offset += sizeof(int32_t);
  writeInt(position, fieldY, roundTile(y));
}

// World height in tiles. The game UI puts Y 0 at the world center, so
// UI Y = tile Y - h/2. If the field is not readable yet, 0 means no shift and
// tile Y is used as-is.
int32_t heightWorldTile(void* managerPlayer) {
  if (!managerPlayer || !fieldActorPlayer.field || !fieldActorTile.field ||
      !worldSizeField.field || !fieldHeightWorld.field)
    return 0;
  void* manager = readPtr(managerPlayer, fieldActorPlayer);
  void* tile = manager ? readPtr(manager, fieldActorTile) : nullptr;
  void* size = tile ? readPtr(tile, worldSizeField) : nullptr;
  int32_t height = size ? readInt(size, fieldHeightWorld) : 0;
  return height > 0 && height <= 100000 ? height : 0;
}

Vector2 toWorld(float tileX, float tileY, const Vector2& currentWorld,
                const Vector2& tileNow, bool hasTileNow) {
  float scale = calibration.ready ? calibration.scale : 1.0f;
  // The current reference point cancels the fixed offset between tile and
  // world. This formula therefore stays correct even when the Y axis zero point
  // was never computed.
  if (hasTileNow) {
    Vector2 result = {currentWorld.x + (tileX - tileNow.x) * scale,
                      currentWorld.y + (tileY - tileNow.y) * scale};
    return result;
  }
  Vector2 result = {tileX * scale, tileY * scale};
  if (calibration.hasReference) {
    result.x = calibration.offsetX + tileX * scale;
    result.y = calibration.offsetY + tileY * scale;
  }
  return result;
}

bool writePositionPhysics(void* position, float tileX, float tileY,
                          const Vector2& world) {
  if (!position || !fieldWorld.field) return false;

  writeVector(position, fieldWorld, world);
  writeTile(position, tileX, tileY);

  void* trail = readPtr(position, fieldTrail);
  if (trail) {
    writeVector(trail, fieldTrailPrev, world);
    writeVector(trail, fieldTrailCheck, world);
    writeVector(trail, fieldTrailNew, world);
    writeVector(trail, fieldTrailEnd, world);
  }
  // The next reference point is the teleport target, not the old point whose
  // distance can be thousands of tiles. Calibration therefore does not use this
  // jump as a motion sample.
  calibration.hasReference = true;
  calibration.referenceWorldX = world.x;
  calibration.referenceWorldY = world.y;
  calibration.referenceTileX = tileX;
  calibration.referenceTileY = tileY;
  float scale = calibration.ready ? calibration.scale : 1.0f;
  calibration.offsetX = world.x - tileX * scale;
  calibration.offsetY = world.y - tileY * scale;
  return true;
}

void clearSpeed(void* physics) {
  void* speed = readPtr(physics, fieldSpeed);
  if (!speed) return;
  writeFloat(speed, fieldSpeedX, 0.0f);
  writeFloat(speed, fieldSpeedY, 0.0f);
  // The extra speed is also used by Pos__Check on the next frame, so any step
  // remaining before the teleport must be cleared as well.
  void* extra = readPtr(speed, fieldSpeedAdd);
  if (!extra) return;
  writeFloat(extra, fieldSpeedAddX, 0.0f);
  writeFloat(extra, fieldSpeedAddY, 0.0f);
}

// The game uses this flag to rebuild the tiles around the body, so the target
// tile is used on the next frame.
void refreshTile(void* physics) {
  if (fieldFresh.field) writeBool(physics, fieldFresh, true);
}

float getMultiple(int32_t value, float minimum, float maximum) {
  float result = static_cast<float>(value) / 10.0f;
  if (!std::isfinite(result)) return 1.0f;
  if (result < minimum) return minimum;
  if (result > maximum) return maximum;
  return result;
}

bool validTeleportTile(float tileX, float tileY, const char* label) {
  if (tileX >= -kLimitTeleport && tileX <= kLimitTeleport &&
      tileY >= -kLimitTeleport && tileY <= kLimitTeleport)
    return true;
  LOGE("%s rejected: tile=(%.2f, %.2f) outside limit -%d..%d", label, tileX,
       tileY, kLimitTeleport, kLimitTeleport);
  return false;
}

// The menu teleport and a body-moving visit both end here with tile
// coordinates, so the UI Y shift stays in applyTeleport. The down+jump descent
// repeats this every step, so it turns the per-step log off.
bool moveToTile(void* manager, float tileX, float tileY, const char* label,
                bool verbose) {
  if (!validTeleportTile(tileX, tileY, label)) return false;
  void* physics = readPtr(manager, fieldPhysics);
  if (!physics) {
    LOGE("%s: player physics not found", label);
    return false;
  }
  void* position = readPtr(physics, fieldPosition);
  if (!position) {
    LOGE("%s: physics position unreadable", label);
    return false;
  }

  Vector2 oldWorld = {};
  Vector2 tileOld = {};
  bool hasWorld = readVector(position, fieldWorld, oldWorld);
  bool hasTile = readTile(position, tileOld);
  if (!hasWorld) {
    LOGE("%s rejected: world position unreadable", label);
    return false;
  }
  tryScaleInitial(physics);
  if (verbose && hasTile) {
    LOGI("%s: before tile=(%.2f, %.2f) world=(%.1f, %.1f)", label, tileOld.x,
         tileOld.y, oldWorld.x, oldWorld.y);
  } else if (verbose) {
    LOGI("%s: before world=(%.1f, %.1f), tile unreadable", label, oldWorld.x,
         oldWorld.y);
  }

  Vector2 newWorld = toWorld(tileX, tileY, oldWorld, tileOld, hasTile);
  if (!std::isfinite(newWorld.x) || !std::isfinite(newWorld.y)) {
    LOGE("%s rejected: converted result is not a number", label);
    return false;
  }
  if (verbose && !calibration.ready)
    LOGI("%s: scale not calibrated, tile units used as-is", label);

  if (verbose) {
    LOGI(
        "%s: target tile=(%.2f, %.2f) world=(%.1f, %.1f) scale=%.2f "
        "offset=(%.2f, %.2f)",
        label, tileX, tileY, newWorld.x, newWorld.y,
        calibration.ready ? calibration.scale : 1.0f, calibration.offsetX,
        calibration.offsetY);
  }
  if (!writePositionPhysics(position, tileX, tileY, newWorld)) {
    LOGE("%s: physics position cannot be written", label);
    return false;
  }
  clearSpeed(physics);
  refreshTile(physics);
  // The body moved, so the camera offset takes the new position on the next
  // frame. The camera itself stays at its free position, and the body hold
  // follows the new spot.
  if (freeCamera.active) {
    freeCamera.playerWorld = newWorld;
    freeCamera.playerTile = {tileX, tileY};
    anchorFreeCamBody(newWorld, {tileX, tileY});
  }

  if (verbose) {
    verify.remaining = 3;
    verify.label = label;
    verify.tileX = tileX;
    verify.tileY = tileY;
    verify.world = newWorld;
  }
  return true;
}

}  // namespace body

namespace {

using namespace body;

void storePosition(bool hasTile, const Vector2& tile, const Vector2& world) {
  player::storePosition(hasTile, tile.x, tile.y, world.x, world.y);
}

// Player movement gives a (tile, world) pair. Their ratio is the world units
// per tile, and the scale is the same for both axes. A new sample is used only
// after a move of at least four tiles so tile number rounding does not dominate
// the result.
bool addSample(float deltaTile, float deltaWorld, const char* axis) {
  if (fabsf(deltaTile) < 4.0f) return false;
  float candidate = deltaWorld / deltaTile;
  if (!std::isfinite(candidate) || candidate < 0.05f || candidate > 4096.0f)
    return false;
  if (!calibration.fromMotion) {
    calibration.scale = candidate;
    calibration.fromMotion = true;
    calibration.sample = 1;
    LOGI("Teleport: scale %.2f from %s motion", candidate, axis);
    return true;
  }
  calibration.scale = calibration.scale * 0.8f + candidate * 0.2f;
  calibration.sample++;
  if (calibration.sample % 8 == 0)
    LOGI("Teleport: scale %.2f from %d samples", calibration.scale,
         calibration.sample);
  return true;
}

// The initial teleport scale comes from the game tile size. If that field is
// not readable yet, the player collider is the fallback. The `size` field is
// the body size in world units, while `tile_Size` is the number of tiles
// occupied. Player motion replaces the collider guess on the first sample.
bool tryScaleInitial(void* physics) {
  if (calibration.certain || !physics) return false;

  // _Tile.pixel_Size is the size of one tile in world units and applies to
  // both axes, so its value does not depend on the player model.
  if (klassTile && fieldSizePixel.field) {
    void* staticFlag = dataFieldStatic(klassTile);
    int32_t pixels = staticFlag ? readInt(staticFlag, fieldSizePixel) : 0;
    if (pixels > 0) {
      calibration.scale = static_cast<float>(pixels);
      calibration.ready = true;
      calibration.certain = true;
      LOGI("Teleport: initial scale %.2f from pixel_Size", calibration.scale);
      return true;
    }
  }

  if (calibration.ready) return false;

  if (!fieldCollider.field || !fieldSizeCollider.field ||
      !fieldSizeTile.field || !fieldSizeTileW.field || !fieldSizeTileH.field)
    return false;
  void* collider = readPtr(physics, fieldCollider);
  if (!collider) return false;
  void* tileSize = readPtr(collider, fieldSizeTile);
  if (!tileSize) return false;

  Vector2 size = {};
  if (!readVector(collider, fieldSizeCollider, size)) return false;
  float tileW = readFloat(tileSize, fieldSizeTileW);
  float tileH = readFloat(tileSize, fieldSizeTileH);

  float candidate = 0.0f;
  if (std::isfinite(tileW) && tileW > 0.01f && size.x > 0.01f)
    candidate = size.x / tileW;
  else if (std::isfinite(tileH) && tileH > 0.01f && size.y > 0.01f)
    candidate = size.y / tileH;
  if (!std::isfinite(candidate) || candidate < 0.05f || candidate > 4096.0f)
    return false;

  calibration.scale = candidate;
  calibration.ready = true;
  LOGI("Teleport: initial scale %.2f from collider", candidate);
  return true;
}

void updateCalibration(const Vector2& world, const Vector2& tile) {
  if (!calibration.hasReference) {
    calibration.referenceWorldX = world.x;
    calibration.referenceWorldY = world.y;
    calibration.referenceTileX = tile.x;
    calibration.referenceTileY = tile.y;
    float scale = calibration.ready ? calibration.scale : 1.0f;
    calibration.offsetX = world.x - tile.x * scale;
    calibration.offsetY = world.y - tile.y * scale;
    calibration.hasReference = true;
    return;
  }

  // The scale from pixel_Size is certain, so motion samples must not replace
  // it. The zero point is still updated for the path without a tile field.
  if (calibration.certain) {
    calibration.offsetX = world.x - tile.x * calibration.scale;
    calibration.offsetY = world.y - tile.y * calibration.scale;
    return;
  }

  float deltaTileX = tile.x - calibration.referenceTileX;
  float deltaTileY = tile.y - calibration.referenceTileY;
  if (fabsf(deltaTileX) < 0.5f && fabsf(deltaTileY) < 0.5f) return;

  bool accepted = false;
  if (fabsf(deltaTileX) >= fabsf(deltaTileY)) {
    accepted =
        addSample(deltaTileX, world.x - calibration.referenceWorldX, "X");
  } else {
    accepted =
        addSample(deltaTileY, world.y - calibration.referenceWorldY, "Y");
  }
  if (!accepted) return;

  calibration.ready = true;
  calibration.referenceWorldX = world.x;
  calibration.referenceWorldY = world.y;
  calibration.referenceTileX = tile.x;
  calibration.referenceTileY = tile.y;
  calibration.offsetX = world.x - tile.x * calibration.scale;
  calibration.offsetY = world.y - tile.y * calibration.scale;
}

void verifyTeleport(void* position) {
  if (verify.remaining <= 0) return;
  verify.remaining--;
  if (verify.remaining > 0) return;

  Vector2 world = {};
  Vector2 tile = {};
  bool hasWorld = readVector(position, fieldWorld, world);
  bool hasTile = readTile(position, tile);
  if (!hasWorld) {
    LOGE("%s: position after move unreadable", verify.label);
    return;
  }
  if (hasTile) {
    LOGI(
        "%s: after tile=(%.2f, %.2f) world=(%.1f, %.1f) delta=(%.2f, %.2f)/"
        "(%.1f, %.1f)",
        verify.label, tile.x, tile.y, world.x, world.y, tile.x - verify.tileX,
        tile.y - verify.tileY, world.x - verify.world.x,
        world.y - verify.world.y);
  } else {
    LOGI("%s: after world=(%.1f, %.1f) delta=(%.1f, %.1f)", verify.label,
         world.x, world.y, world.x - verify.world.x, world.y - verify.world.y);
  }
}

void applyTeleport(void* manager) {
  TeleportRequest& request = teleportRequest();
  if (!request.waiting.exchange(false)) return;

  int32_t tileX = request.x.load();
  int32_t uiY = request.y.load();
  if (tileX < -kLimitTeleport || tileX > kLimitTeleport ||
      uiY < -kLimitTeleport || uiY > kLimitTeleport) {
    LOGE("Teleport rejected: X %d, Y UI %d outside limit -%d..%d", tileX, uiY,
         kLimitTeleport, kLimitTeleport);
    return;
  }
  // The menu uses the game UI Y: 0 is the world center, the same as
  // Tile__Manager.Display__Y (tile Y - h/2). Physics uses tile Y, so the
  // teleport adds half the world height to the UI Y.
  int32_t tileY = uiY + heightWorldTile(manager) / 2;
  moveToTile(manager, static_cast<float>(tileX), static_cast<float>(tileY),
             "Teleport");
}

void applyVisit(void* manager) {
  VisitRequest& request = visitRequest();
  if (!request.waiting.exchange(false)) return;
  float tileX = request.x.load();
  float tileY = request.y.load();
  if (freeCamEngaged()) {
    moveFreeCameraTo(tileX, tileY, "Kunjungi");
    return;
  }
  moveToTile(manager, tileX, tileY, "Kunjungi");
}

void checkTileType() {
  if (!fieldTile.field) return;
  void* klass = fieldClass(fieldTile);
  const char* name = klass ? apiIl2cpp().className(klass) : nullptr;
  tileRound = name && strstr(name, "Int") != nullptr;
  LOGI("Teleport: tile field %s (%s)", name ? name : "unnamed",
       tileRound ? "integer" : "fractional");
}

bool findFieldPhysics(void* managerClass) {
  if (!findField(managerClass, "phy", fieldPhysics)) return false;
  void* klassPhysics = fieldClass(fieldPhysics);
  if (!findField(klassPhysics, "pos", fieldPosition) ||
      !findField(klassPhysics, "speed", fieldSpeed) ||
      !findField(klassPhysics, "refresh", fieldFresh) ||
      !findField(klassPhysics, "margin", fieldMargin))
    return false;

  void* klassPosition = fieldClass(fieldPosition);
  if (!findField(klassPosition, "world", fieldWorld) ||
      !findField(klassPosition, "_world", fieldTrail))
    return false;
  // Tile is the position physics uses to look for collisions. Without this
  // field teleport writes world only again and can be pulled back to the old
  // tile.
  if (!findField(klassPosition, "tile", fieldTile))
    LOGE("Tile field not found, teleport uses world only");
  checkTileType();

  void* klassTrail = fieldClass(fieldTrail);
  if (!findField(klassTrail, "prev", fieldTrailPrev) ||
      !findField(klassTrail, "check", fieldTrailCheck) ||
      !findField(klassTrail, "new_", fieldTrailNew) ||
      !findField(klassTrail, "end", fieldTrailEnd))
    return false;

  void* klassSpeed = fieldClass(fieldSpeed);
  if (!findField(klassSpeed, "x", fieldSpeedX) ||
      !findField(klassSpeed, "y", fieldSpeedY))
    return false;

  // Pos__Check uses add to compute the next step. If this field is missing,
  // the speed hook is skipped but teleport and No Clip still run.
  if (!findField(klassSpeed, "add", fieldSpeedAdd) ||
      !findField(fieldClass(fieldSpeedAdd), "x", fieldSpeedAddX) ||
      !findField(fieldClass(fieldSpeedAdd), "y", fieldSpeedAddY)) {
    fieldSpeedAdd = {};
    fieldSpeedAddX = {};
    fieldSpeedAddY = {};
    LOGE("Field speed.add not found; player Speed and Gravity disabled");
  } else {
    LOGI("Extra speed field ready");
  }

  // The collider is only used to guess the initial teleport scale. If any of
  // the fields is missing, teleport still uses the scale from player motion.
  if (findField(klassPhysics, "collider", fieldCollider) &&
      findField(fieldClass(fieldCollider), "size", fieldSizeCollider) &&
      findField(fieldClass(fieldCollider), "tile_Size", fieldSizeTile) &&
      findField(fieldClass(fieldSizeTile), "w", fieldSizeTileW) &&
      findField(fieldClass(fieldSizeTile), "h", fieldSizeTileH)) {
    LOGI("Collider field ready");
  } else {
    fieldSizeCollider = {};
    fieldSizeTile = {};
    fieldSizeTileW = {};
    fieldSizeTileH = {};
    LOGE("Collider field incomplete; teleport initial scale skipped");
  }
  return true;
}

// Manager.tile._world_Size.h is the world height in tiles. It is the same
// source as Tile__Manager.Display__Y while the zone list is not ready. The mod
// uses this field to translate the menu Y to the game UI Y. If the field is
// missing, tile Y is used as-is and only a warning is logged.
bool findFieldWorld() {
  if (!findField(fieldClass(fieldActorPlayer), "tile", fieldActorTile) ||
      !findField(fieldClass(fieldActorTile), "_world_Size", worldSizeField) ||
      !findField(fieldClass(worldSizeField), "h", fieldHeightWorld)) {
    fieldActorTile = {};
    worldSizeField = {};
    fieldHeightWorld = {};
    LOGE("World height field incomplete; Y Point uses tile as-is");
    return false;
  }
  LOGI("World height field ready");
  return true;
}

}  // namespace

// The mod resolves the local player comparison fields before it installs the
// feature hooks. Hooks that run for every player can then tell guest bodies
// apart from the first call. installPlayerHook calls this function too.
void findLocalPlayerFields() {
  void* managerClass = classOf("Player__Manager");
  findField(managerClass, "a", body::fieldActorPlayer);
  findField(fieldClass(body::fieldActorPlayer), "player", body::localPlayerField);
}

// Comparison used by hooks that run on state owned by every player. While the
// comparison fields are not ready, the feature keeps running as before so it
// does not die silently when a field name changes.
bool isLocalPlayerHook(void* manager) {
  if (!manager) return false;
  if (!body::fieldActorPlayer.field || !body::localPlayerField.field) return true;
  return body::localPlayer(manager);
}

bool readPhysicsTile(void* physics, float& x, float& y) {
  if (!physics || !body::fieldPosition.field || !body::fieldTile.field)
    return false;
  void* position = readPtr(physics, body::fieldPosition);
  body::Vector2 tile = {};
  if (!body::readTile(position, tile)) return false;
  x = tile.x;
  y = tile.y;
  return true;
}

void requestVisitTile(float tileX, float tileY) {
  VisitRequest& request = visitRequest();
  request.x.store(tileX);
  request.y.store(tileY);
  request.waiting.store(true);
}

// Called at the end of the local player update, on the game thread. Game
// position and physics must not be touched from the menu thread.
void onPlayerUpdate(void* manager) {
  if (!isLocalPlayerHook(manager)) return;
  applyWorldOverride(manager);
  applyRoomPermission(manager);
  if (!body::fieldActorPlayer.field || !body::localPlayerField.field ||
      !body::fieldPhysics.field)
    return;
  if (!body::localPlayer(manager)) return;

  void* physics = readPtr(manager, body::fieldPhysics);
  void* position = physics ? readPtr(physics, body::fieldPosition) : nullptr;
  int32_t height = body::heightWorldTile(manager);
  if (height != logHeightWorld) {
    logHeightWorld = height;
    if (height > 0)
      LOGI("UI Y point: world height %d tiles, UI Y 0 at tile %d", height,
           height / 2);
    else
      LOGI("UI Y point: world height unreadable, tile Y used as-is");
  }
  if (position) {
    body::Vector2 world = {};
    body::Vector2 tile = {};
    bool hasWorld = body::readVector(position, body::fieldWorld, world);
    bool hasTile = body::readTile(position, tile);
    int32_t zone = body::currentZone(readPtr(manager, body::fieldActorPlayer));
    if (hasWorld && hasTile) tryScaleInitial(physics);
    if (hasWorld) {
      body::holdFreeCamBody(physics, position, world, tile, hasTile);
      body::syncFreeCamera(manager, world, tile, hasTile, height, zone);
    }
    // The body is held, so live motion is not a tile scale sample while
    // free cam runs.
    if (hasWorld && hasTile) updateCalibration(world, tile);
    if (hasWorld && player::servePosition()) {
      body::Vector2 tileUi =
          body::freeCamera.active ? body::freeCamera.tile : tile;
      body::Vector2 worldUi =
          body::freeCamera.active ? body::freeCamera.world : world;
      tileUi.y -= static_cast<float>(height) * 0.5f;
      storePosition(body::freeCamera.active || hasTile, tileUi, worldUi);
    }
    verifyTeleport(position);
  }

  applyTeleport(manager);
  applyVisit(manager);
  body::applyDrop(manager);

  int speedValue = features().speedPlayer.load();
  if (speedValue != logSpeed) {
    logSpeed = speedValue;
    LOGI("Player speed: %.1fx",
         body::getMultiple(speedValue, 0.5f, 5.0f));
  }
  int gravityValue = features().gravityPlayer.load();
  if (gravityValue != logGravity) {
    logGravity = gravityValue;
    LOGI("Player gravity: %.1fx",
         body::getMultiple(gravityValue, 0.0f, 3.0f));
  }
}

void installPlayerHook() {
  findLocalPlayerFields();
  void* managerClass = classOf("Player__Manager");
  if (!body::fieldActorPlayer.field || !body::localPlayerField.field) {
    LOGE(
        "Player field incomplete, Teleport, Speed, Gravity, and No Clip "
        "disabled");
    return;
  }
  if (!findFieldPhysics(managerClass)) {
    LOGE(
        "Player physics field incomplete, Teleport, Speed, and No Clip "
        "disabled");
    return;
  }
  LOGI("Player field OK");

  if (body::findDropFields())
    LOGI("Drop input field ready");
  else
    LOGE("Drop input field not found; down+jump descent stays off");

  findFieldWorld();

  klassTile = findKlassField("_Tile", "pixel_Size");
  if (klassTile && findField(klassTile, "pixel_Size", fieldSizePixel))
    LOGI("Tile size field ready");
  else
    LOGE(
        "Field pixel_Size not found; teleport initial scale uses the collider");

  body::installHookMotion();
  body::installFreeCamHooks();
  body::installNoClipHook();
}
