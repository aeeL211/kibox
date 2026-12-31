#include <cmath>
#include <cstdint>

#include "clock.h"
#include "feature_flags.h"
#include "hook_manager.h"
#include "hooks.h"
#include "il2cpp_api.h"
#include "log.h"
#include "player_internal.h"
#include "targets.h"

namespace {

using namespace body;

using FnDetect = void (*)(void*, void**, int32_t, float, float, void*);
using FnPosCheck = void (*)(void*, void**, void*);

// Limits used by No Clip. The values sit far beyond any world size, so the
// collision check can no longer shrink them again.
constexpr float kLimitFree = 1.0e9f;

Field fieldActorPhysics = {};
Field fieldDetectActor = {};

// Step limit used by the game's Speed_Limit. The value equals
// _Tile.pixel_Size - 1. The camera also reads it as the maximum distance before
// moving, so the scaled speed result must stay within it.
Field fieldLimitSpeed = {};
Field fieldLimitSpeedValue = {};

// Margin is the movement box recalculated every frame from the tiles around the
// body. The left, right, and top sides are opened, while the bottom is left
// alone so the floor is still stepped on. The down+jump descent opens the
// bottom as well for as long as the gesture is held.
Field fieldMarginTop = {};
Field fieldMarginLeft = {};
Field fieldMarginRight = {};
Field fieldMarginBottom = {};

// The down and jump keys of the local player. Holding both with No Clip on
// drops the body one tile per step, so a block of any type can be crossed.
Field fieldDropActor = {};
Field fieldDropManager = {};
Field fieldDropDown = {};
Field fieldDropJump = {};

// One tile per step while down and jump are held. At 60 fps the body crosses
// about eight blocks per second.
constexpr double kDropStepSeconds = 0.12;

double dropNextTime = 0.0;
bool stepReady = false;

// The game Speed_Limit clamps speed.add.x and speed.add.y to ±_speed.limit
// before Pos__Check. The mod scaling result uses the same limit, so a step
// never crosses more than one tile. A longer step leaves the border and the
// tiles in between without an update, and rendering breaks too.
float stepLimit(void* managerPhysics) {
  return readFloat(readPtr(managerPhysics, fieldLimitSpeed),
                   fieldLimitSpeedValue);
}

float clampStep(float value, float limit) {
  if (!std::isfinite(limit) || limit <= 0.0f) return value;
  if (value > limit) return limit;
  if (value < -limit) return -limit;
  return value;
}

// Physics__Manager.a points to Manager, and Manager.player is the local player.
// Pos__Check is called for every physics body, so the hook only touches the
// body that matches the local player's Player__Manager.phy.
bool physicsOwnedPlayer(void* managerPhysics, void* physics) {
  void* global = readPtr(managerPhysics, fieldActorPhysics);
  void* player = readPtr(global, localPlayerField);
  return player && readPtr(player, fieldPhysics) == physics;
}

// Pos__Check only computes _world.check = pos.world + speed.add. Every player
// movement, including flying, swimming, and sliding, goes through this point.
// The hook therefore scales the X speed and the downward Y component here, then
// restores them. The upward component is left alone so jumps stay the same.
void hookPosCheck(void* own, void** physics, void* method) {
  auto original = reinterpret_cast<FnPosCheck>(target(T_POS_CHECK).orig);
  if (!original) return;

  // The sliders are neutral by default, so the ownership chain is skipped for
  // every body while Speed and Gravity are off.
  float multiple = getMultiple(features().speedPlayer.load(), 0.5f, 5.0f);
  float ratio = getMultiple(features().gravityPlayer.load(), 0.0f, 3.0f);
  if (multiple == 1.0f && ratio == 1.0f) {
    original(own, physics, method);
    return;
  }

  void* object = physics ? *physics : nullptr;
  if (!object || !physicsOwnedPlayer(own, object)) {
    original(own, physics, method);
    return;
  }
  // The speed and gravity sliders scale the step right before it is turned
  // into _world.check, then the game values come back.
  void* speed = readPtr(object, fieldSpeed);
  void* extra = speed ? readPtr(speed, fieldSpeedAdd) : nullptr;
  if (!extra) {
    original(own, physics, method);
    return;
  }
  float originalX = readFloat(extra, fieldSpeedAddX);
  float originalY = readFloat(extra, fieldSpeedAddY);
  if (!std::isfinite(originalX) || !std::isfinite(originalY)) {
    original(own, physics, method);
    return;
  }

  float limit = stepLimit(own);
  if (multiple != 1.0f)
    writeFloat(extra, fieldSpeedAddX, clampStep(originalX * multiple, limit));
  // Only downward motion follows the gravity slider. The upward push from a
  // jump is left alone, so 0.0x makes the player float.
  if (ratio != 1.0f && originalY < 0.0f)
    writeFloat(extra, fieldSpeedAddY, clampStep(originalY * ratio, limit));

  original(own, physics, method);

  writeFloat(extra, fieldSpeedAddX, originalX);
  writeFloat(extra, fieldSpeedAddY, originalY);
}

// The player uses the tile movement box when stepping, so the left, right, and
// top sides are opened as wide as possible. The bottom side is left alone so
// the floor is still stepped on. The down+jump descent opens it for the same
// span. Only the entry that `clock` owns changes. Every _Set call recomputes
// that one entry, while other physics phases use the other entries and must
// keep their original movement box. Changing every entry keeps wall clipping
// active after the switch is turned off, because entries that are never
// recomputed keep the free values.
void freeWall(void* physics, int32_t clock) {
  void* margin = physics ? readPtr(physics, fieldMargin) : nullptr;
  if (!margin) return;
  int32_t count = lengthArray(margin);
  if (clock < 0 || clock >= count) return;
  char* data = arrayData(margin);
  void* entry = *reinterpret_cast<void**>(data + static_cast<size_t>(clock) *
                                                     sizeof(void*));
  if (!entry) return;
  writeFloat(entry, fieldMarginTop, kLimitFree);
  writeFloat(entry, fieldMarginLeft, -kLimitFree);
  writeFloat(entry, fieldMarginRight, kLimitFree);
  if (dropActive) writeFloat(entry, fieldMarginBottom, -kLimitFree);
}

// Physics detection runs for every body in the world, so only the body that
// matches the local player physics is freed.
bool physicsPlayerOwn(void* detect, void** physics) {
  void* global = readPtr(detect, fieldDetectActor);
  void* manager = readPtr(global, localPlayerField);
  void* object = physics ? *physics : nullptr;
  return manager && object && readPtr(manager, fieldPhysics) == object;
}

// Installed right after the movement box is computed from the tiles, and before
// the player uses it to step. The wall then disappears on the same frame.
void hookDetectPhysics(void* own, void** physics, int32_t clock, float posX,
                       float posY, void* method) {
  auto original = reinterpret_cast<FnDetect>(target(T_DETECT_SET).orig);
  if (!original) return;
  original(own, physics, clock, posX, posY, method);
  if (!features().noClip || !physicsPlayerOwn(own, physics)) return;
  freeWall(physics ? *physics : nullptr, clock);
}

bool findFieldMargin() {
  void* klassMargin = fieldElementClass(fieldMargin);
  if (!findField(klassMargin, "bottom", fieldMarginBottom)) {
    fieldMarginBottom = {};
    LOGE("Field margin.bottom not found; down+jump descent stays off");
  }
  return findField(klassMargin, "top", fieldMarginTop) &&
         findField(klassMargin, "left", fieldMarginLeft) &&
         findField(klassMargin, "right", fieldMarginRight);
}

}  // namespace

namespace body {

bool dropActive = false;

// Down and jump held together with No Clip on lower the body one tile per step.
// The teleport ignores the block type, and the freed bottom margin keeps the
// floor from pushing the body back. Releasing either key stops the descent.
void applyDrop(void* manager) {
  if (!fieldDropActor.field || !fieldMarginBottom.field) {
    dropActive = false;
    return;
  }
  void* playerInput = readPtr(manager, fieldDropActor);
  void* input = readPtr(playerInput, fieldDropManager);
  void* down = input ? readPtr(input, fieldDropDown) : nullptr;
  void* jump = input ? readPtr(input, fieldDropJump) : nullptr;
  bool held = features().noClip && down && jump &&
              readBool(down, fieldKeyKeep) && readBool(jump, fieldKeyKeep);
  if (!held) {
    dropActive = false;
    dropNextTime = 0.0;
    return;
  }
  dropActive = true;

  double now = nowSeconds();
  if (now < dropNextTime) return;
  void* physics = readPtr(manager, fieldPhysics);
  void* position = physics ? readPtr(physics, fieldPosition) : nullptr;
  Vector2 tile = {};
  if (!position || !readTile(position, tile)) return;
  if (moveToTile(manager, tile.x, tile.y - 1.0f, "Turun tembus dinding", false))
    dropNextTime = now + kDropStepSeconds;
}

// The down and jump keys of the local body. Player__Manager.input reaches
// Player__Input, whose own input field is the shared Input__Manager.
bool findDropFields() {
  void* managerClass = classOf("Player__Manager");
  if (!findField(managerClass, "input", fieldDropActor) ||
      !findField(fieldClass(fieldDropActor), "input", fieldDropManager))
    return false;
  void* inputClass = fieldClass(fieldDropManager);
  if (!findField(inputClass, "_down", fieldDropDown) ||
      !findField(inputClass, "jump", fieldDropJump))
    return false;
  // Free cam may already have resolved the same Key_ field.
  return fieldKeyKeep.field ||
         findField(fieldClass(fieldDropDown), "keep", fieldKeyKeep);
}

void installHookMotion() {
  // Pos__Check runs for every physics body, so Physics__Manager.a is needed to
  // recognize the local player. Speed and gravity use the same point, and the
  // step limit is read from the game's Physics__Manager._speed.limit.
  void* klassPhysicsManager = findClass("Physics__Manager");
  if (!findField(klassPhysicsManager, "a", fieldActorPhysics))
    LOGE("Physics manager field not found; player Speed and Gravity disabled");
  else if (!fieldSpeedAdd.field || !fieldSpeedAddX.field ||
           !fieldSpeedAddY.field)
    LOGE("Field speed.add incomplete; player Speed and Gravity disabled");
  else {
    if (findField(klassPhysicsManager, "_speed", fieldLimitSpeed) &&
        findField(fieldClass(fieldLimitSpeed), "limit", fieldLimitSpeedValue))
      LOGI("Speed limit field ready");
    else {
      fieldLimitSpeed = {};
      fieldLimitSpeedValue = {};
      LOGE("Speed limit field not found; step follows the game limit only");
    }
    stepReady =
        installHook(target(T_POS_CHECK), reinterpret_cast<void*>(hookPosCheck));
  }
}

void installNoClipHook() {
  void* klassDetect = findClass("Physics__Detect");
  bool readyWall =
      findField(klassDetect, "a", fieldDetectActor) && findFieldMargin();
  if (!readyWall || !target(T_DETECT_SET).addr) {
    LOGE("Wall clip field incomplete; No Clip disabled");
    return;
  }
  LOGI("Wall clip field ready");
  installHook(target(T_DETECT_SET), reinterpret_cast<void*>(hookDetectPhysics));
}

}  // namespace body
