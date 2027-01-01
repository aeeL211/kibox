#include "hooks.h"

#include <elf.h>
#include <link.h>
#include <unistd.h>

#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstring>

#include "feature_flags.h"
#include "feature_registry.h"
#include "hook_manager.h"
#include "log.h"

namespace {

// Addresses are virtual addresses in libmain.so from the 2026.12.11 build
// (versionCode 506). Every hook site is checked against its first two
// instructions before installing, so a different build stays vanilla.
constexpr uintptr_t kProfileStat = 0x6c95a0;
constexpr uintptr_t kGlobalStat = 0x6c94ac;
constexpr uintptr_t kVerifyPurchase = 0x7c0514;
constexpr uintptr_t kIsDriverUnlocked = 0x6c99a4;
constexpr uintptr_t kIsVehicleUnlocked = 0x6c9e64;
constexpr uintptr_t kDriverSkinUnlocked = 0x6dbd74;
constexpr uintptr_t kVehicleSkinUnlocked = 0x6dbcd0;
constexpr uintptr_t kNotifyPurchase = 0x6b5aa8;
constexpr uintptr_t kFirePurchaseEvent = 0x6b655c;
constexpr uintptr_t kDictLookup = 0x8cfa50;
constexpr uintptr_t kDictSlot = 0x8cff94;
constexpr uintptr_t kSlotSetInt = 0x8d0834;
constexpr uintptr_t kGlobalContext = 0xe84fe8;
constexpr uintptr_t kGameVm = 0xe88c00;
constexpr uintptr_t kGlobalItems = 0xe85548;

constexpr uint32_t kProfileStatWord0 = 0xa9be7bfdu;
constexpr uint32_t kProfileStatWord1 = 0xf9000bf3u;
constexpr uint32_t kGlobalStatWord0 = 0xa9be7bfdu;
constexpr uint32_t kGlobalStatWord1 = 0xa9014ff4u;
constexpr uint32_t kVerifyPurchaseWord0 = 0xd10243ffu;
constexpr uint32_t kVerifyPurchaseWord1 = 0xa9067bfdu;
constexpr uint32_t kUnlockQueryWord0 = 0xa9be7bfdu;
constexpr uint32_t kUnlockQueryWord1 = 0xf9000bf3u;
constexpr uint32_t kDriverSkinWord0 = 0xb4000301u;
constexpr uint32_t kDriverSkinWord1 = 0xa9bf7bfdu;
constexpr uint32_t kVehicleSkinWord0 = 0xb40002a1u;
constexpr uint32_t kVehicleSkinWord1 = 0xa9be7bfdu;

std::atomic<uintptr_t> gBias{0};
std::atomic<bool> gPending{false};
std::atomic<int32_t> gLastProgress{0};

std::atomic<int32_t> gUnlockApplied{-1};
uint8_t gUnlockSaved = 0;
bool gUnlockSavedValid = false;

void* gProfileStatOrig = nullptr;
void* gGlobalStatOrig = nullptr;
void* gVerifyPurchaseOrig = nullptr;
void* gIsDriverUnlockedOrig = nullptr;
void* gIsVehicleUnlockedOrig = nullptr;
void* gDriverSkinOrig = nullptr;
void* gVehicleSkinOrig = nullptr;

}  // namespace

extern "C" void callSret2(void* fn, void* a0, void* a1, void* sret)
    __attribute__((used));
extern "C" void bbr2ProfileStatTrampoline();
extern "C" void bbr2GlobalStatTrampoline();
extern "C" void bbr2DriverUnlockTrampoline();
extern "C" void bbr2VehicleUnlockTrampoline();
extern "C" void bbr2ProfileStatHook(void* self, void* arg, void* sret)
    __attribute__((used));
extern "C" void bbr2GlobalStatHook(void* self, void* arg, void* sret)
    __attribute__((used));
extern "C" void bbr2DriverUnlockHook(void* self, void* arg, void* sret)
    __attribute__((used));
extern "C" void bbr2VehicleUnlockHook(void* self, void* arg, void* sret)
    __attribute__((used));

asm(
    ".text\n"
    ".p2align 2\n"
    ".global callSret2\n"
    ".type callSret2,%function\n"
    "callSret2:\n"
    "  mov x8, x3\n"
    "  mov x4, x0\n"
    "  mov x0, x1\n"
    "  mov x1, x2\n"
    "  br x4\n"
    ".size callSret2, .-callSret2\n"
    ".p2align 2\n"
    ".global bbr2ProfileStatTrampoline\n"
    ".type bbr2ProfileStatTrampoline,%function\n"
    "bbr2ProfileStatTrampoline:\n"
    "  mov x2, x8\n"
    "  b bbr2ProfileStatHook\n"
    ".size bbr2ProfileStatTrampoline, .-bbr2ProfileStatTrampoline\n"
    ".p2align 2\n"
    ".global bbr2GlobalStatTrampoline\n"
    ".type bbr2GlobalStatTrampoline,%function\n"
    "bbr2GlobalStatTrampoline:\n"
    "  mov x2, x8\n"
    "  b bbr2GlobalStatHook\n"
    ".size bbr2GlobalStatTrampoline, .-bbr2GlobalStatTrampoline\n"
    ".p2align 2\n"
    ".global bbr2DriverUnlockTrampoline\n"
    ".type bbr2DriverUnlockTrampoline,%function\n"
    "bbr2DriverUnlockTrampoline:\n"
    "  mov x2, x8\n"
    "  b bbr2DriverUnlockHook\n"
    ".size bbr2DriverUnlockTrampoline, .-bbr2DriverUnlockTrampoline\n"
    ".p2align 2\n"
    ".global bbr2VehicleUnlockTrampoline\n"
    ".type bbr2VehicleUnlockTrampoline,%function\n"
    "bbr2VehicleUnlockTrampoline:\n"
    "  mov x2, x8\n"
    "  b bbr2VehicleUnlockHook\n"
    ".size bbr2VehicleUnlockTrampoline, .-bbr2VehicleUnlockTrampoline\n");

namespace {

bool endsWith(const char* text, const char* suffix) {
  size_t textLen = std::strlen(text);
  size_t suffixLen = std::strlen(suffix);
  return textLen >= suffixLen &&
         std::memcmp(text + textLen - suffixLen, suffix, suffixLen) == 0;
}

// The game library lives in the guest linker namespace, so dlsym() cannot see
// it. /proc/self/maps gives the mapping of file offset zero and the ELF header
// there supplies the load bias.
bool findLoadBias(const char* soname, uintptr_t* out) {
  FILE* maps = std::fopen("/proc/self/maps", "r");
  if (!maps) return false;
  char line[1024];
  unsigned long firstStart = 0;
  unsigned long headerStart = 0;
  char suffix[128];
  std::snprintf(suffix, sizeof(suffix), "/%s", soname);
  while (std::fgets(line, sizeof(line), maps)) {
    unsigned long start = 0;
    unsigned long end = 0;
    unsigned long offset = 0;
    unsigned long inode = 0;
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
    if (offset == 0 && !headerStart) headerStart = start;
  }
  std::fclose(maps);

  unsigned long base = headerStart ? headerStart : firstStart;
  if (!base) return false;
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
  *out = base - (minVaddr & pageMask);
  return true;
}

bool matchesPrologue(uintptr_t address, uint32_t word0, uint32_t word1) {
  const auto* code = reinterpret_cast<const uint32_t*>(address);
  return code[0] == word0 && code[1] == word1;
}

const char* statKey(void* box) {
  if (!box) return nullptr;
  const char* object = *reinterpret_cast<const char* const*>(box);
  if (!object) return nullptr;
  return object + 0xc;
}

void* dictSlot(uintptr_t bias, void* dict, const char* key) {
  if (!dict || !key) return nullptr;
  if (*reinterpret_cast<int32_t*>(dict) != 6) return nullptr;
  using SlotFn = void* (*)(void*, const char*);
  auto slotAt = reinterpret_cast<SlotFn>(bias + kDictSlot);
  return slotAt(dict, key);
}

void setProfileStat(uintptr_t bias, void* profile, const char* key,
                    int32_t value) {
  if (!profile) return;
  void* dict = static_cast<char*>(profile) + 0xff0;
  void* slot = dictSlot(bias, dict, key);
  if (!slot) return;
  using SetIntFn = void (*)(void*, int32_t);
  reinterpret_cast<SetIntFn>(bias + kSlotSetInt)(slot, value);
}

// Writes an alias key only if the profile already has it as a numeric stat, so
// an unexpected build does not gain new saved keys from the mod.
void setProfileStatIfPresent(uintptr_t bias, void* profile, const char* key,
                             int32_t value) {
  if (!profile) return;
  void* dict = static_cast<char*>(profile) + 0xff0;
  if (*reinterpret_cast<int32_t*>(dict) != 6) return;
  using LookupFn = void* (*)(void*, const char*);
  void* slot =
      reinterpret_cast<LookupFn>(bias + kDictLookup)(dict, key);
  if (!slot) return;
  int32_t type = *reinterpret_cast<int32_t*>(slot);
  if (type != 1 && type != 2 && type != 7) return;
  using SetIntFn = void (*)(void*, int32_t);
  reinterpret_cast<SetIntFn>(bias + kSlotSetInt)(slot, value);
}

struct Thresholds {
  char* data = nullptr;
  int count = 0;

  int32_t at(int index) const {
    return *reinterpret_cast<const int32_t*>(data + index * 8);
  }
};

Thresholds readThresholds(uintptr_t bias) {
  Thresholds result;
  void* items = *reinterpret_cast<void**>(bias + kGlobalItems);
  if (!items) return result;
  char* begin = *reinterpret_cast<char**>(static_cast<char*>(items) + 1096);
  char* end = *reinterpret_cast<char**>(static_cast<char*>(items) + 1104);
  if (!begin || !end || end <= begin) return result;
  uintptr_t bytes = static_cast<uintptr_t>(end - begin);
  uintptr_t count = bytes / 8;
  if (count == 0 || count > 1024) return result;
  result.data = begin;
  result.count = static_cast<int>(count);
  return result;
}

void applyProgress(uintptr_t bias, void* profile) {
  if (!profile) return;
  Features& f = features();
  int32_t xp = f.xp.load(std::memory_order_relaxed);
  int32_t level = f.level.load(std::memory_order_relaxed);
  if (xp <= 0 && level <= 0) return;
  Thresholds table = readThresholds(bias);
  if (table.count == 0) return;
  int maxIndex = table.count - 1;
  // The newer control wins when both inputs have a stored value.
  bool useXp = gLastProgress.load(std::memory_order_relaxed) ==
                   feature_number::kSetXp
                   ? xp > 0
                   : level <= 0 && xp > 0;
  int index = 0;
  int32_t current = 0;
  int32_t total = 0;
  if (useXp) {
    total = xp > 0 ? xp : 0;
    for (int i = 0; i < table.count; i++) {
      if (table.at(i) <= total) {
        index = i;
        current = total - table.at(i);
      } else {
        break;
      }
    }
    if (index >= maxIndex) {
      index = maxIndex;
      current = 0;
    }
    total = table.at(index) + current;
  } else {
    int32_t requested = level > 0 ? level : 0;
    // The menu number is the visible level, one-based like the game UI.
    int32_t zeroBased = requested > 0 ? requested - 1 : 0;
    if (zeroBased > maxIndex) zeroBased = maxIndex;
    index = static_cast<int>(zeroBased);
    current = 0;
    total = table.at(index);
  }
  *reinterpret_cast<int32_t*>(static_cast<char*>(profile) + 1132) = index;
  *reinterpret_cast<int32_t*>(static_cast<char*>(profile) + 1128) = current;
  setProfileStat(bias, profile, "XP", total);
  setProfileStat(bias, profile, "Level", index + 1);
}

void applyProfile(uintptr_t bias, void* profile) {
  if (!profile) return;
  Features& f = features();
  int32_t coins = f.coins.load(std::memory_order_relaxed);
  int32_t gems = f.gems.load(std::memory_order_relaxed);
  int32_t decals = f.decals.load(std::memory_order_relaxed);
  int32_t itemAmount = f.itemAmount.load(std::memory_order_relaxed);
  if (coins > 0) {
    setProfileStat(bias, profile, "Coins", coins);
    setProfileStatIfPresent(bias, profile, "SC", coins);
    setProfileStatIfPresent(bias, profile, "StandardCurrency", coins);
  }
  if (gems > 0) {
    setProfileStatIfPresent(bias, profile, "Gems", gems);
    setProfileStatIfPresent(bias, profile, "PC", gems);
    setProfileStatIfPresent(bias, profile, "PremiumCurrency", gems);
  }
  if (decals > 0) setProfileStat(bias, profile, "Decals", decals);
  if (itemAmount > 0) {
    setProfileStat(bias, profile, "ITEM_AMOUNT", itemAmount);
  }
  applyProgress(bias, profile);
}

void applyUnlock(uintptr_t bias) {
  Features& f = features();
  bool enable = f.unlockDrivers.load(std::memory_order_relaxed) ||
                f.unlockCars.load(std::memory_order_relaxed) ||
                f.unlockDriverSkins.load(std::memory_order_relaxed) ||
                f.unlockCarSkins.load(std::memory_order_relaxed);
  int32_t wanted = enable ? 1 : 0;
  int32_t previous = gUnlockApplied.load(std::memory_order_acquire);
  if (previous == wanted) return;
  if (!enable && previous <= 0) return;
  void* context = *reinterpret_cast<void**>(bias + kGlobalContext);
  if (!context) return;
  uint8_t* flag = reinterpret_cast<uint8_t*>(static_cast<char*>(context) + 264);
  if (enable) {
    if (previous < 0) {
      gUnlockSaved = *flag;
      gUnlockSavedValid = true;
    }
    *flag = 1;
    gUnlockApplied.store(1, std::memory_order_release);
    LOGI("UnlockAll flag set");
  } else {
    *flag = gUnlockSavedValid ? gUnlockSaved : 0;
    gUnlockApplied.store(0, std::memory_order_release);
    LOGI("UnlockAll flag restored");
  }
}

// Scripts keep reading profile stats for the HUD, so the getter hooks are the
// game-thread trigger for changes queued by the menu.
void flushPending() {
  if (!gPending.load(std::memory_order_acquire)) return;
  uintptr_t bias = gBias.load(std::memory_order_acquire);
  if (!bias) return;
  if (!gPending.exchange(false, std::memory_order_acq_rel)) return;
  applyUnlock(bias);

  Features& f = features();
  bool anyStat = f.coins.load(std::memory_order_relaxed) > 0 ||
                 f.gems.load(std::memory_order_relaxed) > 0 ||
                 f.decals.load(std::memory_order_relaxed) > 0 ||
                 f.itemAmount.load(std::memory_order_relaxed) > 0 ||
                 f.xp.load(std::memory_order_relaxed) > 0 ||
                 f.level.load(std::memory_order_relaxed) > 0;
  if (!anyStat) return;

  // Only the active profile is touched so other save slots stay unchanged.
  void* context = *reinterpret_cast<void**>(bias + kGlobalContext);
  if (context) {
    void* profile =
        *reinterpret_cast<void**>(static_cast<char*>(context) + 1032);
    applyProfile(bias, profile);
  }
}

const char* productIdOf(const void* event) {
  const auto* bytes = static_cast<const uint8_t*>(event);
  const char* text = static_cast<const char*>(event) + 16;
  if ((bytes[16] & 1) != 0) {
    text = *reinterpret_cast<const char* const*>(bytes + 32);
  } else {
    text = reinterpret_cast<const char*>(bytes + 17);
  }
  return text;
}

void hookVerifyPurchase(void* event) {
  Features& f = features();
  if (f.freeIap.load(std::memory_order_acquire) && event && gBias.load()) {
    uintptr_t bias = gBias.load(std::memory_order_relaxed);
    void* store = *reinterpret_cast<void**>(static_cast<char*>(const_cast<void*>(
                    event)) + 8);
    void* vm = *reinterpret_cast<void**>(bias + kGameVm);
    if (store && vm &&
        (*reinterpret_cast<uint8_t*>(static_cast<char*>(vm) + 88) & 1) != 0) {
      const char* productId = productIdOf(event);
      if (productId && productId[0]) {
        using NotifyFn = void (*)(void*, const char*, const char*, int32_t,
                                 int32_t);
        using FireFn = void (*)(void*, const char*);
        reinterpret_cast<NotifyFn>(bias + kNotifyPurchase)(
            store, productId, "", 0, 1);
        reinterpret_cast<FireFn>(bias + kFirePurchaseEvent)(store,
                                                           "IAP_SUCCESS");
        LOGI("Free purchase granted: %s", productId);
        return;
      }
    }
  }
  if (gVerifyPurchaseOrig) {
    reinterpret_cast<void (*)(void*)>(gVerifyPurchaseOrig)(event);
  }
}

void writeIntResult(void* sret, int32_t value) {
  if (!sret) return;
  char* bytes = static_cast<char*>(sret);
  *reinterpret_cast<int32_t*>(bytes) = 1;
  *reinterpret_cast<int32_t*>(bytes + 4) = value;
  *reinterpret_cast<float*>(bytes + 8) = static_cast<float>(value);
  bytes[12] = 0;
}

int32_t statOverride(const char* key, bool* active) {
  Features& f = features();
  *active = false;
  if (!key) return 0;
  int32_t value = -1;
  if (std::strcmp(key, "Coins") == 0 || std::strcmp(key, "SC") == 0 ||
      std::strcmp(key, "StandardCurrency") == 0) {
    value = f.coins.load(std::memory_order_relaxed);
  } else if (std::strcmp(key, "Gems") == 0 || std::strcmp(key, "PC") == 0 ||
             std::strcmp(key, "PremiumCurrency") == 0) {
    value = f.gems.load(std::memory_order_relaxed);
  } else if (std::strcmp(key, "Decals") == 0) {
    value = f.decals.load(std::memory_order_relaxed);
  } else if (std::strcmp(key, "ITEM_AMOUNT") == 0) {
    value = f.itemAmount.load(std::memory_order_relaxed);
  }
  if (value <= 0) return 0;
  *active = true;
  return value;
}

}  // namespace

extern "C" void bbr2ProfileStatHook(void* self, void* arg, void* sret) {
  flushPending();
  if (gProfileStatOrig) {
    callSret2(gProfileStatOrig, self, arg, sret);
  }
  bool active = false;
  const char* key = statKey(arg);
  int32_t value = statOverride(key, &active);
  if (!active) return;
  uintptr_t bias = gBias.load(std::memory_order_acquire);
  if (bias && self) {
    void* context = *reinterpret_cast<void**>(static_cast<char*>(self) + 8);
    void* profile =
        context ? *reinterpret_cast<void**>(static_cast<char*>(context) + 1032)
                : nullptr;
    setProfileStat(bias, profile, key, value);
  }
  writeIntResult(sret, value);
}

extern "C" void bbr2GlobalStatHook(void* self, void* arg, void* sret) {
  flushPending();
  if (gGlobalStatOrig) {
    callSret2(gGlobalStatOrig, self, arg, sret);
  }
  bool active = false;
  const char* key = statKey(arg);
  int32_t value = statOverride(key, &active);
  if (active) writeIntResult(sret, value);
}

extern "C" void bbr2DriverUnlockHook(void* self, void* arg, void* sret) {
  flushPending();
  if (gIsDriverUnlockedOrig) {
    callSret2(gIsDriverUnlockedOrig, self, arg, sret);
  }
  if (features().unlockDrivers.load(std::memory_order_relaxed)) {
    writeIntResult(sret, 1);
  }
}

extern "C" void bbr2VehicleUnlockHook(void* self, void* arg, void* sret) {
  flushPending();
  if (gIsVehicleUnlockedOrig) {
    callSret2(gIsVehicleUnlockedOrig, self, arg, sret);
  }
  if (features().unlockCars.load(std::memory_order_relaxed)) {
    writeIntResult(sret, 1);
  }
}

extern "C" bool bbr2DriverSkinHook(void* self, void* arg, void* key) {
  flushPending();
  if (arg && features().unlockDriverSkins.load(std::memory_order_relaxed)) {
    return true;
  }
  auto original =
      reinterpret_cast<bool (*)(void*, void*, void*)>(gDriverSkinOrig);
  return original ? original(self, arg, key) : false;
}

extern "C" bool bbr2VehicleSkinHook(void* self, void* arg, void* key) {
  flushPending();
  if (arg && features().unlockCarSkins.load(std::memory_order_relaxed)) {
    return true;
  }
  auto original =
      reinterpret_cast<bool (*)(void*, void*, void*)>(gVehicleSkinOrig);
  return original ? original(self, arg, key) : false;
}

void installBbr2Hooks() {
  uintptr_t bias = 0;
  if (!findLoadBias("libmain.so", &bias) || !bias) {
    LOGE("libmain.so base not found; mod stays inactive");
    return;
  }
  gBias.store(bias, std::memory_order_release);
  LOGI("libmain.so base 0x%lx", static_cast<unsigned long>(bias));

  const uintptr_t profileStat = bias + kProfileStat;
  if (matchesPrologue(profileStat, kProfileStatWord0, kProfileStatWord1)) {
    installAddrHook(profileStat,
                    reinterpret_cast<void*>(&bbr2ProfileStatTrampoline),
                    &gProfileStatOrig, "profileStat");
  } else {
    LOGE("profileStat signature mismatch");
  }

  const uintptr_t globalStat = bias + kGlobalStat;
  if (matchesPrologue(globalStat, kGlobalStatWord0, kGlobalStatWord1)) {
    installAddrHook(globalStat,
                    reinterpret_cast<void*>(&bbr2GlobalStatTrampoline),
                    &gGlobalStatOrig, "globalStat");
  } else {
    LOGE("globalStat signature mismatch");
  }

  const uintptr_t verify = bias + kVerifyPurchase;
  if (matchesPrologue(verify, kVerifyPurchaseWord0, kVerifyPurchaseWord1)) {
    installAddrHook(verify, reinterpret_cast<void*>(&hookVerifyPurchase),
                    &gVerifyPurchaseOrig, "verifyPurchase");
  } else {
    LOGE("verifyPurchase signature mismatch");
  }

  const uintptr_t driverUnlock = bias + kIsDriverUnlocked;
  if (matchesPrologue(driverUnlock, kUnlockQueryWord0, kUnlockQueryWord1)) {
    installAddrHook(driverUnlock,
                    reinterpret_cast<void*>(&bbr2DriverUnlockTrampoline),
                    &gIsDriverUnlockedOrig, "isDriverUnlocked");
  } else {
    LOGE("isDriverUnlocked signature mismatch");
  }

  const uintptr_t vehicleUnlock = bias + kIsVehicleUnlocked;
  if (matchesPrologue(vehicleUnlock, kUnlockQueryWord0, kUnlockQueryWord1)) {
    installAddrHook(vehicleUnlock,
                    reinterpret_cast<void*>(&bbr2VehicleUnlockTrampoline),
                    &gIsVehicleUnlockedOrig, "isVehicleUnlocked");
  } else {
    LOGE("isVehicleUnlocked signature mismatch");
  }

  const uintptr_t driverSkin = bias + kDriverSkinUnlocked;
  if (matchesPrologue(driverSkin, kDriverSkinWord0, kDriverSkinWord1)) {
    installAddrHook(driverSkin,
                    reinterpret_cast<void*>(&bbr2DriverSkinHook),
                    &gDriverSkinOrig, "driverSkinUnlocked");
  } else {
    LOGE("driverSkinUnlocked signature mismatch");
  }

  const uintptr_t vehicleSkin = bias + kVehicleSkinUnlocked;
  if (matchesPrologue(vehicleSkin, kVehicleSkinWord0, kVehicleSkinWord1)) {
    installAddrHook(vehicleSkin,
                    reinterpret_cast<void*>(&bbr2VehicleSkinHook),
                    &gVehicleSkinOrig, "vehicleSkinUnlocked");
  } else {
    LOGE("vehicleSkinUnlocked signature mismatch");
  }
  LOGI("BBR2 hooks installed: %d", countHookInstalled());
  gPending.store(true, std::memory_order_release);
}

void syncBbr2Features(jint featureNumber) {
  if (featureNumber == feature_number::kSetXp ||
      featureNumber == feature_number::kSetLevel) {
    gLastProgress.store(featureNumber, std::memory_order_release);
  }
  gPending.store(true, std::memory_order_release);
}
