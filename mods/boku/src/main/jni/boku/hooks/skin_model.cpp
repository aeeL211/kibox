#include <fcntl.h>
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

SlotModel tableHash[kSizeTableHash];
int countHashModel = 0;
int slotNext = 1;
bool slotReady = false;
bool alreadyRecordNotReady = false;

// The model comes from a holder that a half-built save does not own yet, and
// the path builder dereferences it. The mod therefore reports such a save as
// missing.
void* modelData(void* managerGuest) {
  void* model = readPtr(dataManager(managerGuest), fieldModel);
  return readPtr(model, fieldNameFile) ? model : nullptr;
}

// The game's own path for a model slot, so its layout is never guessed here.
bool pathSlot(void* model, int slot) {
  auto call = reinterpret_cast<void* (*)(void*, int32_t, void*)>(
      target(T_DATA_MODEL_PATH).addr);
  return call && toUtf8(call(model, slot, target(T_DATA_MODEL_PATH).method),
                        textPath, sizeof(textPath));
}

bool slotHas(void* model, int slot) {
  return pathSlot(model, slot) && access(textPath, F_OK) == 0;
}

void writeSlot(void* model, int slot, void* text) {
  auto call = reinterpret_cast<void (*)(void*, int32_t, void*, void*)>(
      target(T_DATA_MODEL_WRITE).addr);
  if (call) call(model, slot, text, target(T_DATA_MODEL_WRITE).method);
}

// The game writes the model's own display name the same way, so the slot gets a
// normal Name.txt next to Data.txt.
void writeNameSlot(void* model, int slot, void* text) {
  auto call = reinterpret_cast<void (*)(void*, int32_t, void*, void*)>(
      target(T_DATA_MODEL_NAME).addr);
  if (call) call(model, slot, text, target(T_DATA_MODEL_NAME).method);
}

bool pathNameSlot(void* model, int slot) {
  auto call = reinterpret_cast<void* (*)(void*, int32_t, void*)>(
      target(T_DATA_MODEL_NAME_PATH).addr);
  return call &&
         toUtf8(call(model, slot, target(T_DATA_MODEL_NAME_PATH).method),
                textPath, sizeof(textPath));
}

// A slot can be written before the guest name is known, or carry the game's
// "PLAYER" title. The next pass that has a real name fills either file, while a
// real name is left alone.
bool nameSlotUnnamed(void* model, int slot) {
  if (!pathNameSlot(model, slot)) return true;
  int fd = open(textPath, O_RDONLY | O_CLOEXEC);
  if (fd < 0) return true;
  char text[16];
  ssize_t length = read(fd, text, sizeof(text) - 1);
  close(fd);
  if (length <= 0) return true;
  text[length] = '\0';
  while (length > 0 && (text[length - 1] == '\n' || text[length - 1] == '\r' ||
                        text[length - 1] == ' '))
    text[--length] = '\0';
  return !strcmp(text, "PLAYER");
}

void writeNameMissing(void* model, int slot, const char* name) {
  if (namePlaceholder(name)) return;
  if (!nameSlotUnnamed(model, slot)) return;
  void* nameText = stringFromUtf8(name);
  if (!nameText) return;
  writeNameSlot(model, slot, nameText);
  LOGI("Skin name: slot %d", slot);
}

// Skins from earlier sessions already own their slots. The code therefore reads
// the hash of every Data.txt on disk once, and the next write continues after
// it. The path builder succeeds for every slot number, so the file itself
// decides whether the slot is used. Without this check, the scan runs to the
// cap.
bool readSlot(void* model, int slot) {
  if (!slotHas(model, slot)) return false;
  uint64_t value = 0;
  if (readTextPath(value)) recordSlot(tableHash, countHashModel, value, slot);
  return true;
}

void fillInitialSlot(void* model) {
  int slot = 1;
  while (slot <= kLimitSlot && readSlot(model, slot)) slot++;
  slotNext = slot;
  LOGI("Skin slots: %d stored, next %d", countHashModel, slotNext);
}

// The cursor is only a hint: a slot behind it can be filled by the game, or the
// startup scan can stop at the first gap. Every write therefore checks the file
// again and skips an occupied slot instead of overwriting it.
int freeModelSlot(void* model) {
  while (slotNext <= kLimitSlot && readSlot(model, slotNext)) slotNext++;
  return slotNext;
}

}  // namespace

namespace skin {

// Writes one model string into the first free slot, with the owner's name next
// to it. Both the first copy and a watched change end here.
CopyResult saveModelText(void* managerGuest, const char* name,
                         const char* modelText, int& slot) {
  slot = 0;
  if (!fieldReady || !managerGuest || !modelText || !*modelText)
    return CopyResult::Failed;

  void* model = modelData(managerGuest);
  if (!model) {
    if (!alreadyRecordNotReady) {
      alreadyRecordNotReady = true;
      LOGE("Skin model not ready, skin copy skipped");
    }
    return CopyResult::Failed;
  }

  if (!slotReady) {
    slotReady = true;
    fillInitialSlot(model);
  }

  uint64_t value = hashText(modelText, strlen(modelText));
  int saved = findSlot(tableHash, value);
  if (saved) {
    slot = saved;
    writeNameMissing(model, slot, name);
    return CopyResult::Exists;
  }
  int target = freeModelSlot(model);
  if (target > kLimitSlot) {
    LOGE("Skin slots full, %d skins stored", countHashModel);
    return CopyResult::Failed;
  }

  void* textModel = stringFromUtf8(modelText);
  if (!textModel) {
    LOGE("Failed to build model string for slot %d", target);
    return CopyResult::Failed;
  }
  writeSlot(model, target, textModel);
  if (!slotHas(model, target)) {
    LOGE("Skin write failed: slot %d", target);
    return CopyResult::Failed;
  }

  slot = target;
  slotNext = target + 1;
  recordSlot(tableHash, countHashModel, value, slot);
  LOGI("Guest skin saved: slot %d (%zu bytes)", slot, strlen(modelText));
  writeNameMissing(model, slot, name);
  return CopyResult::Saved;
}

}  // namespace skin

using namespace skin;

CopyResult copyGuestModel(void* managerGuest, const char* key, const char* name,
                          int& slot) {
  slot = 0;
  if (!fieldReady || !managerGuest || !key || !*key) return CopyResult::Failed;

  ModelCopy copied;
  if (!getGuestModel(key, copied) || !copied.text || !*copied.text) {
    free(copied.text);
    copied.text = nullptr;
    if (!guestModelAlive(managerGuest, key, copied) || !copied.text) {
      LOGI("Guest model not found: %s", key);
      return CopyResult::Missing;
    }
    LOGI("Guest model read from live list: %s", key);
  }
  uint64_t value = hashText(copied.text, strlen(copied.text));
  CopyResult result = saveModelText(managerGuest, name, copied.text, slot);
  if (result == CopyResult::Saved || result == CopyResult::Exists)
    markGuestCopied(key, name, false, value);
  return result;
}
