#include <pthread.h>

#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>

#include "clock.h"
#include "hooks.h"
#include "il2cpp_api.h"
#include "log.h"
#include "skin_internal.h"
#include "targets.h"

namespace {

using namespace skin;

// Guest models are kept in memory when they enter the room. The mod writes to a
// slot when the player copies that guest from the menu, then keeps watching the
// guest: a later skin or portrait change is written without another press.
struct ModelGuest {
  char key[kLimitByteUser];
  char name[kLimitByteName];
  char* model;
  char* portrait;
  // Set when the player copies this guest's skin or portrait. The seen hash is
  // the content that was copied, so an identical packet is not saved again.
  bool watchSkin;
  bool watchPortrait;
  uint64_t skinSeen;
  uint64_t portraitSeen;
  // A watched change waits for the account packet that holds the owner name.
  // A save made before that name is known would carry the game's own "PLAYER"
  // title, so the update tick retries it.
  bool skinWaiting;
  bool portraitWaiting;
  int waitTry;
};

ModelGuest guestList[kMaxGuest];
int countGuest = 0;
int guestNext = 0;

// The guest join hook and the guest update hook can run on different threads. A
// lock therefore guards the cache. Readers copy the model and then release the
// lock, so a replaced entry is never read half-written.
pthread_mutex_t guestKey = PTHREAD_MUTEX_INITIALIZER;

void releaseModelGuest(ModelGuest& entry) {
  free(entry.model);
  entry.model = nullptr;
  free(entry.portrait);
  entry.portrait = nullptr;
  entry.key[0] = '\0';
  entry.name[0] = '\0';
  entry.watchSkin = false;
  entry.watchPortrait = false;
  entry.skinSeen = 0;
  entry.portraitSeen = 0;
  entry.skinWaiting = false;
  entry.portraitWaiting = false;
  entry.waitTry = 0;
}

ModelGuest* findGuest(const char* key) {
  for (int i = 0; i < countGuest; i++) {
    if (!strcmp(guestList[i].key, key)) return &guestList[i];
  }
  return nullptr;
}

// Slots are reused from the start when the list is full, so the oldest guest
// can no longer be copied without leaving and joining again.
ModelGuest& slotGuest(const char* key) {
  if (ModelGuest* found = findGuest(key)) return *found;
  int index = countGuest;
  if (countGuest < kMaxGuest) {
    countGuest++;
  } else {
    index = guestNext;
    guestNext = (guestNext + 1) % kMaxGuest;
    releaseModelGuest(guestList[index]);
  }
  snprintf(guestList[index].key, sizeof(guestList[index].key), "%s", key);
  return guestList[index];
}

}  // namespace

namespace skin {

// The account name packet records the display name before a portrait arrives,
// so the cache often already knows whose portrait is being copied.
bool guestNameCached(const char* key, char* result, size_t size) {
  pthread_mutex_lock(&guestKey);
  ModelGuest* found = findGuest(key);
  bool hasName = found && !namePlaceholder(found->name);
  if (hasName) snprintf(result, size, "%s", found->name);
  pthread_mutex_unlock(&guestKey);
  return hasName;
}

// A guest's account object keeps the display name. A guest that was in the room
// before the mod loaded only has the live object, so the mod reads the name
// from there whenever a watched change is saved.
bool guestNameAccount(void* guest, char* result, size_t size) {
  if (!guest || !fieldAccountGuest.field || !fieldUserName.field) return false;
  void* account = readPtr(guest, fieldAccountGuest);
  return account && toUtf8(readPtr(account, fieldUserName), result, size);
}

bool guestNameAlive(void* managerGuest, const char* key, char* result,
                    size_t size) {
  if (!fieldGuestReady || !managerGuest) return false;
  void* manager = readPtr(managerGuest, fieldGuest);
  void* list = readPtr(manager, guestListField);
  void* item = readPtr(list, fieldItemGuest);
  int32_t count = item ? readInt(list, guestSizeField) : 0;
  int32_t capacity = item ? lengthArray(item) : 0;
  if (count <= 0 || count > capacity) return false;

  char* data = arrayData(item);
  char keyText[kLimitByteUser];
  for (int32_t i = 0; i < count; i++) {
    void* guest = *reinterpret_cast<void**>(data + static_cast<size_t>(i) *
                                                       sizeof(void*));
    if (!guest ||
        !toUtf8(readPtr(guest, guestKeyField), keyText, sizeof(keyText)))
      continue;
    if (strcmp(keyText, key)) continue;
    return guestNameAccount(guest, result, size);
  }
  return false;
}

// The name a saved slot must carry. The guest list holds the account name, the
// same source the player list uses, so it is read again every time a watched
// change is saved. A name read here is kept in the cache for the passes that
// run while the guest list is not available.
bool guestDisplayName(void* managerGuest, const char* key, char* result,
                      size_t size) {
  char live[kLimitByteName];
  if (guestNameAlive(managerGuest, key, live, sizeof(live)) &&
      !namePlaceholder(live)) {
    snprintf(result, size, "%s", live);
    pthread_mutex_lock(&guestKey);
    if (ModelGuest* found = findGuest(key))
      snprintf(found->name, sizeof(found->name), "%s", live);
    pthread_mutex_unlock(&guestKey);
    return true;
  }
  return guestNameCached(key, result, size);
}

bool guestWaiting(const char* key, bool portrait) {
  pthread_mutex_lock(&guestKey);
  ModelGuest* found = findGuest(key);
  bool waiting =
      found && (portrait ? found->portraitWaiting : found->skinWaiting);
  pthread_mutex_unlock(&guestKey);
  return waiting;
}

void clearGuestWaiting(const char* key, bool portrait, uint64_t value) {
  pthread_mutex_lock(&guestKey);
  ModelGuest* found = findGuest(key);
  if (found) {
    if (portrait) {
      found->portraitWaiting = false;
      found->portraitSeen = value ? value : 1;
    } else {
      found->skinWaiting = false;
      found->skinSeen = value ? value : 1;
    }
    found->waitTry = 0;
  }
  pthread_mutex_unlock(&guestKey);
}

// Marks a guest whose file the player just copied. The current content hash is
// stored as seen, so only a real change is written later. A copied guest is
// remembered for this game session, the same lifetime as the guest cache.
void markGuestCopied(const char* key, const char* name, bool portrait,
                     uint64_t value) {
  if (!key || !*key) return;
  pthread_mutex_lock(&guestKey);
  ModelGuest& entry = slotGuest(key);
  if (name && *name && !namePlaceholder(name) && strcmp(name, key))
    snprintf(entry.name, sizeof(entry.name), "%s", name);
  if (portrait) {
    entry.watchPortrait = true;
    entry.portraitSeen = value ? value : 1;
    entry.portraitWaiting = false;
  } else {
    entry.watchSkin = true;
    entry.skinSeen = value ? value : 1;
    entry.skinWaiting = false;
  }
  pthread_mutex_unlock(&guestKey);
  LOGI("Watching %s: %s", portrait ? "portrait" : "skin", key);
}

bool getGuestModel(const char* key, ModelCopy& result) {
  pthread_mutex_lock(&guestKey);
  for (int i = 0; i < countGuest; i++) {
    if (strcmp(guestList[i].key, key) || !guestList[i].model) continue;
    result.text = strdup(guestList[i].model);
    break;
  }
  pthread_mutex_unlock(&guestKey);
  return result.text != nullptr;
}

bool getGuestPortrait(const char* key, ModelCopy& result) {
  pthread_mutex_lock(&guestKey);
  for (int i = 0; i < countGuest; i++) {
    if (strcmp(guestList[i].key, key) || !guestList[i].portrait) continue;
    result.text = strdup(guestList[i].portrait);
    break;
  }
  pthread_mutex_unlock(&guestKey);
  return result.text != nullptr;
}

// Writes the watched model under its owner name. The join packet arrives before
// the account, so a save without a name stays waiting and is tried again; the
// game would otherwise title the slot "PLAYER". A model already stored is found
// by its hash, and the name is filled next to the slot that already owns it, so
// one skin never gets two slots.
void saveWatchedSkin(void* managerGuest, const char* key) {
  if (!guestWaiting(key, false)) return;
  char name[kLimitByteName];
  if (!guestDisplayName(managerGuest, key, name, sizeof(name))) return;
  ModelCopy copy;
  if (!getGuestModel(key, copy) || !copy.text) return;
  uint64_t value = hashText(copy.text, strlen(copy.text));
  int slot = 0;
  CopyResult result = saveModelText(managerGuest, name, copy.text, slot);
  if (result == CopyResult::Saved)
    LOGI("Watched skin saved: %s slot %d", key, slot);
  else if (result == CopyResult::Failed) {
    LOGE("Watched skin failed: %s", key);
    return;
  }
  clearGuestWaiting(key, false, value);
}

// Guests already in the room before the mod loaded never pass through the Add
// hook. The model in use can be read from the live list, then converted back to
// a string by the game's own Model__To__Str.
bool guestModelAlive(void* managerGuest, const char* key, ModelCopy& result) {
  if (!fieldGuestReady) return false;
  void* manager = readPtr(managerGuest, fieldGuest);
  void* list = readPtr(manager, guestListField);
  void* item = readPtr(list, fieldItemGuest);
  int32_t count = item ? readInt(list, guestSizeField) : 0;
  int32_t capacity = item ? lengthArray(item) : 0;
  if (count <= 0 || count > capacity) return false;

  auto toText =
      reinterpret_cast<void* (*)(void*, void*)>(target(T_MODEL_TO_STR).addr);
  if (!toText) {
    LOGE(
        "Target _Model.Model__To__Str not found, live guest model unavailable");
    return false;
  }

  char* data = arrayData(item);
  char keyText[kLimitByteUser];
  for (int32_t i = 0; i < count; i++) {
    void* guest = *reinterpret_cast<void**>(data + static_cast<size_t>(i) *
                                                       sizeof(void*));
    if (!guest ||
        !toUtf8(readPtr(guest, guestKeyField), keyText, sizeof(keyText)))
      continue;
    if (strcmp(keyText, key)) continue;
    void* model = readPtr(guest, fieldModelGuest);
    if (!model) return false;
    result.text = copyText(toText(model, target(T_MODEL_TO_STR).method));
    return result.text != nullptr;
  }
  return false;
}

// The same fallback applies to a portrait. The live guest account holds the
// parsed portrait object, so the mod converts it back to the string that the
// writer expects.
bool guestPortraitAlive(void* managerGuest, const char* key,
                        ModelCopy& result) {
  if (!fieldGuestReady || !fieldPortraitLiveReady) return false;
  void* manager = readPtr(managerGuest, fieldGuest);
  void* list = readPtr(manager, guestListField);
  void* item = readPtr(list, fieldItemGuest);
  int32_t count = item ? readInt(list, guestSizeField) : 0;
  int32_t capacity = item ? lengthArray(item) : 0;
  if (count <= 0 || count > capacity) return false;

  auto toText =
      reinterpret_cast<void* (*)(void*, void*)>(target(T_PORTRAIT_TO_STR).addr);
  if (!toText) {
    LOGE(
        "Target _Portrait.Portrait__To__Str not found, live portrait "
        "unavailable");
    return false;
  }

  char* data = arrayData(item);
  char keyText[kLimitByteUser];
  for (int32_t i = 0; i < count; i++) {
    void* guest = *reinterpret_cast<void**>(data + static_cast<size_t>(i) *
                                                       sizeof(void*));
    if (!guest ||
        !toUtf8(readPtr(guest, guestKeyField), keyText, sizeof(keyText)))
      continue;
    if (strcmp(keyText, key)) continue;
    void* account = readPtr(guest, fieldAccountGuest);
    void* portrait = readPtr(account, fieldPortraitAccount);
    if (!portrait) return false;
    result.text = copyText(toText(portrait, target(T_PORTRAIT_TO_STR).method));
    return result.text != nullptr;
  }
  return false;
}

// The live guest list fields are used when the Add cache is empty. The names
// match those used by the Room section, so both point at the same list.
bool findFieldGuestAlive() {
  if (!fieldGuest.field) return false;
  void* managerClass = fieldClass(fieldGuest);
  if (!findField(managerClass, "guests", guestListField)) return false;
  void* klassList = fieldClass(guestListField);
  if (!findField(klassList, "_items", fieldItemGuest) ||
      !findField(klassList, "_size", guestSizeField))
    return false;
  void* klassGuest = fieldElementClass(fieldItemGuest);
  bool found = findField(klassGuest, "key", guestKeyField) &&
               findField(klassGuest, "model", fieldModelGuest);
  if (found) {
    bool account = findField(klassGuest, "account", fieldAccountGuest);
    if (account) {
      findField(fieldClass(fieldAccountGuest), "user_Name", fieldUserName);
      fieldPortraitLiveReady = findField(fieldClass(fieldAccountGuest),
                                         "portrait", fieldPortraitAccount);
    }
  }
  return found;
}

// Guest models are copied into memory, not to disk. The menu decides when that
// skin is first saved; after the copy the guest stays watched, and a changed
// model is written at once. The key is the guest id the player list uses.
void saveModelGuest(void* key, void* model) {
  char keyText[kLimitByteUser];
  if (!key || !model || !toUtf8(key, keyText, sizeof(keyText)) || !keyText[0])
    return;
  char* text = copyText(model);
  if (!text) return;

  uint64_t value = hashText(text, strlen(text));
  bool save = false;
  pthread_mutex_lock(&guestKey);
  ModelGuest& entry = slotGuest(keyText);
  free(entry.model);
  entry.model = text;
  if (entry.watchSkin && entry.skinSeen != value) {
    entry.skinWaiting = true;
    save = true;
  }
  pthread_mutex_unlock(&guestKey);
  LOGI("Guest model recorded: %s (%d characters)", keyText,
       lengthString(model));

  if (save) saveWatchedSkin(managerLast, keyText);
}

// Writes the watched portrait under its owner name. The name is part of the
// stored string, so the save waits for it instead of storing the game's
// "PLAYER" title and writing a second slot when the account arrives. The copy
// button calls savePortraitText directly, so both share one writer.
void saveWatchedPortrait(void* managerGuest, const char* key) {
  if (!guestWaiting(key, true)) return;
  char name[kLimitByteName];
  if (!guestDisplayName(managerGuest, key, name, sizeof(name))) return;
  ModelCopy copy;
  if (!getGuestPortrait(key, copy) || !copy.text) return;
  uint64_t value = hashText(copy.text, strlen(copy.text));
  int slot = 0;
  CopyResult result = savePortraitText(managerGuest, name, copy.text, slot);
  if (result == CopyResult::Failed) {
    LOGE("Watched portrait failed: %s", key);
    return;
  }
  if (result == CopyResult::Saved)
    LOGI("Watched portrait saved: %s slot %d", key, slot);
  clearGuestWaiting(key, true, value);
}

// The account name packet arrives after the join title. It is the authoritative
// owner name, so the cache is updated here and a watched change that had no
// name yet is saved at once instead of waiting for the next update tick.
void recordGuestName(void* managerGuest, void* user, void* name) {
  char keyText[kLimitByteUser];
  char nameText[kLimitByteName];
  if (!managerGuest || !user || !name ||
      !toUtf8(user, keyText, sizeof(keyText)) ||
      !toUtf8(name, nameText, sizeof(nameText)) || namePlaceholder(nameText))
    return;

  pthread_mutex_lock(&guestKey);
  ModelGuest& entry = slotGuest(keyText);
  snprintf(entry.name, sizeof(entry.name), "%s", nameText);
  pthread_mutex_unlock(&guestKey);
  LOGI("Guest name recorded: %s", keyText);

  saveWatchedSkin(managerGuest, keyText);
  saveWatchedPortrait(managerGuest, keyText);
}

}  // namespace skin

using namespace skin;

// Bit 1 means the skin is watched, bit 2 the portrait. The room hook copies
// this into the player list so the menu can mark the card.
int guestWatchMask(const char* key) {
  if (!key || !*key) return 0;
  int mask = 0;
  pthread_mutex_lock(&guestKey);
  if (ModelGuest* found = findGuest(key)) {
    if (found->watchSkin) mask |= 1;
    if (found->watchPortrait) mask |= 2;
  }
  pthread_mutex_unlock(&guestKey);
  return mask;
}

// Called from the account packet hook on the game thread. The portrait string
// stays in the guest cache for the avatar copy. A watched guest is saved at
// once once the owner name is known.
void recordGuestPortrait(void* managerGuest, void* user, void* portrait) {
  char keyText[kLimitByteUser];
  if (!managerGuest || !user || !portrait ||
      !toUtf8(user, keyText, sizeof(keyText)) || !keyText[0])
    return;
  char* text = copyText(portrait);
  if (!text || !*text) {
    free(text);
    return;
  }

  uint64_t value = hashText(text, strlen(text));
  bool save = false;
  pthread_mutex_lock(&guestKey);
  ModelGuest& entry = slotGuest(keyText);
  free(entry.portrait);
  entry.portrait = text;
  if (entry.watchPortrait && entry.portraitSeen != value) {
    entry.portraitWaiting = true;
    save = true;
  }
  pthread_mutex_unlock(&guestKey);
  LOGI("Guest portrait recorded: %s", keyText);

  if (save) saveWatchedPortrait(managerGuest, keyText);
}

// The account packet arrives after the model or portrait packet, so a watched
// change that had no owner name yet is finished here. The guest update hook
// calls this once per frame; a pass each second is enough to catch a slow join.
void flushSkinWatch(void* managerGuest) {
  if (!managerGuest) return;
  static double lastPass = 0;
  double now = nowSeconds();
  if (now - lastPass < kWatchGap) return;
  lastPass = now;

  char keys[kMaxGuest][kLimitByteUser];
  int count = 0;
  pthread_mutex_lock(&guestKey);
  for (int i = 0; i < countGuest; i++) {
    ModelGuest& entry = guestList[i];
    if (!entry.key[0] || (!entry.skinWaiting && !entry.portraitWaiting))
      continue;
    if (++entry.waitTry > kLimitWatchTry) {
      entry.skinWaiting = false;
      entry.portraitWaiting = false;
      LOGE("Watched change dropped, owner name never arrived: %s", entry.key);
      continue;
    }
    snprintf(keys[count++], kLimitByteUser, "%s", entry.key);
  }
  pthread_mutex_unlock(&guestKey);

  for (int i = 0; i < count; i++) {
    saveWatchedSkin(managerGuest, keys[i]);
    saveWatchedPortrait(managerGuest, keys[i]);
  }
}
