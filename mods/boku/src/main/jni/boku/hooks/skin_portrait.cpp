#include <unistd.h>

#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>

#include "hook_manager.h"
#include "hooks.h"
#include "il2cpp_api.h"
#include "log.h"
#include "skin_internal.h"
#include "targets.h"

namespace {

using namespace skin;

SlotModel tablePortrait[kSizeTableHash];
int countHashPortrait = 0;
int portraitNext = 1;
bool portraitSlotReady = false;
bool alreadyPortraitNotReady = false;

// The portrait holder sits next to the model holder on the same save data. The
// game's own path builder and writer then keep the file layout intact.
void* portraitDataHolder(void* managerGuest) {
  if (!fieldPortraitReady) return nullptr;
  return readPtr(dataManager(managerGuest), fieldPortraitData);
}

bool pathPortraitSlot(void* data, int slot) {
  auto call = reinterpret_cast<void* (*)(void*, int32_t, void*)>(
      target(T_DATA_PORTRAIT_PATH).addr);
  return call && toUtf8(call(data, slot, target(T_DATA_PORTRAIT_PATH).method),
                        textPath, sizeof(textPath));
}

bool portraitSlotHas(void* data, int slot) {
  return pathPortraitSlot(data, slot) && access(textPath, F_OK) == 0;
}

void writePortraitSlot(void* data, int slot, void* text) {
  auto call = reinterpret_cast<void (*)(void*, int32_t, void*, void*)>(
      target(T_DATA_PORTRAIT_WRITE).addr);
  if (call) call(data, slot, text, target(T_DATA_PORTRAIT_WRITE).method);
}

bool readPortraitSlot(void* data, int slot) {
  if (!portraitSlotHas(data, slot)) return false;
  uint64_t value = 0;
  if (readTextPath(value))
    recordSlot(tablePortrait, countHashPortrait, value, slot);
  return true;
}

void fillInitialPortraitSlot(void* data) {
  int slot = 1;
  while (slot <= kLimitPortrait && readPortraitSlot(data, slot)) slot++;
  portraitNext = slot;
  LOGI("Portrait slots: %d stored, next %d", countHashPortrait, portraitNext);
}

// Same guard as the model cursor: the game can fill a slot behind the cursor,
// so a write skips any occupied slot instead of replacing it.
int freePortraitSlot(void* data) {
  while (portraitNext <= kLimitPortrait && readPortraitSlot(data, portraitNext))
    portraitNext++;
  return portraitNext;
}

// The portrait string carries the slot title in Portrait_.name_, the same way a
// model string carries its owner. Fill it with the guest name before the game
// writer stores the portrait, so the slot is not left without an owner name.
char* portraitNamed(const char* text, const char* name) {
  if (!text || !*text || !name || !*name || !portraitNameReady) return nullptr;
  auto parse = reinterpret_cast<void* (*)(void*, void*)>(
      target(T_PORTRAIT_FROM_STR).addr);
  auto serialize =
      reinterpret_cast<void* (*)(void*, void*)>(target(T_PORTRAIT_TO_STR).addr);
  if (!parse || !serialize) return nullptr;

  void* source = stringFromUtf8(text);
  if (!source) return nullptr;
  void* portrait = parse(source, target(T_PORTRAIT_FROM_STR).method);
  if (!portrait) return nullptr;
  void* owner = stringFromUtf8(name);
  if (!owner) return nullptr;

  setRef(portrait, fieldPortraitName, owner);
  return copyText(serialize(portrait, target(T_PORTRAIT_TO_STR).method));
}

}  // namespace

namespace skin {

// Writes one portrait string into the first free slot. A portrait already seen
// in this session or on disk is not written again. The owner name is part of
// the stored string. The same portrait copied under another name therefore gets
// its own slot instead of reusing an unnamed one.
CopyResult savePortraitText(void* managerGuest, const char* name,
                            const char* text, int& slot) {
  slot = 0;
  if (!fieldPortraitReady || !managerGuest || !text || !*text)
    return CopyResult::Failed;

  void* data = portraitDataHolder(managerGuest);
  if (!data) {
    if (!alreadyPortraitNotReady) {
      alreadyPortraitNotReady = true;
      LOGE("Portrait data not ready, portrait copy skipped");
    }
    return CopyResult::Failed;
  }

  if (!portraitSlotReady) {
    portraitSlotReady = true;
    fillInitialPortraitSlot(data);
  }

  char* namedText = portraitNamed(text, name);
  const char* storedText = namedText ? namedText : text;
  uint64_t value = hashText(storedText, strlen(storedText));
  int saved = findSlot(tablePortrait, value);
  if (saved) {
    slot = saved;
    free(namedText);
    return CopyResult::Exists;
  }
  int target = freePortraitSlot(data);
  if (target > kLimitPortrait) {
    LOGE("Portrait slots full, %d portraits stored", countHashPortrait);
    free(namedText);
    return CopyResult::Failed;
  }

  void* portraitText = stringFromUtf8(storedText);
  if (!portraitText) {
    LOGE("Failed to build portrait string for slot %d", target);
    free(namedText);
    return CopyResult::Failed;
  }
  writePortraitSlot(data, target, portraitText);
  if (!portraitSlotHas(data, target)) {
    LOGE("Portrait write failed: slot %d", target);
    free(namedText);
    return CopyResult::Failed;
  }

  slot = target;
  portraitNext = target + 1;
  recordSlot(tablePortrait, countHashPortrait, value, slot);
  LOGI("Guest portrait saved: slot %d (%zu bytes)", slot, strlen(storedText));
  free(namedText);
  return CopyResult::Saved;
}

}  // namespace skin

using namespace skin;

CopyResult copyGuestPortrait(void* managerGuest, const char* key,
                             const char* name, int& slot) {
  slot = 0;
  if (!fieldPortraitReady || !managerGuest || !key || !*key)
    return CopyResult::Failed;

  char nameText[kLimitByteName];
  nameText[0] = '\0';
  bool hasName = name && *name;
  if (hasName) snprintf(nameText, sizeof(nameText), "%s", name);
  if (!hasName) hasName = guestNameCached(key, nameText, sizeof(nameText));
  if (!hasName)
    hasName = guestNameAlive(managerGuest, key, nameText, sizeof(nameText));

  ModelCopy copied;
  if (!getGuestPortrait(key, copied) || !copied.text || !*copied.text) {
    free(copied.text);
    copied.text = nullptr;
    if (!guestPortraitAlive(managerGuest, key, copied) || !copied.text) {
      LOGI("Guest portrait not found: %s", key);
      return CopyResult::Missing;
    }
    LOGI("Guest portrait read from live list: %s", key);
  }
  uint64_t value = hashText(copied.text, strlen(copied.text));
  CopyResult result = savePortraitText(
      managerGuest, hasName ? nameText : nullptr, copied.text, slot);
  if (result == CopyResult::Saved || result == CopyResult::Exists)
    markGuestCopied(key, hasName ? nameText : nullptr, true, value);
  return result;
}
