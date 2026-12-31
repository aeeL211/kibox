#pragma once

#include <cstdint>

#include "il2cpp_api.h"

// The player hooks are split by feature but all run on the local body, so the
// body fields and the position helpers they share live in player.cpp. Free cam
// and motion own the rest.
namespace body {

// Vector2 is two consecutive floats, written straight into the game struct
// field.
struct Vector2 {
  float x;
  float y;
};

// Pos.tile and Pos.world use different coordinate spaces. The difference
// between them gives one scale valid for both axes. Teleport therefore needs no
// guess of the Y zero point from the world/tile ratio, which can be off.
struct Calibration {
  bool ready;
  bool certain;
  bool fromMotion;
  float scale;
  int sample;
  float offsetX;
  float offsetY;
  bool hasReference;
  float referenceWorldX;
  float referenceWorldY;
  float referenceTileX;
  float referenceTileY;
};

struct FreeCamera {
  bool active;
  bool waitLogged;
  bool uiRestore;
  bool coordValid;
  bool holdValid;
  bool holdLogged;
  bool maskHidden;
  int32_t zone;
  int32_t height;
  int32_t coordX;
  int32_t coordY;
  Vector2 playerWorld;
  Vector2 playerTile;
  Vector2 world;
  Vector2 tile;
  Vector2 holdWorld;
  Vector2 holdTile;
};

// Follow keeps the free camera on one guest. The room hook owns the guest list,
// so it starts this mode and feeds the guest tile on every guest update.
struct FollowCamera {
  bool active;
  bool hasTile;
  double lastTime;
  Vector2 tile;
};

extern Field fieldActorPlayer;
extern Field localPlayerField;
extern Field fieldPhysics;
extern Field fieldPosition;
extern Field fieldWorld;
extern Field fieldTile;

// Teleport clears the extra speed before a write, so the next frame does not
// pull the body back. Motion scaling uses the same fields.
extern Field fieldSpeed;
extern Field fieldSpeedX;
extern Field fieldSpeedY;
extern Field fieldSpeedAdd;
extern Field fieldSpeedAddX;
extern Field fieldSpeedAddY;
extern Field fieldFresh;

// The movement box is resolved with the physics fields. Motion opens it for No
// Clip.
extern Field fieldMargin;

// The down+jump descent and free cam input share the key keep field.
extern Field fieldKeyKeep;

extern Calibration calibration;
extern FreeCamera freeCamera;
extern FollowCamera followCamera;
extern bool freeCamReady;
extern bool dropActive;

bool localPlayer(void* manager);
bool readVector(void* object, const Field& field, Vector2& value);
void writeVector(void* object, Field field, const Vector2& value);
bool readTile(void* position, Vector2& value);
void writeTile(void* position, float x, float y);
Vector2 toWorld(float tileX, float tileY, const Vector2& currentWorld,
                const Vector2& tileNow, bool hasTileNow);
bool writePositionPhysics(void* position, float tileX, float tileY,
                          const Vector2& world);
void clearSpeed(void* physics);
void refreshTile(void* physics);
float getMultiple(int32_t value, float minimum, float maximum);
bool validTeleportTile(float tileX, float tileY, const char* label);
bool moveToTile(void* manager, float tileX, float tileY, const char* label,
                bool verbose = true);

// player_camera.cpp
void anchorFreeCamBody(const Vector2& world, const Vector2& tile);
void moveFreeCameraTo(float tileX, float tileY, const char* label);
int32_t currentZone(void* managerActor);
void syncFreeCamera(void* manager, const Vector2& world, const Vector2& tile,
                    bool hasTile, int32_t height, int32_t zone);
bool holdFreeCamBody(void* physics, void* position, Vector2& world,
                     Vector2& tile, bool hasTile);
void installFreeCamHooks();

// player_motion.cpp
void applyDrop(void* manager);
bool findDropFields();
void installHookMotion();
void installNoClipHook();

}  // namespace body
