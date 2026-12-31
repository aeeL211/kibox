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

namespace skin {

constexpr int kLimitHash = 1023;
constexpr int kMaskTableHash = kSizeTableHash - 1;
// The model string holds several hundred separated fields. This limit only
// stops broken lengths from running past the string.
constexpr int32_t kLimitCharacterModel = 16384;
// The file is read in pieces, so no buffer the size of the model string is
// needed.
constexpr size_t kLimitBytePiece = 1024;
constexpr uint64_t kPrimeHash = 1099511628211ull;

char textPath[kLimitBytePath];

Field fieldGuest = {};
Field fieldDataManager = {};
Field fieldModel = {};
Field fieldNameFile = {};
Field fieldPortraitData = {};
Field guestListField = {};
Field fieldItemGuest = {};
Field guestSizeField = {};
Field guestKeyField = {};
Field fieldModelGuest = {};
Field fieldAccountGuest = {};
Field fieldUserName = {};
Field fieldPortraitAccount = {};
Field fieldPortraitName = {};
bool fieldReady = false;
bool fieldPortraitReady = false;
bool fieldGuestReady = false;
bool fieldPortraitLiveReady = false;
bool portraitNameReady = false;

void* managerLast = nullptr;

uint64_t hashText(const char* text, size_t length, uint64_t initial) {
  uint64_t result = initial;
  for (size_t i = 0; i < length; i++) {
    result ^= static_cast<uint8_t>(text[i]);
    result *= kPrimeHash;
  }
  return result;
}

// Open table indexed by the hash itself, so an existing skin is found without
// scanning a list. A zero hash is moved to one so it is never read as an empty
// slot. The same table layout serves skins and portraits.
int findSlot(const SlotModel* table, uint64_t value) {
  if (!value) value = 1;
  int i = static_cast<int>(value & kMaskTableHash);
  while (table[i].hash != 0) {
    if (table[i].hash == value) return table[i].slot;
    i = (i + 1) & kMaskTableHash;
  }
  return 0;
}

bool recordSlot(SlotModel* table, int& count, uint64_t value, int slot) {
  if (count >= kLimitHash) return false;
  if (!value) value = 1;
  int i = static_cast<int>(value & kMaskTableHash);
  while (table[i].hash != 0 && table[i].hash != value)
    i = (i + 1) & kMaskTableHash;
  if (table[i].hash == value) return true;
  table[i].hash = value;
  table[i].slot = slot;
  count++;
  return true;
}

// The game starts every guest account with the title "PLAYER" until the account
// name packet arrives. A slot must not carry that title.
bool namePlaceholder(const char* name) {
  return !name || !*name || !strcmp(name, "PLAYER");
}

// One UTF-16 unit becomes at most three UTF-8 bytes, and the UTF-8 writer
// leaves four bytes at the end. This size fits the whole string contents.
char* copyText(void* text) {
  int32_t length = lengthString(text);
  if (length <= 0 || length > kLimitCharacterModel) return nullptr;
  size_t size = static_cast<size_t>(length) * 3 + 4;
  auto* result = static_cast<char*>(malloc(size));
  if (!result) return nullptr;
  if (!toUtf8(text, result, size)) {
    free(result);
    return nullptr;
  }
  return result;
}

// The save holders hang off Manager.data. The guest list holder and the save
// holder share that Manager instance. The game's own writers then place their
// files under the real save folder without a path guess.
void* dataManager(void* managerGuest) {
  if (!fieldReady) return nullptr;
  void* manager = readPtr(managerGuest, fieldGuest);
  return readPtr(manager, fieldDataManager);
}

// Hashes the current textPath in pieces, so no buffer the size of the whole
// file is needed. Returns false when the file is missing.
bool readTextPath(uint64_t& value) {
  int fd = open(textPath, O_RDONLY | O_CLOEXEC);
  if (fd < 0) return false;
  char piece[kLimitBytePiece];
  uint64_t hash = kInitialHash;
  bool hasContent = false;
  ssize_t n = 0;
  while ((n = read(fd, piece, sizeof(piece))) > 0) {
    hash = hashText(piece, static_cast<size_t>(n), hash);
    hasContent = true;
  }
  close(fd);
  value = hash;
  return hasContent;
}

}  // namespace skin

namespace {

using namespace skin;

using FnAdd = void (*)(void*, void*, int32_t, int32_t, int32_t, int32_t,
                       int32_t, int32_t, void*, void*, void*, void*, void*,
                       bool, bool, bool, bool, bool, bool, void*);
using FnInitModel = void (*)(void*, void*, void*);
using FnReceive = void (*)(void*, void*, void*, void*);
using FnUserName = void (*)(void*, void*, void*, void*);

// The guest list is built from this single call on both host and client, and
// its Model argument is the full skin string. That model is only kept in memory
// until the player requests it from the menu.
void hookAdd(void* self, void* user, int32_t z, int32_t x, int32_t y,
             int32_t dir, int32_t s, int32_t obj, void* key, void* dollName,
             void* parent, void* model, void* ping, bool build, bool detonate,
             bool saveWorld, bool dollInteract, bool dollMove, bool dollSetting,
             void* method) {
  managerLast = self;
  // The join title is the "PLAYER" placeholder, so the name comes from the
  // account name packet or the guest list instead.
  saveModelGuest(key, model);

  auto original = reinterpret_cast<FnAdd>(target(T_GUEST_ADD).orig);
  if (original)
    original(self, user, z, x, y, dir, s, obj, key, dollName, parent, model,
             ping, build, detonate, saveWorld, dollInteract, dollMove,
             dollSetting, method);
}

// The model can arrive through Init__Model after the guest joins, so the string
// received here is recorded too. The owner name comes from the guest list in
// the save pass, the same as for the join packet.
void hookInitModel(void* own, void* model, void* method) {
  saveModelGuest(readPtr(own, guestKeyField), model);
  auto original =
      reinterpret_cast<FnInitModel>(target(T_GUEST_INIT_MODEL).orig);
  if (original) original(own, model, method);
}

// A guest can change skin while already in the room. This packet carries the
// parsed model object. The mod converts it back with the game's own
// Model__To__Str and stores it in the same cache as the Add hook. The object
// overload of Portrait__Receive does the same for portraits.
void hookModelReceive(void* self, void* user, void* model, void* method) {
  auto original =
      reinterpret_cast<FnReceive>(target(T_MODEL_FULL_RECEIVE).orig);
  if (original) original(self, user, model, method);

  auto toText =
      reinterpret_cast<void* (*)(void*, void*)>(target(T_MODEL_TO_STR).addr);
  if (!model || !toText) return;
  managerLast = self;
  saveModelGuest(user, toText(model, target(T_MODEL_TO_STR).method));
}

void hookPortraitReceive(void* self, void* user, void* portrait, void* method) {
  auto original = reinterpret_cast<FnReceive>(target(T_PORTRAIT_RECEIVE).orig);
  if (original) original(self, user, portrait, method);

  auto toText =
      reinterpret_cast<void* (*)(void*, void*)>(target(T_PORTRAIT_TO_STR).addr);
  if (!portrait || !toText) return;
  managerLast = self;
  recordGuestPortrait(self, user,
                      toText(portrait, target(T_PORTRAIT_TO_STR).method));
}

// The account name packet replaces the join title "PLAYER". A watched change
// waits for this packet, so a slot is never named after the placeholder.
void hookUserName(void* self, void* user, void* name, void* method) {
  auto original = reinterpret_cast<FnUserName>(target(T_GUEST_USER_NAME).orig);
  if (original) original(self, user, name, method);
  managerLast = self;
  recordGuestName(self, user, name);
}

}  // namespace

using namespace skin;

void installSkinHook() {
  void* klassGuest = classOf("Guest__Manager");
  fieldReady = findField(klassGuest, "a", fieldGuest);
  void* managerClass = fieldReady ? fieldClass(fieldGuest) : nullptr;
  fieldReady = fieldReady && findField(managerClass, "data", fieldDataManager);
  void* klassData = fieldReady ? fieldClass(fieldDataManager) : nullptr;
  fieldReady = fieldReady && findField(klassData, "model", fieldModel);
  void* klassModel = fieldReady ? fieldClass(fieldModel) : nullptr;
  fieldReady = fieldReady && findField(klassModel, "_filename", fieldNameFile);
  LOGI("Skin model fields %s",
       fieldReady ? "OK" : "missing, skin copy inactive");

  fieldPortraitReady =
      klassData && findField(klassData, "portrait", fieldPortraitData);
  LOGI("Portrait data field %s",
       fieldPortraitReady ? "OK" : "missing, portrait copy inactive");

  fieldGuestReady = findFieldGuestAlive();
  LOGI("Guest list fields %s",
       fieldGuestReady ? "OK" : "missing, skin copy from cache only");
  LOGI("Live portrait fields %s",
       fieldPortraitLiveReady ? "OK" : "missing, copy from cache only");

  void* klassPortrait =
      fieldPortraitAccount.field ? fieldClass(fieldPortraitAccount) : nullptr;
  if (!klassPortrait && target(T_PORTRAIT_TO_STR).method) {
    Api& api = apiIl2cpp();
    void* type = api.param(target(T_PORTRAIT_TO_STR).method, 0);
    klassPortrait = type ? api.classFromType(type) : nullptr;
  }
  portraitNameReady = findField(klassPortrait, "name_", fieldPortraitName);
  LOGI("Portrait name field %s",
       portraitNameReady ? "OK"
                         : "missing, stored portrait keeps its own title");

  installHook(target(T_GUEST_ADD), reinterpret_cast<void*>(hookAdd));
  installHook(target(T_GUEST_INIT_MODEL),
              reinterpret_cast<void*>(hookInitModel));
  installHook(target(T_MODEL_FULL_RECEIVE),
              reinterpret_cast<void*>(hookModelReceive));
  installHook(target(T_PORTRAIT_RECEIVE),
              reinterpret_cast<void*>(hookPortraitReceive));
  installHook(target(T_GUEST_USER_NAME), reinterpret_cast<void*>(hookUserName));
}
