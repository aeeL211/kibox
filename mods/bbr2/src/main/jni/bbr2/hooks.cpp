#include "hooks.h"

#include <elf.h>
#include <link.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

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
constexpr uintptr_t kStartPurchase = 0x7be88c;
constexpr uintptr_t kVerifyPurchase = 0x7c0514;
constexpr uintptr_t kIsDriverUnlocked = 0x6c99a4;
constexpr uintptr_t kIsVehicleUnlocked = 0x6c9e64;
constexpr uintptr_t kDriverSkinUnlocked = 0x6dbd74;
constexpr uintptr_t kVehicleSkinUnlocked = 0x6dbcd0;
constexpr uintptr_t kAdsPossible = 0x7c50c0;
constexpr uintptr_t kAdsPreload = 0x7c5278;
constexpr uintptr_t kAdsShow = 0x7c5460;
constexpr uintptr_t kAdPreloadFinished = 0x6b23c8;
constexpr uintptr_t kAdEvent = 0x6b2450;
constexpr uintptr_t kFindStoreItem = 0x6b56ac;
constexpr uintptr_t kNotifyPurchase = 0x6b5aa8;
constexpr uintptr_t kFirePurchaseEvent = 0x6b655c;
constexpr uintptr_t kDictLookup = 0x8cfa50;
constexpr uintptr_t kDictSlot = 0x8cff94;
constexpr uintptr_t kSlotSetInt = 0x8d0834;
constexpr uintptr_t kGlobalContext = 0xe84fe8;
constexpr uintptr_t kActiveProfile = 0xe84ff0;
constexpr uintptr_t kDecorationObject = 0xe85000;
constexpr uintptr_t kGameVm = 0xe88c00;
constexpr uintptr_t kGlobalItems = 0xe85548;
constexpr uintptr_t kCurrencyMask = 0xe85528;
constexpr uintptr_t kPublishStats = 0x7c623c;
constexpr uintptr_t kGenerateToolboxRewards = 0x79f7d8;
constexpr uintptr_t kToolboxStarName = 0x1cda80;
constexpr uintptr_t kOwnedMapInsertDecal = 0x6db9b0;
constexpr uintptr_t kOwnedMapErase = 0x6df030;
constexpr uintptr_t kDecalQuantityGet = 0x6c1428;
constexpr uintptr_t kDecalQuantityAdd = 0x6c120c;
constexpr uintptr_t kStringCtor = 0x487b30;
constexpr uintptr_t kOperatorDelete = 0xd8c700;

constexpr uint32_t kProfileStatWord0 = 0xa9be7bfdu;
constexpr uint32_t kProfileStatWord1 = 0xf9000bf3u;
constexpr uint32_t kGlobalStatWord0 = 0xa9be7bfdu;
constexpr uint32_t kGlobalStatWord1 = 0xa9014ff4u;
constexpr uint32_t kStartPurchaseWord0 = 0xa9be7bfdu;
constexpr uint32_t kStartPurchaseWord1 = 0xa9014ff4u;
constexpr uint32_t kVerifyPurchaseWord0 = 0xd10243ffu;
constexpr uint32_t kVerifyPurchaseWord1 = 0xa9067bfdu;
constexpr uint32_t kUnlockQueryWord0 = 0xa9be7bfdu;
constexpr uint32_t kUnlockQueryWord1 = 0xf9000bf3u;
constexpr uint32_t kDriverSkinWord0 = 0xb4000301u;
constexpr uint32_t kDriverSkinWord1 = 0xa9bf7bfdu;
constexpr uint32_t kVehicleSkinWord0 = 0xb40002a1u;
constexpr uint32_t kVehicleSkinWord1 = 0xa9be7bfdu;
constexpr uint32_t kAdsPossibleWord0 = 0xa9be7bfdu;
constexpr uint32_t kAdsPossibleWord1 = 0xa9014ff4u;
constexpr uint32_t kAdsPreloadWord0 = 0xd10183ffu;
constexpr uint32_t kAdsPreloadWord1 = 0xa9027bfdu;
constexpr uint32_t kAdsShowWord0 = 0xd101c3ffu;
constexpr uint32_t kAdsShowWord1 = 0xa9037bfdu;
constexpr uint32_t kPublishStatsWord0 = 0xfc1b0fe8u;
constexpr uint32_t kPublishStatsWord1 = 0xa9017bfdu;
constexpr uint32_t kGenerateToolboxRewardsWord0 = 0xd10503ffu;
constexpr uint32_t kGenerateToolboxRewardsWord1 = 0x6d0d23e9u;

std::atomic<uintptr_t> gBias{0};
std::atomic<bool> gPending{false};
std::atomic<int32_t> gLastProgress{0};
void* gCurrencyProfile = nullptr;
int32_t gAppliedCoins = -1;
int32_t gAppliedGems = -1;

uint32_t gUnlockMask = 0;
std::vector<uint8_t*> gOwnedFlags;
std::vector<std::string> gOwnedDecalNames;

void* gProfileStatOrig = nullptr;
void* gGlobalStatOrig = nullptr;
void* gStartPurchaseOrig = nullptr;
void* gVerifyPurchaseOrig = nullptr;
void* gIsDriverUnlockedOrig = nullptr;
void* gIsVehicleUnlockedOrig = nullptr;
void* gDriverSkinOrig = nullptr;
void* gVehicleSkinOrig = nullptr;
void* gAdsPossibleOrig = nullptr;
void* gAdsPreloadOrig = nullptr;
void* gAdsShowOrig = nullptr;
void* gPublishStatsOrig = nullptr;
void* gGenerateToolboxRewardsOrig = nullptr;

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

const char* stringAt(const void* base, uintptr_t offset);

void* activeProfile(uintptr_t bias) {
  void* profile = *reinterpret_cast<void**>(bias + kActiveProfile);
  if (profile) return profile;
  void* context = *reinterpret_cast<void**>(bias + kGlobalContext);
  if (!context) return nullptr;
  return *reinterpret_cast<void**>(static_cast<char*>(context) + 1032);
}

void setGlobalStatIfPresent(uintptr_t bias, const char* key, int32_t value) {
  void* vm = *reinterpret_cast<void**>(bias + kGameVm);
  if (!vm) return;
  void* globals = static_cast<char*>(vm) + 0x38;
  if (*reinterpret_cast<int32_t*>(globals) != 6) return;
  using SlotFn = void* (*)(void*, const char*);
  void* stats = reinterpret_cast<SlotFn>(bias + kDictLookup)(globals, "Stats");
  if (!stats || *reinterpret_cast<int32_t*>(stats) != 6) return;
  void* slot = reinterpret_cast<SlotFn>(bias + kDictLookup)(stats, key);
  if (!slot) return;
  int32_t type = *reinterpret_cast<int32_t*>(slot);
  if (type != 1 && type != 2 && type != 7) return;
  using SetIntFn = void (*)(void*, int32_t);
  reinterpret_cast<SetIntFn>(bias + kSlotSetInt)(slot, value);
}

void writeCurrencyField(char* profile, uintptr_t offset, uint32_t mask,
                        int32_t value) {
  if (value < 0) value = 0;
  uint32_t* fields = reinterpret_cast<uint32_t*>(profile + offset);
  fields[0] = static_cast<uint32_t>(value) ^ mask;
  fields[1] = mask;
  fields[2] = mask;
  fields[3] = mask;
}

// The engine HUD sync adds the global Game.<currency> counters to profile
// Initial, so a rewrite of Initial must clear those counters too.
void resetGlobalCurrencyCounters(uintptr_t bias, const char* currency) {
  void* vm = *reinterpret_cast<void**>(bias + kGameVm);
  if (!vm) return;
  void* globals = static_cast<char*>(vm) + 0x38;
  if (*reinterpret_cast<int32_t*>(globals) != 6) return;
  void* game = dictSlot(bias, globals, "Game");
  if (!game || *reinterpret_cast<int32_t*>(game) != 6) return;
  void* ledger = dictSlot(bias, game, currency);
  if (!ledger || *reinterpret_cast<int32_t*>(ledger) != 6) return;
  using SlotFn = void* (*)(void*, const char*);
  auto lookup = reinterpret_cast<SlotFn>(bias + kDictLookup);
  static const char* const keys[] = {"Earned", "Purchased", "Spent"};
  using SetIntFn = void (*)(void*, int32_t);
  for (const char* key : keys) {
    void* slot = lookup(ledger, key);
    if (!slot) continue;
    int32_t type = *reinterpret_cast<int32_t*>(slot);
    if (type != 1 && type != 2 && type != 7) continue;
    reinterpret_cast<SetIntFn>(bias + kSlotSetInt)(slot, 0);
  }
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
  if (useXp) {
    int32_t total = xp > 0 ? xp : 0;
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
  } else {
    int32_t requested = level > 0 ? level : 0;
    // The menu number is the visible level, one-based like the game UI.
    int32_t zeroBased = requested > 0 ? requested - 1 : 0;
    if (zeroBased > maxIndex) zeroBased = maxIndex;
    index = static_cast<int>(zeroBased);
  }
  *reinterpret_cast<int32_t*>(static_cast<char*>(profile) + 1132) = index;
  *reinterpret_cast<int32_t*>(static_cast<char*>(profile) + 1128) = current;
  setProfileStat(bias, profile, "XP", current);
  setProfileStat(bias, profile, "Level", index + 1);
  setGlobalStatIfPresent(bias, "XP", current);
  setGlobalStatIfPresent(bias, "Level", index + 1);
}

void applyPowerUpItems(char* profile, int32_t amount) {
  constexpr uintptr_t kPowerUpListHead = 0x4c8;
  constexpr uintptr_t kPowerUpItemCount = 0x5c;
  constexpr int kMaxPowerUpNodes = 4096;
  char* node = *reinterpret_cast<char**>(profile + kPowerUpListHead);
  for (int i = 0; node && i < kMaxPowerUpNodes; i++) {
    *reinterpret_cast<int32_t*>(node + kPowerUpItemCount) = amount;
    node = *reinterpret_cast<char**>(node);
  }
}

void applyPowerUpLevels(char* profile, int32_t level) {
  constexpr uintptr_t kPowerUpListHead = 0x4c8;
  constexpr uintptr_t kPowerUpLevel = 0x58;
  constexpr int kMaxPowerUpNodes = 4096;
  char* node = *reinterpret_cast<char**>(profile + kPowerUpListHead);
  for (int i = 0; node && i < kMaxPowerUpNodes; i++) {
    int32_t* current = reinterpret_cast<int32_t*>(node + kPowerUpLevel);
    if (*current < level) *current = level;
    node = *reinterpret_cast<char**>(node);
  }
}

void applyDecalQuantities(uintptr_t bias, int32_t target);

void applyProfile(uintptr_t bias, void* profile, bool rewriteCurrency) {
  if (!profile) return;
  Features& f = features();
  uint32_t mask = *reinterpret_cast<const uint32_t*>(bias + kCurrencyMask);
  char* base = static_cast<char*>(profile);
  int32_t coins = f.coins.load(std::memory_order_relaxed);
  int32_t gems = f.gems.load(std::memory_order_relaxed);
  int32_t decals = f.decals.load(std::memory_order_relaxed);
  int32_t powerUpItems = f.powerUpItems.load(std::memory_order_relaxed);
  int32_t maxPowerUpLevel = f.maxPowerUpLevel.load(std::memory_order_relaxed);
  if (profile != gCurrencyProfile) {
    gCurrencyProfile = profile;
    gAppliedCoins = -1;
    gAppliedGems = -1;
  }
  if (coins <= 0) gAppliedCoins = -1;
  if (gems <= 0) gAppliedGems = -1;
  // Only a queued menu change may rewrite the ledger once per target; a
  // publish tick must not overwrite currency earned or purchased afterward.
  if (rewriteCurrency && coins > 0 && gAppliedCoins != coins) {
    writeCurrencyField(base, 1168, mask, coins);
    resetGlobalCurrencyCounters(bias, "StandardCurrency");
    gAppliedCoins = coins;
    setProfileStatIfPresent(bias, profile, "SC", coins);
    setProfileStatIfPresent(bias, profile, "StandardCurrency", coins);
    setProfileStatIfPresent(bias, profile, "Coins", coins);
    setGlobalStatIfPresent(bias, "SC", coins);
    setGlobalStatIfPresent(bias, "StandardCurrency", coins);
    setGlobalStatIfPresent(bias, "Coins", coins);
  }
  if (rewriteCurrency && gems > 0 && gAppliedGems != gems) {
    writeCurrencyField(base, 1192, mask, gems);
    resetGlobalCurrencyCounters(bias, "PremiumCurrency");
    gAppliedGems = gems;
    setProfileStatIfPresent(bias, profile, "PC", gems);
    setProfileStatIfPresent(bias, profile, "PremiumCurrency", gems);
    setProfileStatIfPresent(bias, profile, "Gems", gems);
    setGlobalStatIfPresent(bias, "PC", gems);
    setGlobalStatIfPresent(bias, "PremiumCurrency", gems);
    setGlobalStatIfPresent(bias, "Gems", gems);
  }
  if (decals > 0) {
    setProfileStatIfPresent(bias, profile, "Decals", decals);
    setGlobalStatIfPresent(bias, "Decals", decals);
    applyDecalQuantities(bias, decals);
  }
  if (powerUpItems > 0) applyPowerUpItems(base, powerUpItems);
  if (maxPowerUpLevel > 0) applyPowerUpLevels(base, maxPowerUpLevel);
  applyProgress(bias, profile);
}

void patchOwnedFlag(uint8_t* flag) {
  if (*flag != 0) return;
  *flag = 1;
  if (std::find(gOwnedFlags.begin(), gOwnedFlags.end(), flag) ==
      gOwnedFlags.end()) {
    gOwnedFlags.push_back(flag);
  }
}

template <typename Fn>
void forEachEntity(void* context, uintptr_t beginOffset, uintptr_t endOffset,
                   Fn fn) {
  char* base = static_cast<char*>(context);
  void** begin = *reinterpret_cast<void***>(base + beginOffset);
  void** end = *reinterpret_cast<void***>(base + endOffset);
  if (!begin || !end || end < begin ||
      static_cast<uintptr_t>(end - begin) > 4096) {
    return;
  }
  for (void** it = begin; it != end; it++) {
    uint8_t* item = static_cast<uint8_t*>(*it);
    if (item) fn(item);
  }
}

template <typename Fn>
void forEachSkin(uint8_t* item, uintptr_t stride, Fn fn) {
  char* begin = *reinterpret_cast<char**>(item + 72);
  char* end = *reinterpret_cast<char**>(item + 80);
  if (!begin || !end || end < begin) return;
  uintptr_t bytes = static_cast<uintptr_t>(end - begin);
  if (bytes % stride != 0 || bytes / stride > 4096) return;
  for (char* skin = begin; skin < end; skin += stride) {
    fn(reinterpret_cast<uint8_t*>(skin));
  }
}

void applyDecalQuantities(uintptr_t bias, int32_t target) {
  if (target <= 0) return;
  void* context = *reinterpret_cast<void**>(bias + kGlobalContext);
  void* items = *reinterpret_cast<void**>(bias + kGlobalItems);
  if (!context || !items) return;
  using GetFn = int32_t (*)(void*, const char*);
  using AddFn = void (*)(void*, const char*, int32_t);
  auto getQuantity = reinterpret_cast<GetFn>(bias + kDecalQuantityGet);
  auto addQuantity = reinterpret_cast<AddFn>(bias + kDecalQuantityAdd);
  static constexpr uintptr_t kModItemLists[] = {
      0x2b0,  // colors
      0x310,  // decals
      0x340,  // wheels
      0x370,  // front and rear wheel parts
      0x3a0,  // vehicle mod category
      0x3d0,  // attachments
      0x400,  // horns
      0x430,  // remaining vehicle mod category
  };
  for (uintptr_t offset : kModItemLists) {
    forEachEntity(items, offset, offset + 8, [&](uint8_t* item) {
      const char* name = stringAt(item, 0);
      if (!name || !name[0]) return;
      int32_t current = getQuantity(context, name);
      if (current >= target) return;
      addQuantity(context, name, target - current);
    });
  }
}

using MapInsertFn = bool (*)(void*, const char*);

void patchDecorationList(uintptr_t bias, void* context, char* items,
                         uintptr_t beginOffset, uintptr_t endOffset,
                         int eligibleOffset, uintptr_t insertAddress,
                         std::vector<std::string>& names) {
  void** begin = *reinterpret_cast<void***>(items + beginOffset);
  void** end = *reinterpret_cast<void***>(items + endOffset);
  if (!begin || !end || end < begin ||
      static_cast<uintptr_t>(end - begin) > 4096) {
    return;
  }
  auto insert = reinterpret_cast<MapInsertFn>(bias + insertAddress);
  for (void** it = begin; it != end; it++) {
    char* item = static_cast<char*>(*it);
    if (!item || static_cast<uint8_t>(item[eligibleOffset]) != 1) continue;
    const char* name = stringAt(item, 0);
    if (!name || !name[0]) continue;
    if (insert(context, name)) names.emplace_back(name);
  }
}

void eraseOwnedNames(uintptr_t bias, void* context,
                     std::vector<std::string>& names) {
  if (!context || names.empty()) return;
  using EraseFn = bool (*)(void*, void*);
  using StringCtorFn = void (*)(void*, const char*);
  using DeleteFn = void (*)(void*, uint64_t);
  auto erase = reinterpret_cast<EraseFn>(bias + kOwnedMapErase);
  auto construct = reinterpret_cast<StringCtorFn>(bias + kStringCtor);
  auto release = reinterpret_cast<DeleteFn>(bias + kOperatorDelete);
  void* map = static_cast<char*>(context) + 0x558;
  for (const std::string& name : names) {
    alignas(8) uint8_t text[24] = {};
    construct(text, name.c_str());
    erase(map, text);
    if ((text[0] & 1) != 0) {
      uint64_t capacity = *reinterpret_cast<uint64_t*>(text) & ~uint64_t{1};
      void* pointer = *reinterpret_cast<void**>(text + 16);
      release(pointer, capacity);
    }
  }
  names.clear();
}

void applyDecalOwned(uintptr_t bias) {
  bool active = features().decals.load(std::memory_order_relaxed) > 0;
  if (active) {
    void* deco = *reinterpret_cast<void**>(bias + kDecorationObject);
    void* items = *reinterpret_cast<void**>(bias + kGlobalItems);
    if (!deco || !items) return;
    patchDecorationList(bias, deco, static_cast<char*>(items), 0x310, 0x318,
                        98, kOwnedMapInsertDecal, gOwnedDecalNames);
  } else if (!gOwnedDecalNames.empty()) {
    void* deco = *reinterpret_cast<void**>(bias + kDecorationObject);
    if (deco) {
      eraseOwnedNames(bias, deco, gOwnedDecalNames);
    } else {
      gOwnedDecalNames.clear();
    }
  }
}

void restoreOwnedFlags(void* context) {
  if (gOwnedFlags.empty()) return;
  auto clear = [](uint8_t* flag) {
    if (std::find(gOwnedFlags.begin(), gOwnedFlags.end(), flag) !=
        gOwnedFlags.end()) {
      *flag = 0;
    }
  };
  forEachEntity(context, 0x238, 0x240, [&](uint8_t* item) {
    clear(item + 57);
    forEachSkin(item, 0x58, [&](uint8_t* skin) { clear(skin + 78); });
  });
  forEachEntity(context, 0x180, 0x188, [&](uint8_t* item) {
    clear(item + 57);
    forEachSkin(item, 0x40, [&](uint8_t* skin) { clear(skin + 52); });
  });
  gOwnedFlags.clear();
}

void applyUnlock(uintptr_t bias) {
  Features& f = features();
  uint32_t wanted = 0;
  if (f.unlockDrivers.load(std::memory_order_relaxed)) wanted |= 1u;
  if (f.unlockCars.load(std::memory_order_relaxed)) wanted |= 2u;
  if (f.unlockDriverSkins.load(std::memory_order_relaxed)) wanted |= 4u;
  if (f.unlockCarSkins.load(std::memory_order_relaxed)) wanted |= 8u;
  applyDecalOwned(bias);
  void* context = *reinterpret_cast<void**>(bias + kGlobalContext);
  if (wanted != gUnlockMask) {
    bool hasPatches = !gOwnedFlags.empty();
    if (hasPatches && !context) return;
    if (hasPatches) {
      restoreOwnedFlags(context);
      LOGI("Unlock flags restored");
    }
    gUnlockMask = wanted;
  }
  if (wanted == 0 || !context) return;

  size_t flagCount = gOwnedFlags.size();
  auto patchEntity = [](uint8_t* item) {
    if (item[59] == 0 && item[60] == 0) patchOwnedFlag(item + 57);
  };
  if ((wanted & 1u) != 0) {
    forEachEntity(context, 0x238, 0x240, patchEntity);
  }
  if ((wanted & 2u) != 0) {
    forEachEntity(context, 0x180, 0x188, [](uint8_t* item) {
      patchOwnedFlag(item + 57);
    });
  }
  if ((wanted & 4u) != 0) {
    forEachEntity(context, 0x238, 0x240, [](uint8_t* item) {
      if (item[59] == 1 && item[57] != 1) return;
      forEachSkin(item, 0x58, [](uint8_t* skin) {
        if (skin[77] == 0 && skin[79] == 0) patchOwnedFlag(skin + 78);
      });
    });
  }
  if ((wanted & 8u) != 0) {
    forEachEntity(context, 0x180, 0x188, [](uint8_t* item) {
      if (item[59] == 1 && item[57] != 1) return;
      forEachSkin(item, 0x40, [](uint8_t* skin) {
        if (skin[53] == 0 && skin[55] == 0) patchOwnedFlag(skin + 52);
      });
    });
  }
  if (gOwnedFlags.size() != flagCount) {
    LOGI("Unlock ownership patched: mask=%u flags=%zu", wanted,
         gOwnedFlags.size());
  }
}

void applyActiveStats(uintptr_t bias, bool rewriteCurrency) {
  Features& f = features();
  bool anyStat = f.coins.load(std::memory_order_relaxed) > 0 ||
                 f.gems.load(std::memory_order_relaxed) > 0 ||
                 f.decals.load(std::memory_order_relaxed) > 0 ||
                 f.powerUpItems.load(std::memory_order_relaxed) > 0 ||
                 f.xp.load(std::memory_order_relaxed) > 0 ||
                 f.level.load(std::memory_order_relaxed) > 0;
  if (!anyStat) return;
  // Only the active profile is touched so other save slots stay unchanged.
  void* profile = activeProfile(bias);
  if (profile) applyProfile(bias, profile, rewriteCurrency);
}

// Scripts keep reading profile stats for the HUD, so the getter hooks are the
// game-thread trigger for changes queued by the menu.
void flushPending() {
  if (!gPending.exchange(false, std::memory_order_acq_rel)) return;
  uintptr_t bias = gBias.load(std::memory_order_acquire);
  if (!bias) return;
  applyUnlock(bias);
  applyActiveStats(bias, true);
}

void hookPublishStats(void* self, void* arg1, void* arg2) {
  uintptr_t bias = gBias.load(std::memory_order_acquire);
  if (bias) {
    bool pending =
        gPending.exchange(false, std::memory_order_acq_rel);
    applyUnlock(bias);
    applyActiveStats(bias, pending);
  }
  auto original =
      reinterpret_cast<void (*)(void*, void*, void*)>(gPublishStatsOrig);
  if (original) original(self, arg1, arg2);
}

void hookGenerateToolboxRewards(const char* name, int32_t level, void* out) {
  uintptr_t bias = gBias.load(std::memory_order_acquire);
  if (bias && features().richestChest.load(std::memory_order_relaxed)) {
    name = reinterpret_cast<const char*>(bias + kToolboxStarName);
    level = 0x7fffffff;
  }
  auto original =
      reinterpret_cast<void (*)(const char*, int32_t, void*)>(
          gGenerateToolboxRewardsOrig);
  if (original) original(name, level, out);
}

bool hookAdsPossible(void* self) {
  if (features().disableAds.load(std::memory_order_relaxed)) return false;
  auto original = reinterpret_cast<bool (*)(void*)>(gAdsPossibleOrig);
  return original ? original(self) : false;
}

void hookAdsPreload(void* self, int32_t kind, void* id) {
  if (features().disableAds.load(std::memory_order_relaxed)) {
    if (kind != 0 && kind != 1) return;
    uintptr_t bias = gBias.load(std::memory_order_acquire);
    if (bias) {
      reinterpret_cast<void (*)(void*, bool)>(bias + kAdPreloadFinished)(
          self, false);
    }
    return;
  }
  auto original =
      reinterpret_cast<void (*)(void*, int32_t, void*)>(gAdsPreloadOrig);
  if (original) original(self, kind, id);
}

void hookAdsShow(void* self, int32_t kind, void* id) {
  if (features().disableAds.load(std::memory_order_relaxed)) {
    if (kind != 0 && kind != 1) return;
    uintptr_t bias = gBias.load(std::memory_order_acquire);
    if (bias) {
      // Interstitial completes without showing; rewarded is unavailable.
      int32_t event = kind == 0 ? 3 : 2;
      reinterpret_cast<void (*)(void*, int32_t)>(bias + kAdEvent)(self, event);
    }
    return;
  }
  auto original =
      reinterpret_cast<void (*)(void*, int32_t, void*)>(gAdsShowOrig);
  if (original) original(self, kind, id);
}

const char* stringAt(const void* base, uintptr_t offset) {
  if (!base) return nullptr;
  const auto* bytes = static_cast<const uint8_t*>(base) + offset;
  const char* text = (*bytes & 1) != 0
                         ? *reinterpret_cast<const char* const*>(bytes + 16)
                         : reinterpret_cast<const char*>(bytes + 1);
  return text;
}

void hookVerifyPurchase(void* event) {
  Features& f = features();
  if (f.freeIap.load(std::memory_order_acquire) && event && gBias.load()) {
    uintptr_t bias = gBias.load(std::memory_order_relaxed);
    void* store =
        *reinterpret_cast<void**>(static_cast<char*>(event) + 8);
    if (store) {
      const char* productId = stringAt(event, 16);
      if (productId && productId[0]) {
        using FindItemFn = void* (*)(void*, const char*);
        void* record = reinterpret_cast<FindItemFn>(bias + kFindStoreItem)(
            store, productId);
        const char* item = stringAt(record, 0);
        const char* token = stringAt(event, 88);
        if (item && item[0] && token) {
          using NotifyFn = void (*)(void*, const char*, const char*, int32_t,
                                   int32_t);
          using FireFn = void (*)(void*, const char*);
          reinterpret_cast<NotifyFn>(bias + kNotifyPurchase)(
              store, item, token, 0, 1);
          reinterpret_cast<FireFn>(bias + kFirePurchaseEvent)(store,
                                                             "IAP_SUCCESS");
          LOGI("Free purchase granted: %s", item);
          return;
        }
      }
    }
  }
  if (gVerifyPurchaseOrig) {
    reinterpret_cast<void (*)(void*)>(gVerifyPurchaseOrig)(event);
  }
}

void hookStartPurchase(void* self, void* record) {
  Features& f = features();
  uintptr_t bias = gBias.load(std::memory_order_acquire);
  if (f.freeIap.load(std::memory_order_acquire) && bias && self && record) {
    const char* item = stringAt(record, 0);
    const char* productId = stringAt(record, 24);
    if (item && item[0] && productId && productId[0]) {
      using NotifyFn = void (*)(void*, const char*, const char*, int32_t,
                               int32_t);
      using FireFn = void (*)(void*, const char*);
      reinterpret_cast<NotifyFn>(bias + kNotifyPurchase)(self, item, "", 0, 1);
      reinterpret_cast<FireFn>(bias + kFirePurchaseEvent)(self, "IAP_SUCCESS");
      LOGI("Free purchase granted: %s", item);
      return;
    }
  }
  if (gStartPurchaseOrig) {
    reinterpret_cast<void (*)(void*, void*)>(gStartPurchaseOrig)(self, record);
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
  if (std::strcmp(key, "Decals") == 0) {
    value = f.decals.load(std::memory_order_relaxed);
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

  const uintptr_t startPurchase = bias + kStartPurchase;
  if (matchesPrologue(startPurchase, kStartPurchaseWord0,
                       kStartPurchaseWord1)) {
    installAddrHook(startPurchase,
                    reinterpret_cast<void*>(&hookStartPurchase),
                    &gStartPurchaseOrig, "startPurchase");
  } else {
    LOGE("startPurchase signature mismatch");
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

  const uintptr_t adsPossible = bias + kAdsPossible;
  if (matchesPrologue(adsPossible, kAdsPossibleWord0, kAdsPossibleWord1)) {
    installAddrHook(adsPossible, reinterpret_cast<void*>(&hookAdsPossible),
                    &gAdsPossibleOrig, "adsPossible");
  } else {
    LOGE("adsPossible signature mismatch");
  }

  const uintptr_t adsPreload = bias + kAdsPreload;
  if (matchesPrologue(adsPreload, kAdsPreloadWord0, kAdsPreloadWord1)) {
    installAddrHook(adsPreload, reinterpret_cast<void*>(&hookAdsPreload),
                    &gAdsPreloadOrig, "adsPreload");
  } else {
    LOGE("adsPreload signature mismatch");
  }

  const uintptr_t adsShow = bias + kAdsShow;
  if (matchesPrologue(adsShow, kAdsShowWord0, kAdsShowWord1)) {
    installAddrHook(adsShow, reinterpret_cast<void*>(&hookAdsShow),
                    &gAdsShowOrig, "adsShow");
  } else {
    LOGE("adsShow signature mismatch");
  }

  const uintptr_t publishStats = bias + kPublishStats;
  if (matchesPrologue(publishStats, kPublishStatsWord0, kPublishStatsWord1)) {
    installAddrHook(publishStats, reinterpret_cast<void*>(&hookPublishStats),
                    &gPublishStatsOrig, "publishStats");
  } else {
    LOGE("publishStats signature mismatch");
  }
  const uintptr_t generateToolboxRewards = bias + kGenerateToolboxRewards;
  if (matchesPrologue(generateToolboxRewards, kGenerateToolboxRewardsWord0,
                      kGenerateToolboxRewardsWord1)) {
    installAddrHook(generateToolboxRewards,
                    reinterpret_cast<void*>(&hookGenerateToolboxRewards),
                    &gGenerateToolboxRewardsOrig, "generateToolboxRewards");
  } else {
    LOGE("generateToolboxRewards signature mismatch");
  }
  LOGI("BBR2 hooks installed: %d", countHookInstalled());
  gPending.store(true, std::memory_order_release);
}

void syncBbr2Features(jint featureNumber, jint target) {
  if (target > 0 && (featureNumber == feature_number::kSetXp ||
                     featureNumber == feature_number::kSetLevel)) {
    gLastProgress.store(featureNumber, std::memory_order_release);
  }
  gPending.store(true, std::memory_order_release);
}
