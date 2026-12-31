#include <dlfcn.h>
#include <elf.h>
#include <jni.h>
#include <link.h>
#include <pthread.h>
#include <time.h>
#include <unistd.h>

#include <android/log.h>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstring>

#include <shadowhook.h>
#include <xdl.h>

#if !defined(__aarch64__)
#error "Only arm64-v8a is supported"
#endif

#define LOG_TAG "SWL"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

// IL2CPP API resolved from the guest's libil2cpp.so at runtime so the mod does
// not link it at build time. The library is loaded in the guest class loader's
// linker namespace, so neither dlsym() nor dl_iterate_phdr() in this library's
// namespace can see it; the image is located through /proc/self/maps instead.
struct Api {
  void* (*domain)();
  void** (*assemblies)(void*, size_t*);
  void* (*image)(void*);
  size_t (*classCount)(void*);
  void* (*classAt)(void*, size_t);
  void* (*methods)(void*, void**);
  const char* (*name)(void*);
  int (*argc)(void*);
  const char* (*className)(void*);
  const char* (*classNamespace)(void*);
  void* (*attach)(void*);
  void* (*ptr)(void*);
  // Optional field metadata accessors; hold-to-buy/control-all stay vanilla
  // without them.
  void* (*classGetFieldFromName)(void*, const char*);
  size_t (*fieldGetOffset)(void*);
  void (*fieldStaticGetValue)(void*, void*);
};

// One target method in the game. fn == nullptr means lookup only.
struct Hook {
  const char* ns;
  const char* cls;
  const char* name;
  int argc;
  void* fn;
  void* addr = nullptr;
  void* orig = nullptr;
  void* methodInfo = nullptr;
  bool installed = false;
};

enum HookIndex {
  kDebugEditorPurchase,
  kInitiatePurchase,
  kInfinityHas,
  kInfinityActual,
  kInfinityRevoke,
  kAdsHas,
  kAdsActual,
  kAdsMayShow,
  kAdsRevoke,
  kSkinIsPurchasedOne,
  kSkinIsPurchasedTwo,
  kAchievementsLoad,
  kAchievementsUnlock,
  kAchievementsIsUnlocked,
  kAchievementsSync,
  kSocialAuthenticated,
  kItemShopUpdate,
  kItemShopOnDisable,
  kSelectablePointerDown,
  kSelectablePointerUp,
  kButtonPointerClick,
  kItemShopBuyItem,
  kSetUnitSelected,
  kSelectUnitAt,
  kIsPlayerSelectable,
  kUnitSelectedControlUpdates,
  kTeamSetUnitSelected,
  kUnitIsDead,
  kAiUpdate,
  kArcherAiUpdate,
  kGiantAiUpdate,
  kMagikillAiUpdate,
  kMinerAiUpdate,
  kSpeartonAiUpdate,
  kSwordwrathAiUpdate,
  kZombieAiUpdate,
  kHudAttack,
  kHudDefend,
  kHudGarrison,
  kTeamAiStanceUpdate,
  kUnitUnGarrison,
};

// Defaults must match ModSettings on the launcher side.
struct Settings {
  std::atomic<bool> freeIap{true};
  std::atomic<bool> infinityPack{true};
  std::atomic<bool> noAds{true};
  std::atomic<bool> unlockSkins{false};
  std::atomic<bool> unlockAchievements{false};
  std::atomic<bool> holdSpellBuy{false};
  std::atomic<bool> controlAllUnits{false};
  std::atomic<int> controlAllMode{0};
};

Api api = {};
Settings gSettings;

// Resolved once from metadata after class/method scan.
void* gGameControllerClass = nullptr;
void* gUserInterfaceClass = nullptr;
void* gAiClass = nullptr;
void* gUnitClass = nullptr;
void* gTeamAiClass = nullptr;
void* gGameControllerInstanceField = nullptr;
size_t gFriendlyTeamOffset = 0;
size_t gEnemyTeamOffset = 0;
size_t gUiSelectedOffset = 0;
size_t gAiUnitOffset = 0;
size_t gUnitAiDisabledOffset = 0;
size_t gUnitTeamOffset = 0;
size_t gTeamAiTeamOffset = 0;

// Launcher-owned file, polled by a dedicated thread. Empty means defaults.
char gSettingsPath[512] = {};

std::atomic<bool> gStarted{false};

#define FN(f) reinterpret_cast<void*>(f)

bool hookInitiate(void* productId, void* analytics, void* methodInfo);
bool hookInfinityHas(void* methodInfo);
bool hookInfinityActual(void* methodInfo);
void hookInfinityRevoke(void* alsoRevokeAds, void* methodInfo);
bool hookAdsHas(void* methodInfo);
bool hookAdsActual(void* methodInfo);
bool hookAdsMayShow(void* methodInfo);
void hookAdsRevoke(void* methodInfo);
bool hookSkinPurchasedOne(void* self, void* skin, void* methodInfo);
bool hookSkinPurchasedTwo(void* self, void* unit, void* skin, void* methodInfo);
void hookAchievementsLoad(void* methodInfo);
void hookAchievementsSync(void* methodInfo);
void hookItemShopUpdate(void* self, void* methodInfo);
void hookItemShopOnDisable(void* self, void* methodInfo);
void hookSelectablePointerDown(void* self, void* eventData, void* methodInfo);
void hookSelectablePointerUp(void* self, void* eventData, void* methodInfo);
void hookButtonPointerClick(void* self, void* eventData, void* methodInfo);

struct Vec3 {
  float x;
  float y;
  float z;
};

void hookSetUnitSelected(void* self, void* unit, void* methodInfo);
void hookSelectUnitAt(void* self, Vec3 point, void* methodInfo);
bool hookIsPlayerSelectable(void* unit, void* methodInfo);
void hookUnitSelectedControlUpdates(void* self, void* methodInfo);
template <int Index>
void hookAiUpdate(void* self, void* methodInfo);
template <int Index>
void hookHudStance(void* self, void* arg, void* methodInfo);
void hookTeamAiStanceUpdate(void* self, void* methodInfo);

Hook hooks[] = {
    {"StickWar.IAP", "InAppBilling", "DebugEditorPurchase", 1, nullptr},
    {"StickWar.IAP", "InAppBilling", "InitiatePurchase", 2,
     FN(hookInitiate)},
    {"StickWar.Store.Shop", "InfinityPackController", "get_HasInfinityPack",
     0, FN(hookInfinityHas)},
    {"StickWar.Store.Shop", "InfinityPackController",
     "get_ActualHasInfinityPack", 0, FN(hookInfinityActual)},
    {"StickWar.Store.Shop", "InfinityPackController", "Revoke", 1,
     FN(hookInfinityRevoke)},
    {"StickWar.Store.Shop", "DisabledAdsController", "get_HasDisabledAds", 0,
     FN(hookAdsHas)},
    {"StickWar.Store.Shop", "DisabledAdsController",
     "get_ActualHasDisabledAds", 0, FN(hookAdsActual)},
    {"StickWar.Store.Shop", "DisabledAdsController", "MayShowAnAd", 0,
     FN(hookAdsMayShow)},
    {"StickWar.Store.Shop", "DisabledAdsController", "Revoke", 0,
     FN(hookAdsRevoke)},
    {"StickWar.Store.Skins", "SkinShopController", "IsPurchased", 1,
     FN(hookSkinPurchasedOne)},
    {"StickWar.Store.Skins", "SkinShopController", "IsPurchased", 2,
     FN(hookSkinPurchasedTwo)},
    {"StickWar.Achievements", "AchievementsData", "Load", 0,
     FN(hookAchievementsLoad)},
    {"StickWar.Achievements", "AchievementsData", "Unlock", 1, nullptr},
    {"StickWar.Achievements", "AchievementsData", "IsUnlocked", 1, nullptr},
    {"StickWar.Achievements", "AchievementsData", "SyncWithSocialPlatform",
     0, FN(hookAchievementsSync)},
    {"StickWar", "StickWarSocial", "get_IsAuthenticated", 0, nullptr},
    {"StickWar.UserInterface", "ItemShop", "Update", 0,
     FN(hookItemShopUpdate)},
    {"StickWar.UserInterface", "ItemShop", "OnDisable", 0,
     FN(hookItemShopOnDisable)},
    {"UnityEngine.UI", "Selectable", "OnPointerDown", 1,
     FN(hookSelectablePointerDown)},
    {"UnityEngine.UI", "Selectable", "OnPointerUp", 1,
     FN(hookSelectablePointerUp)},
    {"UnityEngine.UI", "Button", "OnPointerClick", 1,
     FN(hookButtonPointerClick)},
    {"StickWar.UserInterface", "ItemShop", "BuyItem", 0, nullptr},
    {"StickWar.Game", "UserInterface", "set_UnitSelected", 1,
     FN(hookSetUnitSelected)},
    {"StickWar.Game", "UserInterface", "SelectUnitAt", 1,
     FN(hookSelectUnitAt)},
    {"StickWar.Game", "UserInterface", "IsPlayerSelectable", 1,
     FN(hookIsPlayerSelectable)},
    {"StickWar.Game", "UserInterface", "UnitSelectedControlUpdates", 0,
     FN(hookUnitSelectedControlUpdates)},
    {"StickWar.Game.Entities", "Team", "set_UnitSelected", 1, nullptr},
    {"StickWar.Game.Entities", "Unit", "IsDead", 0, nullptr},
    {"StickWar.Game.Entities.Ai", "Ai", "Update", 0,
     FN(hookAiUpdate<kAiUpdate>)},
    {"StickWar.Game.Entities.Ai", "ArcherAi", "Update", 0,
     FN(hookAiUpdate<kArcherAiUpdate>)},
    {"StickWar.Game.Entities.Ai", "GiantAi", "Update", 0,
     FN(hookAiUpdate<kGiantAiUpdate>)},
    {"StickWar.Game.Entities.Ai", "MagikillAi", "Update", 0,
     FN(hookAiUpdate<kMagikillAiUpdate>)},
    {"StickWar.Game.Entities.Ai", "MinerAi", "Update", 0,
     FN(hookAiUpdate<kMinerAiUpdate>)},
    {"StickWar.Game.Entities.Ai", "SpeartonAi", "Update", 0,
     FN(hookAiUpdate<kSpeartonAiUpdate>)},
    {"StickWar.Game.Entities.Ai", "SwordwrathAi", "Update", 0,
     FN(hookAiUpdate<kSwordwrathAiUpdate>)},
    {"StickWar.Game.Entities.Ai", "ZombieAi", "Update", 0,
     FN(hookAiUpdate<kZombieAiUpdate>)},
    {"StickWar.UserInterface", "Hud", "Attack", 1,
     FN(hookHudStance<kHudAttack>)},
    {"StickWar.UserInterface", "Hud", "Defend", 1,
     FN(hookHudStance<kHudDefend>)},
    {"StickWar.UserInterface", "Hud", "Garrison", 1,
     FN(hookHudStance<kHudGarrison>)},
    {"StickWar.Game.Entities.Ai", "TeamAi", "StanceUpdate", 0,
     FN(hookTeamAiStanceUpdate)},
    {"StickWar.Game.Entities", "Unit", "UnGarrison", 0, nullptr},
};

static_assert(sizeof(hooks) / sizeof(hooks[0]) == kUnitUnGarrison + 1,
              "Hook table and index enum must stay in sync");

void* pickMethodInfo(const Hook& hook, void* received);

// Hold-to-buy state. Unity dispatches Update and the pointer hooks on the main
// thread, so this state is main-thread only; the toggle itself is atomic and
// read again on every Update tick.
constexpr long kHoldDelayMs = 300;
constexpr long kRepeatDelayMs = 150;
constexpr long kHoldTickGapMs = 500;

std::atomic<void*> gTrackedShop{nullptr};
size_t gSelectedBuyButtonOffset = 0;
size_t gSelectableInteractableOffset = 0;
size_t gSelectableGroupsOffset = 0;
void* gPressedButton = nullptr;
void* gSuppressClickButton = nullptr;
long long gLastShopTickMs = 0;
long long gNextRepeatMs = 0;
long long gLastHoldLogMs = 0;
long long gLastHoldIssueLogMs = 0;
int gHoldRepeats = 0;
bool gPointerHeld = false;
bool gBuyInFlight = false;
thread_local bool tInHoldBuy = false;

long long monotonicMs() {
  struct timespec now;
  clock_gettime(CLOCK_MONOTONIC, &now);
  return static_cast<long long>(now.tv_sec) * 1000LL +
         static_cast<long long>(now.tv_nsec) / 1000000LL;
}

bool holdReady() {
  Hook& buy = hooks[kItemShopBuyItem];
  Hook& update = hooks[kItemShopUpdate];
  Hook& disable = hooks[kItemShopOnDisable];
  Hook& down = hooks[kSelectablePointerDown];
  Hook& up = hooks[kSelectablePointerUp];
  return gSelectedBuyButtonOffset > 0 && gSelectableInteractableOffset > 0 &&
         gSelectableGroupsOffset > 0 && buy.addr && buy.methodInfo &&
         update.addr && update.installed && disable.addr &&
         disable.installed && down.addr && down.installed && up.addr &&
         up.installed;
}

void stopHold(const char* reason) {
  if (!gPointerHeld) return;
  LOGI("hold buy: stop (%s) after %d repeat(s)", reason, gHoldRepeats);
  gPointerHeld = false;
  gPressedButton = nullptr;
  gHoldRepeats = 0;
}

void logHoldIssue(long long now, const char* reason) {
  if (gLastHoldIssueLogMs != 0 && now - gLastHoldIssueLogMs < 1000) return;
  gLastHoldIssueLogMs = now;
  LOGI("hold buy: %s", reason);
}

bool buttonInteractable(void* button) {
  if (!button || gSelectableInteractableOffset == 0 ||
      gSelectableGroupsOffset == 0) {
    return false;
  }
  const auto* base = reinterpret_cast<const unsigned char*>(button);
  return base[gSelectableInteractableOffset] != 0 &&
         base[gSelectableGroupsOffset] != 0;
}

void* buyButtonFor(void* shop) {
  if (!shop || gSelectedBuyButtonOffset == 0) return nullptr;
  return *reinterpret_cast<void**>(reinterpret_cast<char*>(shop) +
                                   gSelectedBuyButtonOffset);
}

void hookSelectablePointerDown(void* self, void* eventData, void* methodInfo) {
  Hook& hook = hooks[kSelectablePointerDown];
  using Fn = void (*)(void*, void*, void*);
  Fn orig = reinterpret_cast<Fn>(hook.orig);
  if (orig) orig(self, eventData, pickMethodInfo(hook, methodInfo));
  gSuppressClickButton = nullptr;
  if (!gSettings.holdSpellBuy.load(std::memory_order_relaxed) || !holdReady()) {
    return;
  }
  void* shop = gTrackedShop.load(std::memory_order_relaxed);
  if (!shop || self != buyButtonFor(shop)) {
    return;
  }
  if (!buttonInteractable(self)) {
    long long now = monotonicMs();
    logHoldIssue(now, "ignored press on non-interactable button");
    return;
  }
  long long now = monotonicMs();
  gPressedButton = self;
  gPointerHeld = true;
  gNextRepeatMs = now + kHoldDelayMs;
  gHoldRepeats = 0;
  gLastHoldLogMs = now;
  gLastHoldIssueLogMs = 0;
  LOGI("hold buy: press on buy button, first repeat in %ld ms",
       kHoldDelayMs);
}

void hookSelectablePointerUp(void* self, void* eventData, void* methodInfo) {
  Hook& hook = hooks[kSelectablePointerUp];
  using Fn = void (*)(void*, void*, void*);
  Fn orig = reinterpret_cast<Fn>(hook.orig);
  if (orig) orig(self, eventData, pickMethodInfo(hook, methodInfo));
  if (gPointerHeld && self == gPressedButton) {
    stopHold("pointer up");
  }
}

void hookButtonPointerClick(void* self, void* eventData, void* methodInfo) {
  if (gSuppressClickButton && self == gSuppressClickButton) {
    gSuppressClickButton = nullptr;
    LOGI("hold buy: suppressed release click after repeat");
    return;
  }
  Hook& hook = hooks[kButtonPointerClick];
  using Fn = void (*)(void*, void*, void*);
  Fn orig = reinterpret_cast<Fn>(hook.orig);
  if (orig) orig(self, eventData, pickMethodInfo(hook, methodInfo));
}

void hookItemShopUpdate(void* self, void* methodInfo) {
  Hook& hook = hooks[kItemShopUpdate];
  using Fn = void (*)(void*, void*);
  Fn orig = reinterpret_cast<Fn>(hook.orig);
  if (orig) orig(self, pickMethodInfo(hook, methodInfo));
  if (!self) return;

  void* previous = gTrackedShop.exchange(self, std::memory_order_relaxed);
  if (previous != self) {
    stopHold("shop changed");
    void* currentButton = buyButtonFor(self);
    LOGI("hold buy: shop tracked, button=%p interactable=%d", currentButton,
         currentButton && buttonInteractable(currentButton) ? 1 : 0);
  }
  long long now = monotonicMs();
  bool tickGap = gLastShopTickMs != 0 && now - gLastShopTickMs > kHoldTickGapMs;
  gLastShopTickMs = now;
  bool enabled = gSettings.holdSpellBuy.load(std::memory_order_relaxed);
  if (!enabled || !holdReady() || tickGap) {
    stopHold(!enabled ? "toggle off" : tickGap ? "tick gap" : "not ready");
    return;
  }
  if (!gPointerHeld) return;

  void* button = buyButtonFor(self);
  if (!button || button != gPressedButton || !buttonInteractable(button)) {
    logHoldIssue(now, "stopping: buy button missing, changed, or inactive");
    stopHold("target unavailable");
    return;
  }
  if (now < gNextRepeatMs || gBuyInFlight || tInHoldBuy) return;

  Hook& buy = hooks[kItemShopBuyItem];
  using BuyFn = void (*)(void*, void*);
  BuyFn buyFn = reinterpret_cast<BuyFn>(buy.addr);
  if (!buyFn || !buy.methodInfo) {
    stopHold("buy method missing");
    return;
  }
  tInHoldBuy = true;
  gBuyInFlight = true;
  buyFn(self, buy.methodInfo);
  gBuyInFlight = false;
  tInHoldBuy = false;

  long long after = monotonicMs();
  gNextRepeatMs = after + kRepeatDelayMs;
  gHoldRepeats++;
  if (hooks[kButtonPointerClick].installed) {
    gSuppressClickButton = gPressedButton;
  }
  if (gHoldRepeats == 1 || after - gLastHoldLogMs >= 1000) {
    gLastHoldLogMs = after;
    LOGI("hold buy: %d repeat(s) on main thread", gHoldRepeats);
  }
  if (!gSettings.holdSpellBuy.load(std::memory_order_relaxed) ||
      gTrackedShop.load(std::memory_order_relaxed) != self) {
    stopHold("toggle off or shop changed");
  }
}

void hookItemShopOnDisable(void* self, void* methodInfo) {
  Hook& hook = hooks[kItemShopOnDisable];
  using Fn = void (*)(void*, void*);
  Fn orig = reinterpret_cast<Fn>(hook.orig);
  if (orig) orig(self, pickMethodInfo(hook, methodInfo));
  stopHold("shop disabled");
  gSuppressClickButton = nullptr;
  if (gTrackedShop.load(std::memory_order_relaxed) == self) {
    gTrackedShop.store(nullptr, std::memory_order_relaxed);
  }
}

// Control-all: Mode B lets the player select and command enemy units by
// temporarily swapping GameController.FriendlyTeam and EnemyTeam around the
// original game methods. Non-selectable enemy units are made selectable, and
// the enemy team's StanceUpdate is skipped while one of its units is selected
// so player-issued stance commands stick until release.

constexpr int kControlModePlayerOnly = 0;
constexpr int kControlModeAllUnits = 1;

// Main-thread tracking of the selected enemy. ui+40 (unitSelected) roots the
// unit while it is tracked, so the pointer stays valid until release.
void* gTrackedEnemy = nullptr;

thread_local int tSwapDepth = 0;
thread_local void* tSwapOriginalFriendly = nullptr;
thread_local void* tSwapOriginalEnemy = nullptr;
thread_local bool tSelectAtSelected = false;
thread_local int tSelectAtDepth = 0;

bool controlAllEnabled() {
  return gSettings.controlAllUnits.load(std::memory_order_relaxed);
}

bool controlAllModeB() {
  return gSettings.controlAllMode.load(std::memory_order_relaxed) ==
         kControlModeAllUnits;
}

bool controlAllReady() {
  if (!api.classGetFieldFromName || !api.fieldGetOffset ||
      !api.fieldStaticGetValue || !gGameControllerInstanceField) {
    return false;
  }
  if (!gFriendlyTeamOffset || !gEnemyTeamOffset || !gUiSelectedOffset ||
      !gAiUnitOffset || !gUnitAiDisabledOffset || !gUnitTeamOffset ||
      !gTeamAiTeamOffset) {
    return false;
  }
  Hook* required[] = {
      &hooks[kSetUnitSelected],          &hooks[kSelectUnitAt],
      &hooks[kIsPlayerSelectable],       &hooks[kUnitSelectedControlUpdates],
      &hooks[kAiUpdate],                 &hooks[kArcherAiUpdate],
      &hooks[kGiantAiUpdate],            &hooks[kMagikillAiUpdate],
      &hooks[kMinerAiUpdate],            &hooks[kSpeartonAiUpdate],
      &hooks[kSwordwrathAiUpdate],       &hooks[kZombieAiUpdate],
      &hooks[kHudAttack],                &hooks[kHudDefend],
      &hooks[kHudGarrison],              &hooks[kTeamAiStanceUpdate],
  };
  for (Hook* hook : required) {
    if (!hook->addr || !hook->installed) return false;
  }
  Hook& team = hooks[kTeamSetUnitSelected];
  Hook& dead = hooks[kUnitIsDead];
  Hook& ungarrison = hooks[kUnitUnGarrison];
  return team.addr && team.methodInfo && dead.addr && dead.methodInfo &&
         ungarrison.addr && ungarrison.methodInfo;
}

template <typename T>
T& readAt(void* object, size_t offset) {
  return *reinterpret_cast<T*>(reinterpret_cast<char*>(object) + offset);
}

void* gameControllerInstance() {
  if (!api.fieldStaticGetValue || !gGameControllerInstanceField) return nullptr;
  void* instance = nullptr;
  api.fieldStaticGetValue(gGameControllerInstanceField, &instance);
  return instance;
}

void* selectedUnitOf(void* ui) {
  if (!ui || !gUiSelectedOffset) return nullptr;
  return readAt<void*>(ui, gUiSelectedOffset);
}

void* teamOfUnit(void* unit) {
  if (!unit || !gUnitTeamOffset) return nullptr;
  return readAt<void*>(unit, gUnitTeamOffset);
}

// Returns the actual enemy team, respecting an active TeamSwap. Null unless
// both teams exist and differ.
void* actualEnemyTeam() {
  void* friendly = nullptr;
  void* enemy = nullptr;
  if (tSwapDepth > 0) {
    friendly = tSwapOriginalFriendly;
    enemy = tSwapOriginalEnemy;
  } else {
    void* gc = gameControllerInstance();
    if (gc && gFriendlyTeamOffset && gEnemyTeamOffset) {
      friendly = readAt<void*>(gc, gFriendlyTeamOffset);
      enemy = readAt<void*>(gc, gEnemyTeamOffset);
    }
  }
  if (!friendly || !enemy || friendly == enemy) return nullptr;
  return enemy;
}

bool unitIsDead(void* unit) {
  Hook& hook = hooks[kUnitIsDead];
  using Fn = bool (*)(void*, void*);
  Fn fn = reinterpret_cast<Fn>(hook.addr);
  if (!fn || !unit || !hook.methodInfo) return false;
  return fn(unit, hook.methodInfo);
}

void clearTeamSelection(void* team) {
  if (!team) return;
  Hook& hook = hooks[kTeamSetUnitSelected];
  using Fn = void (*)(void*, void*, void*);
  Fn fn = reinterpret_cast<Fn>(hook.addr);
  if (fn && hook.methodInfo) {
    fn(team, nullptr, hook.methodInfo);
  }
}

void restoreTrackedEnemy() {
  void* unit = gTrackedEnemy;
  gTrackedEnemy = nullptr;
  if (!unit) return;
  clearTeamSelection(teamOfUnit(unit));
  LOGI("control all: enemy released");
}

void releaseTrackedEnemy(void* ui) {
  if (!gTrackedEnemy) return;
  if (selectedUnitOf(ui) == gTrackedEnemy) {
    restoreTrackedEnemy();
  } else {
    // The old unit is no longer rooted by the UI selection; forget it
    // without dereferencing a possibly collected object.
    gTrackedEnemy = nullptr;
  }
}

void clearGarrisoned(void* unit) {
  Hook& hook = hooks[kUnitUnGarrison];
  using Fn = void (*)(void*, void*);
  Fn fn = reinterpret_cast<Fn>(hook.addr);
  if (fn && hook.methodInfo) fn(unit, hook.methodInfo);
}

void trackEnemyUnit(void* unit) {
  if (!unit) return;
  gTrackedEnemy = unit;
  clearGarrisoned(unit);
  LOGI("control all: enemy selected");
}

struct TeamSwap {
  void* gc = nullptr;
  void* friendly = nullptr;
  void* enemy = nullptr;
  bool active = false;

  bool ok() const { return active; }

  bool swap() {
    if (tSwapDepth > 0 || !gFriendlyTeamOffset || !gEnemyTeamOffset) {
      return false;
    }
    gc = gameControllerInstance();
    if (!gc) return false;
    friendly = readAt<void*>(gc, gFriendlyTeamOffset);
    enemy = readAt<void*>(gc, gEnemyTeamOffset);
    if (!friendly || !enemy || friendly == enemy) return false;
    readAt<void*>(gc, gFriendlyTeamOffset) = enemy;
    readAt<void*>(gc, gEnemyTeamOffset) = friendly;
    tSwapOriginalFriendly = friendly;
    tSwapOriginalEnemy = enemy;
    tSwapDepth = 1;
    active = true;
    return true;
  }

  void restore() {
    if (!active) return;
    readAt<void*>(gc, gFriendlyTeamOffset) = friendly;
    readAt<void*>(gc, gEnemyTeamOffset) = enemy;
    tSwapDepth = 0;
    tSwapOriginalFriendly = nullptr;
    tSwapOriginalEnemy = nullptr;
    active = false;
  }

  ~TeamSwap() { restore(); }
};

void hookSetUnitSelected(void* self, void* unit, void* methodInfo) {
  Hook& hook = hooks[kSetUnitSelected];
  using Fn = void (*)(void*, void*, void*);
  Fn orig = reinterpret_cast<Fn>(hook.orig);
  if (!orig) return;
  void* mi = pickMethodInfo(hook, methodInfo);
  if (unit) tSelectAtSelected = true;

  if (unit == nullptr) {
    releaseTrackedEnemy(self);
    orig(self, unit, mi);
    return;
  }

  releaseTrackedEnemy(self);

  if (!self || !controlAllReady() || !controlAllEnabled() ||
      !controlAllModeB()) {
    orig(self, unit, mi);
    return;
  }

  if (tSwapDepth > 0) {
    void* actualFriendly = tSwapOriginalFriendly;
    void* actualEnemy = tSwapOriginalEnemy;
    void* team = teamOfUnit(unit);
    if (team && team == actualEnemy && actualEnemy != actualFriendly) {
      clearTeamSelection(actualFriendly);
      orig(self, unit, mi);
      trackEnemyUnit(unit);
      return;
    }
    orig(self, unit, mi);
    return;
  }

  void* gc = gameControllerInstance();
  if (!gc) {
    orig(self, unit, mi);
    return;
  }
  void* friendly = readAt<void*>(gc, gFriendlyTeamOffset);
  void* enemy = readAt<void*>(gc, gEnemyTeamOffset);
  void* team = teamOfUnit(unit);
  bool enemyUnit =
      team && friendly && enemy && friendly != enemy && team == enemy;
  if (!enemyUnit) {
    orig(self, unit, mi);
    return;
  }

  clearTeamSelection(friendly);
  TeamSwap swap;
  if (!swap.swap()) {
    orig(self, unit, mi);
    return;
  }
  orig(self, unit, mi);
  trackEnemyUnit(unit);
}

void hookSelectUnitAt(void* self, Vec3 point, void* methodInfo) {
  Hook& hook = hooks[kSelectUnitAt];
  using Fn = void (*)(void*, Vec3, void*);
  Fn orig = reinterpret_cast<Fn>(hook.orig);
  if (!orig) return;
  void* mi = pickMethodInfo(hook, methodInfo);

  bool previousSelected = tSelectAtSelected;
  tSelectAtSelected = false;
  tSelectAtDepth++;
  orig(self, point, mi);
  bool selected = tSelectAtSelected;
  if (!selected && tSelectAtDepth == 1 && controlAllReady() &&
      controlAllEnabled() && controlAllModeB()) {
    TeamSwap swap;
    if (swap.swap()) {
      tSelectAtSelected = false;
      orig(self, point, mi);
    }
  }
  tSelectAtDepth--;
  tSelectAtSelected = previousSelected;
}

void hookUnitSelectedControlUpdates(void* self, void* methodInfo) {
  Hook& hook = hooks[kUnitSelectedControlUpdates];
  using Fn = void (*)(void*, void*);
  Fn orig = reinterpret_cast<Fn>(hook.orig);
  if (!orig) return;
  void* mi = pickMethodInfo(hook, methodInfo);
  if (!self) {
    orig(self, mi);
    return;
  }

  void* selected = selectedUnitOf(self);
  if (gTrackedEnemy && selected != gTrackedEnemy) {
    gTrackedEnemy = nullptr;
  }

  if (selected && gTrackedEnemy == selected && controlAllReady() &&
      controlAllEnabled() && controlAllModeB()) {
    void* gc = gameControllerInstance();
    if (gc) {
      void* friendly = readAt<void*>(gc, gFriendlyTeamOffset);
      void* enemy = readAt<void*>(gc, gEnemyTeamOffset);
      void* team = teamOfUnit(selected);
      bool enemyUnit =
          team && friendly && enemy && friendly != enemy && team == enemy;
      if (enemyUnit && !unitIsDead(selected)) {
        TeamSwap swap;
        if (swap.swap()) {
          orig(self, mi);
          return;
        }
      }
    }
  }
  orig(self, mi);
}

template <int Index>
void hookAiUpdate(void* self, void* methodInfo) {
  Hook& hook = hooks[Index];
  using Fn = void (*)(void*, void*);
  Fn orig = reinterpret_cast<Fn>(hook.orig);
  if (self && gAiUnitOffset && gUnitAiDisabledOffset) {
    void* unit = readAt<void*>(self, gAiUnitOffset);
    if (unit && readAt<unsigned char>(unit, gUnitAiDisabledOffset) != 0) {
      return;
    }
  }
  if (orig) orig(self, pickMethodInfo(hook, methodInfo));
}

bool trackedEnemyActive() {
  return gTrackedEnemy && controlAllReady() && controlAllEnabled() &&
         controlAllModeB() && !unitIsDead(gTrackedEnemy);
}

// Enemy units that are normally not selectable (for example zombies) are
// accepted while Mode B is active, as long as they are alive and belong to the
// actual enemy team.
bool hookIsPlayerSelectable(void* unit, void* methodInfo) {
  Hook& hook = hooks[kIsPlayerSelectable];
  if (unit && controlAllReady() && controlAllEnabled() &&
      controlAllModeB() && !unitIsDead(unit)) {
    void* enemyTeam = actualEnemyTeam();
    if (enemyTeam && teamOfUnit(unit) == enemyTeam) {
      return true;
    }
  }
  using Fn = bool (*)(void*, void*);
  Fn orig = reinterpret_cast<Fn>(hook.orig);
  return orig ? orig(unit, hook.methodInfo) : false;
}

// The enemy TeamAi keeps re-evaluating its stance and would overwrite the
// Attack/Defend/Garrison command issued through the HUD for the controlled
// enemy team. Skip the stance update while one of its units is selected; unit
// building and normal formation updates keep running.
void hookTeamAiStanceUpdate(void* self, void* methodInfo) {
  Hook& hook = hooks[kTeamAiStanceUpdate];
  if (self && gTeamAiTeamOffset && trackedEnemyActive()) {
    void* team = readAt<void*>(self, gTeamAiTeamOffset);
    void* enemyTeam = teamOfUnit(gTrackedEnemy);
    if (team && enemyTeam && team == enemyTeam) {
      return;
    }
  }
  using Fn = void (*)(void*, void*);
  Fn orig = reinterpret_cast<Fn>(hook.orig);
  if (orig) orig(self, pickMethodInfo(hook, methodInfo));
}

// Stance buttons read GameController.FriendlyTeam, so swap around the
// original while a controlled enemy is selected.
template <int Index>
void hookHudStance(void* self, void* arg, void* methodInfo) {
  Hook& hook = hooks[Index];
  using Fn = void (*)(void*, void*, void*);
  Fn orig = reinterpret_cast<Fn>(hook.orig);
  if (!orig) return;
  void* mi = pickMethodInfo(hook, methodInfo);
  if (trackedEnemyActive()) {
    TeamSwap swap;
    if (swap.swap()) {
      orig(self, arg, mi);
      return;
    }
  }
  orig(self, arg, mi);
}

// AchievementType values in this game build are 0..43.
constexpr int kAchievementCount = 44;

void* pickMethodInfo(const Hook& hook, void* received) {
  return received ? received : hook.methodInfo;
}

char* trimWhitespace(char* text) {
  while (*text == ' ' || *text == '\t' || *text == '\r') {
    ++text;
  }
  char* end = text + std::strlen(text);
  while (end > text &&
         (end[-1] == ' ' || end[-1] == '\t' || end[-1] == '\r')) {
    *--end = '\0';
  }
  return text;
}

bool parseBoolValue(const char* text, bool* out) {
  if (std::strcmp(text, "1") == 0) {
    *out = true;
    return true;
  }
  if (std::strcmp(text, "0") == 0) {
    *out = false;
    return true;
  }
  return false;
}

bool parseNumberValue(const char* text, int minimum, int maximum, int step,
                      int* out) {
  if (!text || !*text) return false;
  bool negative = false;
  const char* cursor = text;
  if (*cursor == '-') {
    negative = true;
    ++cursor;
  }
  if (!*cursor) return false;
  long long value = 0;
  for (; *cursor; ++cursor) {
    if (*cursor < '0' || *cursor > '9') return false;
    value = value * 10 + (*cursor - '0');
    if (value > 1000000) return false;
  }
  if (negative) value = -value;
  if (value < minimum || value > maximum) return false;
  if (step > 0 && (value - minimum) % step != 0) return false;
  *out = static_cast<int>(value);
  return true;
}

void applySettings(const char* text) {
  bool freeIap = true;
  bool infinityPack = true;
  bool noAds = true;
  bool unlockSkins = false;
  bool unlockAchievements = false;
  bool holdSpellBuy = false;
  bool controlAllUnits = false;
  int controlAllMode = kControlModePlayerOnly;

  char buffer[1024];
  size_t length = std::strlen(text);
  if (length >= sizeof(buffer)) {
    return;
  }
  std::memcpy(buffer, text, length + 1);

  char* line = buffer;
  while (line) {
    char* next = std::strchr(line, '\n');
    if (next) {
      *next++ = '\0';
    }
    char* separator = std::strchr(line, '=');
    if (separator) {
      *separator = '\0';
      char* key = trimWhitespace(line);
      char* value = trimWhitespace(separator + 1);
      bool enabled = false;
      int number = 0;
      if (std::strcmp(key, "free_iap") == 0) {
        if (parseBoolValue(value, &enabled)) freeIap = enabled;
      } else if (std::strcmp(key, "infinity_pack") == 0) {
        if (parseBoolValue(value, &enabled)) infinityPack = enabled;
      } else if (std::strcmp(key, "no_ads") == 0) {
        if (parseBoolValue(value, &enabled)) noAds = enabled;
      } else if (std::strcmp(key, "unlock_skins") == 0) {
        if (parseBoolValue(value, &enabled)) unlockSkins = enabled;
      } else if (std::strcmp(key, "unlock_achievements") == 0) {
        if (parseBoolValue(value, &enabled)) unlockAchievements = enabled;
      } else if (std::strcmp(key, "hold_spell_buy") == 0) {
        if (parseBoolValue(value, &enabled)) holdSpellBuy = enabled;
      } else if (std::strcmp(key, "control_all_units") == 0) {
        if (parseBoolValue(value, &enabled)) controlAllUnits = enabled;
      } else if (std::strcmp(key, "control_all_mode") == 0) {
        if (parseNumberValue(value, kControlModePlayerOnly,
                             kControlModeAllUnits, 1, &number)) {
          controlAllMode = number;
        }
      }
    }
    line = next;
  }

  bool holdChanged = gSettings.holdSpellBuy.load(std::memory_order_relaxed) !=
                     holdSpellBuy;
  bool controlChanged =
      gSettings.controlAllUnits.load(std::memory_order_relaxed) !=
          controlAllUnits ||
      gSettings.controlAllMode.load(std::memory_order_relaxed) !=
          controlAllMode;
  gSettings.freeIap.store(freeIap, std::memory_order_relaxed);
  gSettings.infinityPack.store(infinityPack, std::memory_order_relaxed);
  gSettings.noAds.store(noAds, std::memory_order_relaxed);
  gSettings.unlockSkins.store(unlockSkins, std::memory_order_relaxed);
  gSettings.unlockAchievements.store(unlockAchievements,
                                     std::memory_order_relaxed);
  gSettings.holdSpellBuy.store(holdSpellBuy, std::memory_order_relaxed);
  gSettings.controlAllUnits.store(controlAllUnits, std::memory_order_relaxed);
  gSettings.controlAllMode.store(controlAllMode, std::memory_order_relaxed);
  if (holdChanged) {
    LOGI("hold buy: setting=%d", holdSpellBuy ? 1 : 0);
  }
  if (controlChanged) {
    LOGI("control all: setting=%d mode=%d", controlAllUnits ? 1 : 0,
         controlAllMode);
  }
}

void loadSettingsOnce() {
  FILE* file = std::fopen(gSettingsPath, "rb");
  if (!file) {
    return;
  }
  char buffer[1024];
  size_t size = std::fread(buffer, 1, sizeof(buffer) - 1, file);
  bool failed = std::ferror(file) != 0;
  bool truncated = !failed && !std::feof(file);
  std::fclose(file);
  if (failed || truncated) {
    return;
  }
  buffer[size] = '\0';
  applySettings(buffer);
}

void* settingsWorker(void*) {
  for (;;) {
    loadSettingsOnce();
    usleep(500 * 1000);
  }
  return nullptr;
}

bool hookInitiate(void* productId, void* analytics, void* methodInfo) {
  Hook& self = hooks[kInitiatePurchase];
  using Fn = bool (*)(void*, void*, void*);
  Fn orig = reinterpret_cast<Fn>(self.orig);
  if (!gSettings.freeIap.load(std::memory_order_relaxed)) {
    return orig ? orig(productId, analytics,
                       pickMethodInfo(self, methodInfo))
                : false;
  }
  Hook& debug = hooks[kDebugEditorPurchase];
  using DebugFn = void (*)(void*, void*);
  DebugFn debugFn = reinterpret_cast<DebugFn>(debug.addr);
  if (!debugFn || !debug.methodInfo) {
    LOGE("InitiatePurchase: DebugEditorPurchase missing, using vanilla");
    return orig ? orig(productId, analytics,
                       pickMethodInfo(self, methodInfo))
                : false;
  }
  LOGI("InitiatePurchase intercepted, granting via DebugEditorPurchase");
  debugFn(productId, debug.methodInfo);
  return true;
}

bool hookInfinityHas(void* methodInfo) {
  if (!gSettings.infinityPack.load(std::memory_order_relaxed)) {
    Hook& self = hooks[kInfinityHas];
    using Fn = bool (*)(void*);
    Fn orig = reinterpret_cast<Fn>(self.orig);
    return orig ? orig(pickMethodInfo(self, methodInfo)) : false;
  }
  return true;
}

bool hookInfinityActual(void* methodInfo) {
  if (!gSettings.infinityPack.load(std::memory_order_relaxed)) {
    Hook& self = hooks[kInfinityActual];
    using Fn = bool (*)(void*);
    Fn orig = reinterpret_cast<Fn>(self.orig);
    return orig ? orig(pickMethodInfo(self, methodInfo)) : false;
  }
  return true;
}

void hookInfinityRevoke(void* alsoRevokeAds, void* methodInfo) {
  if (gSettings.infinityPack.load(std::memory_order_relaxed)) {
    return;
  }
  Hook& self = hooks[kInfinityRevoke];
  using Fn = void (*)(void*, void*);
  Fn orig = reinterpret_cast<Fn>(self.orig);
  if (orig) {
    orig(alsoRevokeAds, pickMethodInfo(self, methodInfo));
  }
}

bool hookAdsHas(void* methodInfo) {
  if (!gSettings.noAds.load(std::memory_order_relaxed)) {
    Hook& self = hooks[kAdsHas];
    using Fn = bool (*)(void*);
    Fn orig = reinterpret_cast<Fn>(self.orig);
    return orig ? orig(pickMethodInfo(self, methodInfo)) : false;
  }
  return true;
}

bool hookAdsActual(void* methodInfo) {
  if (!gSettings.noAds.load(std::memory_order_relaxed)) {
    Hook& self = hooks[kAdsActual];
    using Fn = bool (*)(void*);
    Fn orig = reinterpret_cast<Fn>(self.orig);
    return orig ? orig(pickMethodInfo(self, methodInfo)) : false;
  }
  return true;
}

bool hookAdsMayShow(void* methodInfo) {
  if (gSettings.noAds.load(std::memory_order_relaxed)) {
    return false;
  }
  Hook& self = hooks[kAdsMayShow];
  using Fn = bool (*)(void*);
  Fn orig = reinterpret_cast<Fn>(self.orig);
  return orig ? orig(pickMethodInfo(self, methodInfo)) : false;
}

void hookAdsRevoke(void* methodInfo) {
  if (gSettings.noAds.load(std::memory_order_relaxed)) {
    return;
  }
  Hook& self = hooks[kAdsRevoke];
  using Fn = void (*)(void*);
  Fn orig = reinterpret_cast<Fn>(self.orig);
  if (orig) {
    orig(pickMethodInfo(self, methodInfo));
  }
}

bool hookSkinPurchasedOne(void* self, void* skin, void* methodInfo) {
  if (gSettings.unlockSkins.load(std::memory_order_relaxed)) {
    return true;
  }
  Hook& hook = hooks[kSkinIsPurchasedOne];
  using Fn = bool (*)(void*, void*, void*);
  Fn orig = reinterpret_cast<Fn>(hook.orig);
  return orig ? orig(self, skin, pickMethodInfo(hook, methodInfo)) : false;
}

bool hookSkinPurchasedTwo(void* self, void* unit, void* skin,
                          void* methodInfo) {
  if (gSettings.unlockSkins.load(std::memory_order_relaxed)) {
    return true;
  }
  Hook& hook = hooks[kSkinIsPurchasedTwo];
  using Fn = bool (*)(void*, void*, void*, void*);
  Fn orig = reinterpret_cast<Fn>(hook.orig);
  return orig ? orig(self, unit, skin, pickMethodInfo(hook, methodInfo))
              : false;
}

// Guards the unlock-all batches so a nested Load/Unlock cannot recurse.
thread_local bool tInAchievementBatch = false;

void callUnlock(int id) {
  Hook& unlock = hooks[kAchievementsUnlock];
  using Fn = void (*)(int, void*);
  Fn unlockFn = reinterpret_cast<Fn>(unlock.addr);
  if (!unlockFn || !unlock.methodInfo) {
    return;
  }
  unlockFn(id, unlock.methodInfo);
}

void runAchievementBatch() {
  Hook& unlock = hooks[kAchievementsUnlock];
  if (!unlock.addr || !unlock.methodInfo) {
    LOGE("achievement batch skipped: Unlock missing");
    return;
  }
  for (int id = 0; id < kAchievementCount; ++id) {
    callUnlock(id);
  }
}

void hookAchievementsLoad(void* methodInfo) {
  Hook& self = hooks[kAchievementsLoad];
  using Fn = void (*)(void*);
  Fn orig = reinterpret_cast<Fn>(self.orig);
  if (tInAchievementBatch) {
    if (orig) {
      orig(pickMethodInfo(self, methodInfo));
    }
    return;
  }
  tInAchievementBatch = true;
  if (orig) {
    orig(pickMethodInfo(self, methodInfo));
  }
  if (gSettings.unlockAchievements.load(std::memory_order_relaxed)) {
    runAchievementBatch();
  }
  tInAchievementBatch = false;
}

void hookAchievementsSync(void* methodInfo) {
  Hook& self = hooks[kAchievementsSync];
  using Fn = void (*)(void*);
  Fn orig = reinterpret_cast<Fn>(self.orig);
  if (tInAchievementBatch) {
    if (orig) {
      orig(pickMethodInfo(self, methodInfo));
    }
    return;
  }
  tInAchievementBatch = true;
  if (orig) {
    orig(pickMethodInfo(self, methodInfo));
  }
  if (gSettings.unlockAchievements.load(std::memory_order_relaxed)) {
    runAchievementBatch();
  }
  tInAchievementBatch = false;
}

int hookTotal() { return static_cast<int>(sizeof(hooks) / sizeof(hooks[0])); }

int left = 0;

template <typename T>
bool bindSymbol(void* handle, const char* symbol, T* out) {
  void* address = xdl_sym(handle, symbol, nullptr);
  if (!address) address = xdl_dsym(handle, symbol, nullptr);
  if (!address) {
    LOGE("missing symbol %s", symbol);
    return false;
  }
  *out = reinterpret_cast<T>(address);
  return true;
}

bool bindApi(void* handle) {
  if (!bindSymbol(handle, "il2cpp_domain_get", &api.domain) ||
      !bindSymbol(handle, "il2cpp_domain_get_assemblies", &api.assemblies) ||
      !bindSymbol(handle, "il2cpp_assembly_get_image", &api.image) ||
      !bindSymbol(handle, "il2cpp_image_get_class_count", &api.classCount) ||
      !bindSymbol(handle, "il2cpp_image_get_class", &api.classAt) ||
      !bindSymbol(handle, "il2cpp_class_get_methods", &api.methods) ||
      !bindSymbol(handle, "il2cpp_method_get_name", &api.name) ||
      !bindSymbol(handle, "il2cpp_method_get_param_count", &api.argc) ||
      !bindSymbol(handle, "il2cpp_class_get_name", &api.className) ||
      !bindSymbol(handle, "il2cpp_class_get_namespace",
                  &api.classNamespace) ||
      !bindSymbol(handle, "il2cpp_thread_attach", &api.attach)) {
    return false;
  }

  // Optional: not every IL2CPP build exports the pointer accessor.
  api.ptr = reinterpret_cast<decltype(api.ptr)>(
      xdl_sym(handle, "il2cpp_method_get_pointer", nullptr));
  // Optional: used only to resolve ItemShop.selectedBuyButton at runtime.
  api.classGetFieldFromName =
      reinterpret_cast<decltype(api.classGetFieldFromName)>(xdl_sym(
          handle, "il2cpp_class_get_field_from_name", nullptr));
  api.fieldGetOffset = reinterpret_cast<decltype(api.fieldGetOffset)>(
      xdl_sym(handle, "il2cpp_field_get_offset", nullptr));
  api.fieldStaticGetValue =
      reinterpret_cast<decltype(api.fieldStaticGetValue)>(xdl_sym(
          handle, "il2cpp_field_static_get_value", nullptr));
  if (!api.classGetFieldFromName || !api.fieldGetOffset) {
    LOGE("field lookup symbols missing; hold-to-buy/control-all stay vanilla");
  }
  if (!api.fieldStaticGetValue) {
    LOGE("field static read missing; control-all stays vanilla");
  }
  return true;
}

bool isValid(void* address);

void* methodAddr(void* method) {
  if (api.ptr) {
    if (void* pointer = api.ptr(method)) {
      if (isValid(pointer)) return pointer;
    }
  }
  // Unity 6 IL2CPP keeps the direct entry in the first MethodInfo pointer and
  // the virtual/interface dispatch entry in the second. Virtual methods such as
  // Selectable.OnPointerDown are reached through the second one.
  void* virtualPointer =
      *reinterpret_cast<void**>(static_cast<char*>(method) + sizeof(void*));
  if (isValid(virtualPointer)) return virtualPointer;
  void* pointer = *reinterpret_cast<void**>(method);
  return isValid(pointer) ? pointer : nullptr;
}

// Loaded ELF image located outside this library's linker namespace.
struct Image {
  uintptr_t base = 0;  // mapping of the ELF header (file offset 0)
  uintptr_t loadBias = 0;
  const ElfW(Phdr)* phdr = nullptr;
  size_t phnum = 0;
  char path[512] = {};
};

Image gImage;

bool endsWith(const char* text, const char* suffix) {
  size_t textLen = std::strlen(text);
  size_t suffixLen = std::strlen(suffix);
  return textLen >= suffixLen &&
         std::memcmp(text + textLen - suffixLen, suffix, suffixLen) == 0;
}

// Parses /proc/self/maps to find the base mapping of libil2cpp.so and reads its
// program headers straight from memory.
bool locateImage(const char* soname, Image* out) {
  FILE* maps = std::fopen("/proc/self/maps", "r");
  if (!maps) {
    LOGE("cannot open /proc/self/maps");
    return false;
  }
  char line[1024];
  unsigned long firstStart = 0;
  unsigned long headerStart = 0;
  char headerPath[sizeof(out->path)] = {};
  char suffix[128];
  std::snprintf(suffix, sizeof(suffix), "/%s", soname);
  while (std::fgets(line, sizeof(line), maps)) {
    unsigned long start = 0, end = 0, offset = 0, inode = 0;
    char perms[8] = {};
    char dev[16] = {};
    int consumed = 0;
    if (std::sscanf(line, "%lx-%lx %7s %lx %15s %lu %n", &start, &end, perms,
                    &offset, dev, &inode, &consumed) < 6) {
      continue;
    }
    char* path = line + consumed;
    while (*path == ' ' || *path == '\t') path++;
    size_t len = std::strlen(path);
    while (len > 0 && (path[len - 1] == '\n' || path[len - 1] == ' ')) {
      path[--len] = '\0';
    }
    static const char kDeleted[] = " (deleted)";
    if (endsWith(path, kDeleted)) {
      path[len - sizeof(kDeleted) + 1] = '\0';
    }
    if (!endsWith(path, suffix)) continue;
    if (!firstStart || start < firstStart) firstStart = start;
    if (offset == 0 && !headerStart) {
      headerStart = start;
      std::snprintf(headerPath, sizeof(headerPath), "%s", path);
    }
  }
  std::fclose(maps);

  unsigned long base = headerStart ? headerStart : firstStart;
  if (!base) return false;
  if (!headerPath[0]) {
    // No offset-0 mapping line carried a path; reuse the matched suffix.
    std::snprintf(headerPath, sizeof(headerPath), "%s", suffix + 1);
  }

  const ElfW(Ehdr)* ehdr = reinterpret_cast<const ElfW(Ehdr)*>(base);
  if (std::memcmp(ehdr->e_ident, ELFMAG, SELFMAG) != 0 ||
      ehdr->e_ident[EI_CLASS] != ELFCLASS64 ||
      ehdr->e_phentsize != sizeof(ElfW(Phdr)) || ehdr->e_phnum == 0 ||
      ehdr->e_phnum > 128) {
    return false;
  }
  const ElfW(Phdr)* phdr =
      reinterpret_cast<const ElfW(Phdr)*>(base + ehdr->e_phoff);
  uintptr_t minVaddr = UINTPTR_MAX;
  for (size_t i = 0; i < ehdr->e_phnum; i++) {
    if (phdr[i].p_type == PT_LOAD && phdr[i].p_vaddr < minVaddr) {
      minVaddr = phdr[i].p_vaddr;
    }
  }
  if (minVaddr == UINTPTR_MAX) return false;
  long pageSize = sysconf(_SC_PAGESIZE);
  if (pageSize <= 0) pageSize = 4096;
  uintptr_t pageMask = ~(static_cast<uintptr_t>(pageSize) - 1);
  uintptr_t bias = base - (minVaddr & pageMask);

  out->base = base;
  out->loadBias = bias;
  out->phdr = phdr;
  out->phnum = ehdr->e_phnum;
  std::snprintf(out->path, sizeof(out->path), "%s", headerPath);
  return true;
}

bool isExecutableAddress(const void* address) {
  uintptr_t addr = reinterpret_cast<uintptr_t>(address);
  for (size_t i = 0; i < gImage.phnum; i++) {
    const ElfW(Phdr)& p = gImage.phdr[i];
    if (p.p_type != PT_LOAD || !(p.p_flags & PF_X)) continue;
    uintptr_t start = gImage.loadBias + p.p_vaddr;
    if (addr >= start && addr < start + p.p_memsz) return true;
  }
  return false;
}

bool isValid(void* address) {
  if (!address || !gImage.base || !isExecutableAddress(address) ||
      reinterpret_cast<uintptr_t>(address) % 4 != 0) {
    return false;
  }
  // Skip compiler-generated empty methods (a single return instruction).
  return *static_cast<const uint32_t*>(address) != 0xd65f03c0;
}

bool sameName(const char* lhs, const char* rhs) {
  return lhs && rhs && std::strcmp(lhs, rhs) == 0;
}

void* gItemShopClass = nullptr;
void* gSelectableClass = nullptr;

void scanClass(void* cls, const char* ns, const char* name) {
  bool itemShop =
      sameName(ns, "StickWar.UserInterface") && sameName(name, "ItemShop");
  bool selectable =
      sameName(ns, "UnityEngine.UI") && sameName(name, "Selectable");
  bool gameController =
      sameName(ns, "StickWar.Game") && sameName(name, "GameController");
  bool userInterface =
      sameName(ns, "StickWar.Game") && sameName(name, "UserInterface");
  bool ai = sameName(ns, "StickWar.Game.Entities.Ai") && sameName(name, "Ai");
  bool unit =
      sameName(ns, "StickWar.Game.Entities") && sameName(name, "Unit");
  bool teamAi =
      sameName(ns, "StickWar.Game.Entities.Ai") && sameName(name, "TeamAi");
  if (itemShop) gItemShopClass = cls;
  if (selectable) gSelectableClass = cls;
  if (gameController) gGameControllerClass = cls;
  if (userInterface) gUserInterfaceClass = cls;
  if (ai) gAiClass = cls;
  if (unit) gUnitClass = cls;
  if (teamAi) gTeamAiClass = cls;

  bool wanted = false;
  for (const Hook& h : hooks) {
    if (!h.addr && sameName(h.ns, ns) && sameName(h.cls, name)) {
      wanted = true;
      break;
    }
  }
  if (!wanted) return;

  void* iterator = nullptr;
  while (void* method = api.methods(cls, &iterator)) {
    const char* methodName = api.name(method);
    if (!methodName) continue;
    int argc = api.argc(method);
    for (Hook& h : hooks) {
      if (h.addr || !sameName(h.ns, ns) || !sameName(h.cls, name)) continue;
      if (std::strcmp(methodName, h.name) != 0 || argc != h.argc) continue;
      void* address = methodAddr(method);
      if (!isValid(address)) continue;
      h.addr = address;
      h.methodInfo = method;
      left--;
    }
  }
}

void scan() {
  void* domain = api.domain();
  if (!domain) return;

  size_t count = 0;
  void** assemblies = api.assemblies(domain, &count);
  if (!assemblies) return;

  for (size_t i = 0; i < count; i++) {
    void* image = api.image(assemblies[i]);
    if (!image) continue;
    size_t classes = api.classCount(image);
    for (size_t j = 0; j < classes; j++) {
      void* cls = api.classAt(image, j);
      if (!cls) continue;
      const char* ns = api.classNamespace(cls);
      const char* name = api.className(cls);
      if (!ns || !name) continue;
      scanClass(cls, ns, name);
      if (!left && gGameControllerClass && gUserInterfaceClass && gAiClass &&
          gUnitClass && gTeamAiClass) {
        return;
      }
    }
  }
}

void* resolveField(void* cls, const char* fieldName, const char* feature) {
  if (!cls) {
    LOGE("%s disabled: class missing for field %s", feature, fieldName);
    return nullptr;
  }
  void* field = api.classGetFieldFromName(cls, fieldName);
  if (!field) {
    LOGE("%s disabled: field %s missing", feature, fieldName);
  }
  return field;
}

bool resolveFieldOffset(void* cls, const char* fieldName, size_t* out,
                        const char* feature) {
  void* field = resolveField(cls, fieldName, feature);
  if (!field) return false;
  size_t offset = api.fieldGetOffset(field);
  if (offset == 0 || offset > 0x1000) {
    LOGE("%s disabled: invalid offset %zu for field %s", feature, offset,
         fieldName);
    return false;
  }
  *out = offset;
  LOGI("%s: %s offset %zu", feature, fieldName, offset);
  return true;
}

void resolveHoldTarget() {
  if (!api.classGetFieldFromName || !api.fieldGetOffset) {
    LOGE("hold buy disabled: field lookup api missing");
    return;
  }
  resolveFieldOffset(gItemShopClass, "selectedBuyButton",
                     &gSelectedBuyButtonOffset, "hold buy");
  resolveFieldOffset(gSelectableClass, "m_Interactable",
                     &gSelectableInteractableOffset, "hold buy");
  resolveFieldOffset(gSelectableClass, "m_GroupsAllowInteraction",
                     &gSelectableGroupsOffset, "hold buy");
}

void resolveControlTarget() {
  if (!api.classGetFieldFromName || !api.fieldGetOffset) {
    LOGE("control all disabled: field lookup api missing");
    return;
  }
  if (!api.fieldStaticGetValue) {
    LOGE("control all disabled: static field api missing");
    return;
  }
  gGameControllerInstanceField =
      resolveField(gGameControllerClass, "Instance", "control all");
  resolveFieldOffset(gGameControllerClass, "FriendlyTeam",
                     &gFriendlyTeamOffset, "control all");
  resolveFieldOffset(gGameControllerClass, "EnemyTeam", &gEnemyTeamOffset,
                     "control all");
  resolveFieldOffset(gUserInterfaceClass, "unitSelected", &gUiSelectedOffset,
                     "control all");
  resolveFieldOffset(gAiClass, "unit", &gAiUnitOffset, "control all");
  resolveFieldOffset(gUnitClass, "_isAiDisabled", &gUnitAiDisabledOffset,
                     "control all");
  resolveFieldOffset(gUnitClass, "team", &gUnitTeamOffset, "control all");
  resolveFieldOffset(gTeamAiClass, "_team", &gTeamAiTeamOffset, "control all");
}

bool initShadowhook() {
  int error = shadowhook_init(SHADOWHOOK_MODE_UNIQUE, false);
  if (error) {
    LOGE("shadowhook init failed: %d %s", error,
         shadowhook_to_errmsg(error));
    return false;
  }
  LOGI("shadowhook init ok");
  return true;
}

void installHook(Hook& hook) {
  void* stub = shadowhook_hook_func_addr(hook.addr, hook.fn, &hook.orig);
  if (stub) {
    hook.installed = true;
    LOGI("%s.%s::%s(%d) hooked at %zx", hook.ns, hook.cls, hook.name,
         hook.argc, reinterpret_cast<uintptr_t>(hook.addr));
    return;
  }
  int error = shadowhook_get_errno();
  LOGE("%s.%s::%s(%d) hook failed at %zx: %d %s", hook.ns, hook.cls,
       hook.name, hook.argc, reinterpret_cast<uintptr_t>(hook.addr), error,
       shadowhook_to_errmsg(error));
}

void installAll() {
  for (Hook& h : hooks) {
    if (!h.addr) {
      LOGE("%s.%s::%s(%d) not found", h.ns, h.cls, h.name, h.argc);
    } else if (h.fn) {
      installHook(h);
    }
  }
  LOGI("hold buy: ready=%d selectedBuyButton=%zu interactable=%zu groups=%zu",
       holdReady() ? 1 : 0, gSelectedBuyButtonOffset,
       gSelectableInteractableOffset, gSelectableGroupsOffset);
  LOGI("control all: ready=%d", controlAllReady() ? 1 : 0);
}

bool waitForImage(const char* soname, int seconds) {
  for (int i = 0; i < seconds * 2; i++) {
    if (locateImage(soname, &gImage)) return true;
    usleep(500 * 1000);
  }
  return false;
}

void* worker(void*) {
  LOGI("worker start");
  // ShadowHook is initialized here, not in a library constructor, because the
  // constructor runs under the linker lock.
  if (!initShadowhook()) return nullptr;

  if (!waitForImage("libil2cpp.so", 120)) {
    LOGE("libil2cpp.so not found");
    return nullptr;
  }
  LOGI("libil2cpp image at %zx bias %zx (%s)",
       static_cast<size_t>(gImage.base), static_cast<size_t>(gImage.loadBias),
       gImage.path);

  // Give IL2CPP a moment to finish loading its metadata before scanning.
  sleep(2);

  struct dl_phdr_info info = {};
  info.dlpi_addr = static_cast<ElfW(Addr)>(gImage.loadBias);
  info.dlpi_name = gImage.path;
  info.dlpi_phdr = gImage.phdr;
  info.dlpi_phnum = static_cast<ElfW(Half)>(gImage.phnum);
  void* handle = xdl_open2(&info);
  if (!handle) {
    LOGE("xdl_open2 failed");
    return nullptr;
  }
  if (!bindApi(handle)) {
    LOGE("il2cpp api incomplete");
    xdl_close(handle);
    return nullptr;
  }
  LOGI("il2cpp api ok");

  void* domain = nullptr;
  for (int i = 0; i < 60 && !(domain = api.domain()); i++) {
    sleep(1);
  }
  if (!domain) {
    LOGE("il2cpp domain not ready");
    xdl_close(handle);
    return nullptr;
  }

  left = hookTotal();
  api.attach(domain);
  scan();
  resolveHoldTarget();
  resolveControlTarget();
  LOGI("scan done: %d/%d methods found", hookTotal() - left, hookTotal());

  installAll();
  LOGI("hooks installed");
  xdl_close(handle);
  return nullptr;
}

void startMod(const char* settingsPath) {
  bool expected = false;
  if (!gStarted.compare_exchange_strong(expected, true)) {
    return;
  }
  if (settingsPath && *settingsPath) {
    size_t length = std::strlen(settingsPath);
    if (length < sizeof(gSettingsPath)) {
      std::memcpy(gSettingsPath, settingsPath, length + 1);
    } else {
      LOGE("settings path too long; using defaults");
    }
  } else {
    LOGE("settings path missing; using defaults");
  }

  if (gSettingsPath[0]) {
    pthread_t settingsThread;
    if (pthread_create(&settingsThread, nullptr, settingsWorker, nullptr) ==
        0) {
      pthread_detach(settingsThread);
    } else {
      LOGE("settings thread create failed; using defaults");
    }
  }

  pthread_t thread;
  if (pthread_create(&thread, nullptr, worker, nullptr) == 0) {
    pthread_detach(thread);
  } else {
    gStarted.store(false);
    LOGE("worker thread create failed");
  }
}

bool readSettingsPath(JNIEnv* env, char* out, size_t capacity) {
  jclass system = env->FindClass("java/lang/System");
  if (!system) return false;
  jmethodID getProperty = env->GetStaticMethodID(
      system, "getProperty", "(Ljava/lang/String;)Ljava/lang/String;");
  if (!getProperty) {
    env->DeleteLocalRef(system);
    return false;
  }
  jstring key = env->NewStringUTF("kibox.mod.settings");
  if (!key) {
    env->DeleteLocalRef(system);
    return false;
  }
  jstring value = reinterpret_cast<jstring>(
      env->CallStaticObjectMethod(system, getProperty, key));
  env->DeleteLocalRef(key);
  env->DeleteLocalRef(system);
  if (!value) return false;
  const char* text = env->GetStringUTFChars(value, nullptr);
  if (text) {
    size_t length = std::strlen(text);
    if (length > 0 && length < capacity) {
      std::memcpy(out, text, length + 1);
    }
    env->ReleaseStringUTFChars(value, text);
  }
  env->DeleteLocalRef(value);
  return out[0] != '\0';
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
  JNIEnv* env = nullptr;
  if (!vm ||
      vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
    LOGE("JNI_OnLoad without JNIEnv");
    return JNI_VERSION_1_6;
  }
  char settingsPath[sizeof(gSettingsPath)] = {};
  if (!readSettingsPath(env, settingsPath, sizeof(settingsPath))) {
    if (env->ExceptionCheck()) env->ExceptionClear();
    LOGE("settings property missing; using defaults");
  }
  startMod(settingsPath);
  return JNI_VERSION_1_6;
}
