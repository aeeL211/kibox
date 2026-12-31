#include <cmath>
#include <cstdint>
#include <cstdio>
#include <iterator>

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

using FnCameraTarget = void (*)(void*, void*);
using FnCameraPos = void (*)(void*, bool, void*);
using FnGuestRefresh = void (*)(void*, int32_t, void*);

// Free cam reads the camera target that the game computes, and the movement
// direction that the game derives from its own controls. The camera therefore
// needs no input handling of its own.
Field fieldCameraActor = {};
Field fieldCameraPos = {};
Field fieldCameraTarget = {};
// The view mask dims the screen around dark tiles. Free cam hides its root
// and skips its update, so the player always sees the room clearly.
Field fieldCameraViewMask = {};
Field fieldViewMaskRoot = {};
// The mask update only touches its root on a state change. Free cam restores
// the root once when it stops and leaves the game's own enabled flag in charge.
Field fieldViewMaskEnable = {};
// Guest__Manager.a points to Manager, which reaches the local player body. The
// arrow hook needs that chain to swap the body world while it runs.
Field fieldGuestActor = {};
Field fieldManagerUi = {};
Field fieldUiGameplay = {};
Field fieldUiCoordinate = {};
Field fieldManagerInput = {};
Field fieldInputDir = {};
Field fieldDirHor = {};
Field fieldDirVer = {};

// The game shows the build entry and the walk control only at certain zoom
// steps. The free camera is not tied to a step, so it forces both from here.
// The bottom bar holds the build entry and is forced as well, because the game
// empties it while the body sits or sleeps.
Field fieldCameraZoom = {};
Field fieldZoomStep = {};
Field fieldZoomStepData = {};
Field fieldZoomStepMax = {};
Field fieldUiControlPivot = {};
Field fieldUiBottomAnchorLeft = {};
Field fieldUiBottomAnchorRight = {};
Field fieldUiBottomPivots = {};
Field fieldUiShovel = {};
Field fieldShovelActive = {};
Field fieldUiShovelRoot = {};
Field fieldUiToolbarRoot = {};
Field fieldUiCursor = {};
Field fieldUiCursorBuild = {};
Field fieldBuildActive = {};

struct KeyField {
  const char* name;
  Field* field;
};
// Free cam clears only the walk keys for the whole player update. The body is
// otherwise left alone, so jump, action, pick, dash, and build keep working.
Field fieldKeyUp = {};
Field fieldKeyDown = {};
Field fieldKeyLeft = {};
Field fieldKeyRight = {};
Field fieldKeyAction = {};
Field fieldKeyPrev = {};
Field fieldKeyStart = {};
const KeyField freeCamKeys[] = {
    {"_up", &fieldKeyUp},
    {"_down", &fieldKeyDown},
    {"_left", &fieldKeyLeft},
    {"_right", &fieldKeyRight},
};

// The free camera follows the zone the body was in when the camera was
// released.
Field fieldManagerZone = {};
Field fieldZoneCurrent = {};

// Tiles per frame while a direction key is held. At 60 fps this crosses about
// 21 tiles per second, enough to explore a room without overshooting.
constexpr float kFreeCamStep = 0.35f;
// A second press of the same walk direction within this window after the first
// release toggles the fast camera step. The fast step stays on until the same
// gesture is repeated or free cam starts again.
constexpr double kFreeCamTapWindow = 0.35;
constexpr float kFreeCamFastStep = 3.0f;
// The body is held at the tile free cam found it on. The slack lets the game
// settle inside one tile without a write every frame.
constexpr float kFreeCamHoldSlack = 0.05f;
// Follow eases the view toward the guest tile instead of snapping to every
// guest update, so a guest that steps tile by tile still looks smooth. A jump
// farther than the snap distance is a teleport, so it is followed at once.
constexpr float kFollowSmooth = 18.0f;
constexpr float kFollowSnap = 8.0f;
constexpr double kFollowMaxGap = 0.25;

struct FreeCamTap {
  bool held;
  bool hasRelease;
  bool fast;
  int32_t hor;
  int32_t ver;
  double releaseTime;
};
FreeCamTap freeCamTap = {};

bool freeCamUiReady = false;

// Input__Manager.dir and the pressed walk keys of the local player, kept aside
// while its update runs.
void* heldDirection = nullptr;
int32_t heldDirHor = 0;
int32_t heldDirVer = 0;
struct HeldKey {
  void* object;
  bool prev;
  bool start;
  bool keep;
};
HeldKey heldKeys[std::size(freeCamKeys)] = {};
int heldKeyCount = 0;

// The game helper only calls SetActive when the object is in another state.
// Forcing the same object every frame therefore stays cheap.
void setVisible(void* gameObject, bool visible) {
  if (!gameObject) return;
  TargetId id = visible ? T_UI_ACTIVE_TRUE : T_UI_ACTIVE_FALSE;
  auto apply = reinterpret_cast<void (*)(void*, void*)>(target(id).addr);
  if (apply) apply(gameObject, target(id).method);
}

bool zoomMax(void* camera) {
  void* zoom = readPtr(camera, fieldCameraZoom);
  void* step = readPtr(zoom, fieldZoomStepData);
  return zoom && step &&
         readInt(zoom, fieldZoomStep) == readInt(step, fieldZoomStepMax);
}

void* freeCamGameplay(void* manager) {
  return readPtr(readPtr(manager, fieldManagerUi), fieldUiGameplay);
}

// The build entry sits in the bottom bar. The game empties that bar while the
// body sits or sleeps. The free camera shows the bar again, the same way the
// max zoom step does. Missing pivots leave the bar on the game's own rules.
void keepBottomBar(void* gameplay) {
  void* pivots = readPtr(gameplay, fieldUiBottomPivots);
  if (!pivots) return;
  int32_t count = lengthArray(pivots);
  char* data = arrayData(pivots);
  for (int32_t i = 0; i < count; ++i) {
    void* pivot = *reinterpret_cast<void**>(
        data + static_cast<size_t>(i) * sizeof(void*));
    setVisible(pivot, true);
  }
}

bool buildActive(void* gameplay) {
  void* cursor = readPtr(gameplay, fieldUiCursor);
  void* build = readPtr(cursor, fieldUiCursorBuild);
  return build && readBool(build, fieldBuildActive);
}

// The game hides the build entry and the walk control behind the zoom step. The
// free camera ignores that step. The build entry stays while the build cursor
// is off, and the block toolbar stays while it is on. The bottom anchors are
// forced too, because the game empties the bar while the body sits or sleeps.
void keepFreeCamUi(void* gameplay) {
  if (!freeCamUiReady || !gameplay) return;
  setVisible(readPtr(gameplay, fieldUiControlPivot), true);
  setVisible(readPtr(gameplay, fieldUiBottomAnchorLeft), true);
  setVisible(readPtr(gameplay, fieldUiBottomAnchorRight), true);
  keepBottomBar(gameplay);
  if (buildActive(gameplay)) {
    setVisible(readPtr(gameplay, fieldUiToolbarRoot), true);
    return;
  }
  setVisible(readPtr(gameplay, fieldUiShovelRoot), true);
}

// The zoom code restores these objects only on a zoom change. Turning the free
// camera off can skip that change, so apply the zoom rules once here.
void restoreFreeCamUi(void* camera, void* manager) {
  if (!freeCamUiReady) return;
  void* gameplay = freeCamGameplay(manager);
  if (!gameplay) return;
  bool max = zoomMax(camera);
  void* shovel = readPtr(gameplay, fieldUiShovel);
  bool shovelOn = shovel && readBool(shovel, fieldShovelActive);
  setVisible(readPtr(gameplay, fieldUiControlPivot), !max);
  setVisible(readPtr(gameplay, fieldUiToolbarRoot),
             max && buildActive(gameplay));
  setVisible(readPtr(gameplay, fieldUiShovelRoot), !shovelOn);
}

// The view mask dims the screen in dark tiles. Free cam hides its root and
// skips the mask update, so the room stays clear at any distance. The mask
// update only touches its root on a state change, so the root is put back once
// before the game update runs again.
void hookViewMask(void* own, void* method) {
  auto original = reinterpret_cast<void (*)(void*, void*)>(
      target(T_VIEW_MASK_UPDATE).orig);
  if (!original) return;
  if (freeCamEngaged()) {
    if (!freeCamera.maskHidden) {
      freeCamera.maskHidden = true;
      setVisible(readPtr(own, fieldViewMaskRoot), false);
    }
    return;
  }
  if (freeCamera.maskHidden) {
    freeCamera.maskHidden = false;
    bool enabled =
        !fieldViewMaskEnable.field || readBool(own, fieldViewMaskEnable);
    setVisible(readPtr(own, fieldViewMaskRoot), enabled);
    LOGI("Free cam view mask restored");
  }
  original(own, method);
}

// The game update can hide the bottom bar again after the camera hook. The free
// camera UI is applied once more at the end of that update.
void hookUiUpdate(void* own, void* method) {
  auto original = reinterpret_cast<void (*)(void*, void*)>(
      target(T_UI_UPDATE).orig);
  if (!original) return;
  original(own, method);
  if (freeCamEngaged()) keepFreeCamUi(own);
}

// The shovel button only turns the shovel on; the build cursor stays off, so
// taps do nothing. Build__Start is the game's own entry and seeds the cursor
// from the camera position, which is the free camera while it runs.
thread_local bool buildEnter = false;
void hookShovel(void* own, bool enable, bool init, void* method) {
  auto original = reinterpret_cast<void (*)(void*, bool, bool, void*)>(
      target(T_UI_SHOVEL).orig);
  if (!original) return;
  bool startBuild = enable && !init && !buildEnter && freeCamEngaged();
  original(own, enable, init, method);
  if (!startBuild) return;
  void* cursor = readPtr(own, fieldUiCursor);
  auto buildStart = reinterpret_cast<void (*)(void*, void*)>(
      target(T_BUILD_START).addr);
  if (!cursor || !buildStart) return;
  buildEnter = true;
  buildStart(cursor, target(T_BUILD_START).method);
  buildEnter = false;
}

void stopFreeCamera(const char* reason) {
  if (!freeCamera.active) return;
  freeCamera.active = false;
  freeCamera.uiRestore = true;
  freeCamera.holdValid = false;
  freeCamera.holdLogged = false;
  LOGI("Free cam off: %s", reason);
}

// Turning the switch off leaves the labels at the last camera position until
// the body changes tile, so the body position is written back once.
void restoreFreeCoord(void* manager, const Vector2& tile, int32_t height) {
  auto coord = reinterpret_cast<void (*)(void*, int32_t, int32_t, void*)>(
      target(T_COORD_REFRESH).orig);
  void* global = readPtr(manager, fieldActorPlayer);
  void* ui = readPtr(global, fieldManagerUi);
  void* gameplay = readPtr(ui, fieldUiGameplay);
  if (!coord || !gameplay || !readPtr(gameplay, fieldUiCoordinate)) return;
  coord(gameplay, static_cast<int32_t>(tile.x),
        static_cast<int32_t>(tile.y) - height / 2,
        target(T_COORD_REFRESH).method);
  freeCamera.coordValid = false;
}

// Input__Manager.dir already combines keyboard and on-screen controls, so the
// same direction moves the camera while the body stays put; diagonals
// normalize. A direction stays nonzero while a control is held. Only a release
// followed by the same press counts as a double tap.
void trackFreeCamTap(int32_t hor, int32_t ver) {
  if (hor == 0 && ver == 0) {
    if (freeCamTap.held) {
      freeCamTap.held = false;
      freeCamTap.hasRelease = true;
      freeCamTap.releaseTime = nowSeconds();
    }
    return;
  }
  if (freeCamTap.held) return;

  bool repeat = freeCamTap.hasRelease && hor == freeCamTap.hor &&
                ver == freeCamTap.ver &&
                nowSeconds() - freeCamTap.releaseTime <= kFreeCamTapWindow;
  if (repeat) {
    freeCamTap.fast = !freeCamTap.fast;
    LOGI("Free cam fast %s", freeCamTap.fast ? "on" : "off");
    // The pair is complete, so the next press starts a new pair.
    freeCamTap.hasRelease = false;
    freeCamTap.hor = 0;
    freeCamTap.ver = 0;
  } else {
    freeCamTap.hor = hor;
    freeCamTap.ver = ver;
  }
  freeCamTap.held = true;
}

void moveFreeCamera(void* manager) {
  if (followCamera.active) return;
  void* input = readPtr(manager, fieldManagerInput);
  void* dir = readPtr(input, fieldInputDir);
  int32_t hor = readInt(dir, fieldDirHor);
  int32_t ver = readInt(dir, fieldDirVer);
  trackFreeCamTap(hor, ver);
  if (hor == 0 && ver == 0) return;
  float x = static_cast<float>(hor);
  float y = static_cast<float>(ver);
  float step = kFreeCamStep * (freeCamTap.fast ? kFreeCamFastStep : 1.0f) /
               sqrtf(x * x + y * y);
  freeCamera.tile.x += x * step;
  freeCamera.tile.y += y * step;
  freeCamera.world.x += x * step * calibration.scale;
  freeCamera.world.y += y * step * calibration.scale;
}

// The game only refreshes the coordinate text when the body changes tile, so
// the camera position would leave stale numbers. The camera hook runs every
// frame and writes the free camera position with the game's own label writer.
void refreshFreeCoord(void* manager) {
  auto coord = reinterpret_cast<void (*)(void*, int32_t, int32_t, void*)>(
      target(T_COORD_REFRESH).orig);
  void* ui = readPtr(manager, fieldManagerUi);
  void* gameplay = readPtr(ui, fieldUiGameplay);
  if (!coord || !gameplay || !readPtr(gameplay, fieldUiCoordinate)) return;
  int32_t x = static_cast<int32_t>(freeCamera.tile.x);
  int32_t y = static_cast<int32_t>(freeCamera.tile.y) - freeCamera.height / 2;
  if (freeCamera.coordValid && freeCamera.coordX == x && freeCamera.coordY == y)
    return;
  coord(gameplay, x, y, target(T_COORD_REFRESH).method);
  freeCamera.coordX = x;
  freeCamera.coordY = y;
  freeCamera.coordValid = true;
}

// The game computes the camera target from the body every frame before it moves
// the camera toward that target. The hook shifts the target by the distance
// between the free camera and the body. The game's own follow offset is kept.
void hookCameraTarget(void* own, void* method) {
  auto original =
      reinterpret_cast<FnCameraTarget>(target(T_CAMERA_TARGET).orig);
  if (!original) return;
  void* manager = readPtr(own, fieldCameraActor);
  if (!freeCamera.active && freeCamera.uiRestore) {
    restoreFreeCamUi(own, manager);
    freeCamera.uiRestore = false;
  }
  if (freeCamera.active) moveFreeCamera(manager);
  original(own, method);
  if (!freeCamera.active) return;
  keepFreeCamUi(freeCamGameplay(manager));

  void* pos = readPtr(own, fieldCameraPos);
  Vector2 target = {};
  if (!pos || !readVector(pos, fieldCameraTarget, target)) return;
  // The body keeps its own physics, so the distance is read from the live body
  // position instead of a stored anchor.
  Vector2 bodyWorld = freeCamera.playerWorld;
  void* player = readPtr(manager, localPlayerField);
  void* physics = readPtr(player, fieldPhysics);
  void* bodyPos = readPtr(physics, fieldPosition);
  Vector2 live = {};
  if (bodyPos && readVector(bodyPos, fieldWorld, live)) bodyWorld = live;
  target.x += freeCamera.world.x - bodyWorld.x;
  target.y += freeCamera.world.y - bodyWorld.y;
  writeVector(pos, fieldCameraTarget, target);
  refreshFreeCoord(manager);
}

// The game moves the camera toward its target with a step clamped by
// Speed_Limit. The free camera is already at the position the mod wants, so the
// step is forced to the game's own instant path. The view then stays on the
// free position and a tap lands where the camera is, not where it was.
void hookCameraPos(void* own, bool speedLimit, void* method) {
  auto original = reinterpret_cast<FnCameraPos>(target(T_CAMERA_POS).orig);
  if (!original) return;
  original(own, freeCamera.active ? false : speedLimit, method);
}

// The arrows to other players take their direction and distance from the local
// body world. The free camera would otherwise leave them pointing from the body
// the player no longer sees. The body world is swapped for the camera world
// only while the game call runs. The live body value comes back right after, so
// the body itself never moves.
void hookGuestRefresh(void* own, int32_t index, void* method) {
  auto original =
      reinterpret_cast<FnGuestRefresh>(target(T_GUEST_REFRESH).orig);
  if (!original) return;
  if (!freeCamEngaged()) {
    original(own, index, method);
    return;
  }
  void* manager = readPtr(own, fieldGuestActor);
  void* player = readPtr(manager, localPlayerField);
  void* position = readPtr(readPtr(player, fieldPhysics), fieldPosition);
  Vector2 bodyWorld = {};
  if (!position || !readVector(position, fieldWorld, bodyWorld)) {
    original(own, index, method);
    return;
  }
  writeVector(position, fieldWorld, freeCamera.world);
  original(own, index, method);
  writeVector(position, fieldWorld, bodyWorld);
}

// The player coordinate text receives the body tile and its UI Y. Other callers
// keep their values; only the body coordinates are replaced with the free
// camera position.
bool playerCoord(int32_t x, int32_t y) {
  int32_t tileX = static_cast<int32_t>(freeCamera.playerTile.x);
  int32_t uiY =
      static_cast<int32_t>(freeCamera.playerTile.y) - freeCamera.height / 2;
  return x >= tileX - 1 && x <= tileX + 1 && y >= uiY - 2 && y <= uiY + 2;
}

void hookCoordRefresh(void* own, int32_t x, int32_t y, void* method) {
  auto original = reinterpret_cast<void (*)(void*, int32_t, int32_t, void*)>(
      target(T_COORD_REFRESH).orig);
  if (!original) return;
  if (freeCamera.active && playerCoord(x, y)) {
    x = static_cast<int32_t>(freeCamera.tile.x);
    y = static_cast<int32_t>(freeCamera.tile.y) - freeCamera.height / 2;
    freeCamera.coordX = x;
    freeCamera.coordY = y;
    freeCamera.coordValid = true;
  } else if (freeCamera.active) {
    freeCamera.coordValid = false;
  }
  original(own, x, y, method);
}

bool findFreeCameraFields() {
  void* cameraClass = classOf("Camera__Manager");
  if (!findField(cameraClass, "a", fieldCameraActor) ||
      !findField(cameraClass, "_pos", fieldCameraPos))
    return false;
  void* posClass = fieldClass(fieldCameraPos);
  if (!findField(posClass, "target", fieldCameraTarget)) return false;
  // Optional: without the mask fields free cam keeps the game view mask.
  if (!findField(cameraClass, "view_Mask", fieldCameraViewMask) ||
      !findField(fieldClass(fieldCameraViewMask), "root", fieldViewMaskRoot)) {
    fieldCameraViewMask = {};
    fieldViewMaskRoot = {};
    fieldViewMaskEnable = {};
  } else if (!findField(fieldClass(fieldCameraViewMask), "enable",
                        fieldViewMaskEnable)) {
    // Without the flag the root is restored as visible.
    fieldViewMaskEnable = {};
  }
  void* managerClass = fieldClass(fieldCameraActor);
  if (!findField(managerClass, "input", fieldManagerInput) ||
      !findField(managerClass, "ui", fieldManagerUi) ||
      !findField(managerClass, "zone", fieldManagerZone) ||
      !findField(fieldClass(fieldManagerZone), "current", fieldZoneCurrent))
    return false;
  void* uiClass = fieldClass(fieldManagerUi);
  if (!findField(uiClass, "gp", fieldUiGameplay)) return false;
  if (!findField(fieldClass(fieldUiGameplay), "_coordinate", fieldUiCoordinate))
    return false;
  void* inputClass = fieldClass(fieldManagerInput);
  if (!findField(inputClass, "dir", fieldInputDir)) return false;
  void* dirClass = fieldClass(fieldInputDir);
  if (!findField(dirClass, "hor", fieldDirHor) ||
      !findField(dirClass, "ver", fieldDirVer))
    return false;
  for (const KeyField& key : freeCamKeys) {
    if (!findField(inputClass, key.name, *key.field)) return false;
  }
  if (!findField(inputClass, "action", fieldKeyAction)) return false;
  void* keyClass = fieldClass(fieldKeyUp);
  if (!findField(keyClass, "prev", fieldKeyPrev) ||
      !findField(keyClass, "start", fieldKeyStart) ||
      !findField(keyClass, "keep", fieldKeyKeep))
    return false;
  return true;
}

// The zoom step decides which of the two build objects, the walk control, and
// the bottom bar are on screen. These fields are optional: when a name stops
// matching, free cam keeps working and the build and walk UI stay on the game's
// own rules.
bool findFreeCamUiFields() {
  if (!findField(classOf("Camera__Manager"), "zoom", fieldCameraZoom) ||
      !findField(fieldClass(fieldCameraZoom), "step", fieldZoomStep) ||
      !findField(fieldClass(fieldCameraZoom), "_step", fieldZoomStepData) ||
      !findField(fieldClass(fieldZoomStepData), "max", fieldZoomStepMax))
    return false;
  void* gameplayClass = fieldClass(fieldUiGameplay);
  if (!findField(gameplayClass, "control__Pivot", fieldUiControlPivot) ||
      !findField(gameplayClass, "bottom_Anchor_Left",
                 fieldUiBottomAnchorLeft) ||
      !findField(gameplayClass, "bottom_Anchor_Right",
                 fieldUiBottomAnchorRight) ||
      !findField(gameplayClass, "bottom_Pivots", fieldUiBottomPivots) ||
      !findField(gameplayClass, "_shovel", fieldUiShovel) ||
      !findField(gameplayClass, "button_Shovel_Root", fieldUiShovelRoot) ||
      !findField(fieldClass(fieldUiShovel), "is_Active", fieldShovelActive))
    return false;
  if (!findField(gameplayClass, "cursor", fieldUiCursor) ||
      !findField(fieldClass(fieldUiCursor), "_build", fieldUiCursorBuild) ||
      !findField(fieldClass(fieldUiCursorBuild), "active", fieldBuildActive))
    return false;
  Field toolbar = {};
  Field toolbarObject = {};
  return findField(gameplayClass, "toolbar", toolbar) &&
         findField(fieldClass(toolbar), "c", toolbarObject) &&
         findField(fieldClass(toolbarObject), "root", fieldUiToolbarRoot);
}

// The view mask hook is optional. Without the target the free camera still
// works, but the view keeps the game mask.
void installViewMaskHook() {
  if (!fieldViewMaskRoot.field) {
    LOGE("View mask field not found; free cam keeps the light mask");
    return;
  }
  if (!target(T_VIEW_MASK_UPDATE).addr) {
    LOGE("View mask target not found; free cam keeps the light mask");
    return;
  }
  if (installHook(target(T_VIEW_MASK_UPDATE),
                  reinterpret_cast<void*>(hookViewMask)))
    LOGI("View mask hook ready");
}

// The arrow hook is optional. Free cam keeps working when the guest class or
// the Refresh method is missing, but the arrows then keep following the body.
void installGuestArrowHook() {
  if (!target(T_GUEST_REFRESH).addr ||
      !findField(findClass("Guest__Manager"), "a", fieldGuestActor)) {
    LOGE(
        "Guest arrow target or field not found; free cam arrows follow the "
        "body");
    return;
  }
  if (installHook(target(T_GUEST_REFRESH),
                  reinterpret_cast<void*>(hookGuestRefresh)))
    LOGI("Guest arrow hook ready");
}

}  // namespace

namespace body {

FreeCamera freeCamera = {};
FollowCamera followCamera = {};
bool freeCamReady = false;

// The body must stay where free cam found it. The game can still push the body
// with physics or move it onto the view. Every body update compares the
// position with the anchor and writes the body back when it drifts. A descent
// moves the body on purpose, so the anchor follows it.
void anchorFreeCamBody(const Vector2& world, const Vector2& tile) {
  freeCamera.holdValid = true;
  freeCamera.holdWorld = world;
  freeCamera.holdTile = tile;
}

int32_t currentZone(void* managerActor) {
  void* zone = readPtr(managerActor, fieldManagerZone);
  return zone ? readInt(zone, fieldZoneCurrent) : -1;
}

// The camera is free, but the body is not touched. It keeps its own physics and
// any other feature keeps working on it. The live body position is stored every
// frame, because the camera target hook needs the distance to the body.
void syncFreeCamera(void* manager, const Vector2& world, const Vector2& tile,
                    bool hasTile, int32_t height, int32_t zone) {
  bool wanted = features().freeCam.load() || followCamera.active;
  if (!freeCamReady || !wanted) {
    bool wasActive = freeCamera.active;
    freeCamera.waitLogged = false;
    stopFreeCamera("switch off");
    if (wasActive)
      restoreFreeCoord(manager, hasTile ? tile : freeCamera.playerTile, height);
    return;
  }
  if (!hasTile) {
    bool wasActive = freeCamera.active;
    stopFreeCamera("tile position unreadable");
    if (wasActive)
      restoreFreeCoord(manager, freeCamera.playerTile, freeCamera.height);
    return;
  }
  if (!calibration.ready) {
    if (!freeCamera.waitLogged) {
      freeCamera.waitLogged = true;
      LOGI("Free cam waiting for tile scale");
    }
    return;
  }
  if (!freeCamera.active) {
    freeCamera.active = true;
    freeCamera.waitLogged = false;
    freeCamera.uiRestore = false;
    freeCamera.coordValid = false;
    freeCamera.holdLogged = false;
    freeCamera.zone = zone;
    freeCamera.world = world;
    freeCamera.tile = tile;
    if (followCamera.active && followCamera.hasTile) {
      freeCamera.world =
          toWorld(followCamera.tile.x, followCamera.tile.y, world, tile, true);
      freeCamera.tile = followCamera.tile;
    }
    anchorFreeCamBody(world, tile);
    freeCamTap = {};
    LOGI("Free cam on: tile=(%.2f, %.2f) world=(%.1f, %.1f)", freeCamera.tile.x,
         freeCamera.tile.y, freeCamera.world.x, freeCamera.world.y);
  }
  if (zone != freeCamera.zone) {
    stopFreeCamera("zone changed");
    restoreFreeCoord(manager, tile, height);
    return;
  }
  // The body position feeds the hold anchor and the arrow distance.
  freeCamera.playerWorld = world;
  freeCamera.playerTile = tile;
  freeCamera.height = height;
  // The guest tile arrives from the room hook on the game thread. Ease the
  // free camera toward it every frame, so a guest that moves one tile at a
  // time does not make the view jump.
  if (followCamera.active && followCamera.hasTile) {
    Vector2 previous = freeCamera.tile;
    float deltaX = followCamera.tile.x - previous.x;
    float deltaY = followCamera.tile.y - previous.y;
    double now = nowSeconds();
    double gap = now - followCamera.lastTime;
    followCamera.lastTime = now;
    float distance = sqrtf(deltaX * deltaX + deltaY * deltaY);
    bool snap = distance > kFollowSnap || gap <= 0.0 || gap > kFollowMaxGap;
    float alpha =
        snap ? 1.0f : 1.0f - expf(-kFollowSmooth * static_cast<float>(gap));
    freeCamera.tile.x = previous.x + deltaX * alpha;
    freeCamera.tile.y = previous.y + deltaY * alpha;
    freeCamera.world = toWorld(freeCamera.tile.x, freeCamera.tile.y,
                               freeCamera.world, previous, true);
  }
}

bool holdFreeCamBody(void* physics, void* position, Vector2& world,
                     Vector2& tile, bool hasTile) {
  if (!freeCamEngaged() || !hasTile || !calibration.ready) {
    freeCamera.holdValid = false;
    return false;
  }
  if (dropActive) {
    anchorFreeCamBody(world, tile);
    return false;
  }
  if (!freeCamera.holdValid) {
    anchorFreeCamBody(world, tile);
    return false;
  }

  float deltaX = world.x - freeCamera.holdWorld.x;
  float deltaY = world.y - freeCamera.holdWorld.y;
  if (sqrtf(deltaX * deltaX + deltaY * deltaY) <=
      kFreeCamHoldSlack * calibration.scale)
    return false;

  if (!writePositionPhysics(position, freeCamera.holdTile.x,
                            freeCamera.holdTile.y, freeCamera.holdWorld))
    return false;
  clearSpeed(physics);
  refreshTile(physics);
  world = freeCamera.holdWorld;
  tile = freeCamera.holdTile;
  if (!freeCamera.holdLogged) {
    freeCamera.holdLogged = true;
    LOGI("Free cam body hold: restored body at tile=(%.2f, %.2f)", tile.x,
         tile.y);
  }
  return true;
}

// A same-zone visit with the free camera on moves only the view. The camera
// target hook adds the distance to the live body position, so the body stays
// where it is.
void moveFreeCameraTo(float tileX, float tileY, const char* label) {
  if (!validTeleportTile(tileX, tileY, label)) return;
  Vector2 world =
      toWorld(tileX, tileY, freeCamera.world, freeCamera.tile, true);
  if (!std::isfinite(world.x) || !std::isfinite(world.y)) {
    LOGE("%s rejected: converted result is not a number", label);
    return;
  }
  LOGI(
      "%s: camera tile=(%.2f, %.2f) world=(%.1f, %.1f), body at tile=(%.2f, "
      "%.2f)",
      label, tileX, tileY, world.x, world.y, freeCamera.playerTile.x,
      freeCamera.playerTile.y);
  freeCamera.tile = {tileX, tileY};
  freeCamera.world = world;
}

// The camera target holds the view on the free position. The camera step keeps
// it from lagging behind, and the coordinate refresh keeps the UI numbers in
// step. The player update hook clears the walk input for the whole body step.
// Missing any target disables free cam.
void installFreeCamHooks() {
  if (!target(T_CAMERA_TARGET).addr || !target(T_CAMERA_POS).addr ||
      !target(T_COORD_REFRESH).addr || !target(T_PLAYER_UPDATE).addr) {
    LOGE("Free cam targets not found; free cam disabled");
    return;
  }
  if (!findFreeCameraFields()) {
    LOGE("Free camera field incomplete; free cam disabled");
    return;
  }
  LOGI("Free camera field ready");
  freeCamUiReady = findFreeCamUiFields();
  if (freeCamUiReady) {
    LOGI("Free camera UI field ready");
    if (target(T_UI_UPDATE).addr && target(T_UI_SHOVEL).addr &&
        target(T_BUILD_START).addr) {
      installHook(target(T_UI_UPDATE), reinterpret_cast<void*>(hookUiUpdate));
      installHook(target(T_UI_SHOVEL), reinterpret_cast<void*>(hookShovel));
    } else {
      LOGE("Free camera build targets not found; build UI stays vanilla");
    }
  } else {
    LOGE("Free camera UI field incomplete; build and move UI stay vanilla");
  }
  freeCamReady = installHook(target(T_CAMERA_TARGET),
                             reinterpret_cast<void*>(hookCameraTarget)) &&
                 installHook(target(T_CAMERA_POS),
                             reinterpret_cast<void*>(hookCameraPos)) &&
                 installHook(target(T_COORD_REFRESH),
                             reinterpret_cast<void*>(hookCoordRefresh));
  if (freeCamReady) installViewMaskHook();
  installGuestArrowHook();
}

}  // namespace body

using namespace body;

bool freeCamEngaged() {
  return freeCamReady && freeCamera.active &&
         (features().freeCam.load() || followCamera.active);
}

bool freeCamAvailable() { return freeCamReady; }

bool startFollowPlayer() {
  if (!freeCamReady) return false;
  followCamera.active = true;
  followCamera.hasTile = false;
  followCamera.lastTime = nowSeconds();
  freeCamTap = {};
  return true;
}

void stopFollowPlayer(const char* reason) {
  if (!followCamera.active) return;
  followCamera.active = false;
  followCamera.hasTile = false;
  freeCamTap = {};
  LOGI("Follow cam off: %s", reason);
}

void updateFollowPlayer(float tileX, float tileY) {
  if (!followCamera.active) return;
  followCamera.tile = {tileX, tileY};
  followCamera.hasTile = true;
}

// Player__Input._Update reads Input__Manager.dir and the walk keys and hands
// them to the body. The state machine later in the same update reads them
// again. Free cam clears both for the whole player update, so the body does not
// walk while the camera moves. Everything is written back afterwards so the
// camera hook and the other body actions see the real input.
void holdFreeInput(void* manager) {
  heldKeyCount = 0;
  if (!freeCamEngaged() || !manager || !localPlayer(manager)) return;
  void* global = readPtr(manager, fieldActorPlayer);
  void* input = global ? readPtr(global, fieldManagerInput) : nullptr;
  if (!input) return;

  void* dir = readPtr(input, fieldInputDir);
  int32_t hor = dir ? readInt(dir, fieldDirHor) : 0;
  int32_t ver = dir ? readInt(dir, fieldDirVer) : 0;
  if (dir && (hor != 0 || ver != 0)) {
    writeInt(dir, fieldDirHor, 0);
    writeInt(dir, fieldDirVer, 0);
    heldDirHor = hor;
    heldDirVer = ver;
    heldDirection = dir;
  }

  for (const KeyField& key : freeCamKeys) {
    void* object = readPtr(input, *key.field);
    if (!object) continue;
    HeldKey& held = heldKeys[heldKeyCount];
    held.object = object;
    held.prev = readBool(object, fieldKeyPrev);
    held.start = readBool(object, fieldKeyStart);
    held.keep = readBool(object, fieldKeyKeep);
    if (!held.prev && !held.start && !held.keep) continue;
    writeBool(object, fieldKeyPrev, false);
    writeBool(object, fieldKeyStart, false);
    writeBool(object, fieldKeyKeep, false);
    heldKeyCount++;
  }
}

void releaseFreeInput() {
  if (heldDirection) {
    writeInt(heldDirection, fieldDirHor, heldDirHor);
    writeInt(heldDirection, fieldDirVer, heldDirVer);
    heldDirection = nullptr;
  }
  // The held keys go back last, so a walk key that free cam cleared gets its
  // real value back after the state transition.
  for (int i = 0; i < heldKeyCount; i++) {
    const HeldKey& held = heldKeys[i];
    writeBool(held.object, fieldKeyPrev, held.prev);
    writeBool(held.object, fieldKeyStart, held.start);
    writeBool(held.object, fieldKeyKeep, held.keep);
  }
  heldKeyCount = 0;
}
