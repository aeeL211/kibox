#pragma once

#include <cstddef>
#include <cstdint>
#include <cstdlib>

#include "hooks.h"
#include "il2cpp_api.h"

// The skin hooks share one guest cache and one save layout, so the fields and
// the small text helpers live in skin.cpp. Model slots, portrait slots, and the
// guest cache each own their state in their own file.
namespace skin {

constexpr int kSizeTableHash = 1024;
constexpr int kLimitSlot = 1000;
constexpr int kLimitPortrait = 500;
constexpr size_t kLimitBytePath = 1024;
constexpr size_t kLimitByteUser = 64;
constexpr size_t kLimitByteName = 64;
constexpr int kMaxGuest = 16;
constexpr double kWatchGap = 1.0;
constexpr int kLimitWatchTry = 30;
constexpr uint64_t kInitialHash = 1469598103934665603ull;

// Hash of a model that already owns a slot, plus its slot number. The next copy
// request can then point at where that skin is already stored.
struct SlotModel {
  uint64_t hash;
  int slot;
};

// Model owned by a single guest, copied from the cache so the entry can be
// replaced after the getter returns.
struct ModelCopy {
  char* text = nullptr;
  ~ModelCopy() { free(text); }
};

extern char textPath[kLimitBytePath];

extern Field fieldGuest;
extern Field fieldDataManager;
extern Field fieldModel;
extern Field fieldNameFile;
extern Field fieldPortraitData;
extern Field guestListField;
extern Field fieldItemGuest;
extern Field guestSizeField;
extern Field guestKeyField;
extern Field fieldModelGuest;
extern Field fieldAccountGuest;
extern Field fieldUserName;
extern Field fieldPortraitAccount;
extern Field fieldPortraitName;
extern bool fieldReady;
extern bool fieldPortraitReady;
extern bool fieldGuestReady;
extern bool fieldPortraitLiveReady;
extern bool portraitNameReady;

// Set by the Add hook. The same manager instance serves every guest, so the
// model and portrait writers can reach the save holders from either hook.
extern void* managerLast;

uint64_t hashText(const char* text, size_t length,
                  uint64_t initial = kInitialHash);
int findSlot(const SlotModel* table, uint64_t value);
bool recordSlot(SlotModel* table, int& count, uint64_t value, int slot);
bool namePlaceholder(const char* name);
char* copyText(void* text);
void* dataManager(void* managerGuest);
bool readTextPath(uint64_t& value);

// skin_model.cpp
CopyResult saveModelText(void* managerGuest, const char* name,
                         const char* modelText, int& slot);

// skin_portrait.cpp
CopyResult savePortraitText(void* managerGuest, const char* name,
                            const char* text, int& slot);

// skin_cache.cpp
bool getGuestModel(const char* key, ModelCopy& result);
bool getGuestPortrait(const char* key, ModelCopy& result);
bool guestNameCached(const char* key, char* result, size_t size);
bool guestNameAlive(void* managerGuest, const char* key, char* result,
                    size_t size);
bool guestDisplayName(void* managerGuest, const char* key, char* result,
                      size_t size);
bool guestWaiting(const char* key, bool portrait);
void clearGuestWaiting(const char* key, bool portrait, uint64_t value);
void markGuestCopied(const char* key, const char* name, bool portrait,
                     uint64_t value);
bool guestModelAlive(void* managerGuest, const char* key, ModelCopy& result);
bool guestPortraitAlive(void* managerGuest, const char* key,
                        ModelCopy& result);
bool findFieldGuestAlive();
void saveModelGuest(void* key, void* model);
void saveWatchedSkin(void* managerGuest, const char* key);
void saveWatchedPortrait(void* managerGuest, const char* key);
void recordGuestName(void* managerGuest, void* user, void* name);

}  // namespace skin
