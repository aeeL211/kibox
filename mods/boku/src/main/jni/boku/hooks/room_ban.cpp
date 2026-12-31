#include <cstdint>
#include <cstdio>
#include <cstring>

#include "clock.h"
#include "feature_flags.h"
#include "hooks.h"
#include "il2cpp_api.h"
#include "log.h"
#include "player_service.h"
#include "room_internal.h"
#include "targets.h"
#include "toast.h"

namespace room {
namespace {

using FnKick = void (*)(void*, void*, void*);
using FnClear = void (*)(void*, void*, void*);

Field fieldMultiKey = {};
Field fieldBanneds = {};
void* methodBanAdd = nullptr;
void* methodBanClear = nullptr;

// Guests kicked with the permanent action are remembered here. The game ban
// list only exists on the host. A guest mod user therefore keeps its own list
// and kicks those keys again every time they enter the room. Keys are per
// session: the game makes a new key every start, so a file would go stale.
constexpr int kBanWatchMax = 16;
constexpr double kBanWatchCooldown = 1.5;
char banWatchKey[kBanWatchMax][player::kCharacterKey] = {};
double banWatchTime[kBanWatchMax] = {};
int banWatchCount = 0;

void* banList(void* multi) {
  if (!banReady || !multi) return nullptr;
  return readPtr(readPtr(multi, fieldMultiKey), fieldBanneds);
}

bool banClear(void* multi) {
  void* list = banList(multi);
  auto clear =
      reinterpret_cast<void (*)(void*, void*)>(addressMethod(methodBanClear));
  if (!list || !clear) return false;
  clear(list, methodBanClear);
  return true;
}

// The watch list holds UTF-8 copies because a managed string cannot be kept
// alive without a GC handle. Everything below runs on the game thread, so the
// array needs no lock.
int banWatchFind(const char* key) {
  for (int i = 0; i < banWatchCount; i++) {
    if (!strcmp(banWatchKey[i], key)) return i;
  }
  return -1;
}

int banWatchClear() {
  int removed = banWatchCount;
  banWatchCount = 0;
  return removed;
}

}  // namespace

bool banReady = false;

// The ban list is a List<string> inside Net__Multi._Key. The code resolves the
// class once from the field type. The generic instantiation of Add and Clear is
// then the one that the game itself uses for string keys.
bool findFieldBan() {
  if (!findField(classOf("Net__Multi"), "_key", fieldMultiKey)) return false;
  void* klassKey = fieldClass(fieldMultiKey);
  if (!klassKey || !findField(klassKey, "banneds", fieldBanneds)) return false;
  void* klassList = fieldClass(fieldBanneds);
  methodBanAdd = findMethod(klassList, "Add", 1);
  methodBanClear = findMethod(klassList, "Clear", 0);
  return methodBanAdd && methodBanClear;
}

// Only the host owns this list. A guest mod user can send kick packets, but the
// real host's list stays on the host device.
bool banAdd(void* multi, void* key) {
  void* list = banList(multi);
  auto add = reinterpret_cast<void (*)(void*, void*, void*)>(
      addressMethod(methodBanAdd));
  if (!list || !key || !add) return false;
  add(list, key, methodBanAdd);
  return true;
}

void banWatchAdd(const char* key) {
  if (!key || !key[0] || banWatchFind(key) >= 0) return;
  if (banWatchCount >= kBanWatchMax) {
    LOGE("Kick watch full: %s not remembered", key);
    return;
  }
  snprintf(banWatchKey[banWatchCount], player::kCharacterKey, "%s", key);
  banWatchTime[banWatchCount] = 0;
  banWatchCount++;
  LOGI("Kick watch added: %s", key);
}

// The vanilla kick button sends two packets: the kick makes the guest show a
// notification, and the guest removal drops it from every list. Both carry the
// sender key, so the same spoof makes other clients accept them as host
// packets. A kick that sent only the notification left the guest listed until
// its own client dropped out, which is what made the kick look delayed.
bool kickKey(void* multi, void* key) {
  void* pipe = pipeFrom(multi);
  auto kick = reinterpret_cast<FnKick>(target(T_KICK_SEND).addr);
  auto remove = reinterpret_cast<FnClear>(target(T_GUEST_REMOVE_SEND).addr);
  if (!key || !pipe || !kick) return false;
  startSpoof(multi);
  kick(pipe, key, target(T_KICK_SEND).method);
  if (remove) remove(pipe, key, target(T_GUEST_REMOVE_SEND).method);
  stopSpoof();
  return true;
}

// A permanent kick from a guest device cannot edit the host ban list. The
// watched key is therefore kicked again whenever it appears in the room. The
// cooldown gives the game a moment to drop the guest before the next packet is
// sent.
void enforceBans(void* managerGuest) {
  if (banWatchCount <= 0) return;
  int32_t count = guestsInRoom(managerGuest);
  if (count <= 0) return;
  void* manager = readPtr(managerGuest, fieldManagerGuest);
  void* list = readPtr(manager, fieldGuestManager);
  void* item = readPtr(list, fieldItemGuest);
  char* data = item ? arrayData(item) : nullptr;
  void* multi = readPtr(manager, fieldMultiManager);
  if (!data || !multi) return;
  double now = nowSeconds();
  for (int32_t i = 0; i < count; i++) {
    void* guest = *reinterpret_cast<void**>(data + i * sizeof(void*));
    if (!guest) continue;
    void* key = readPtr(guest, guestKeyField);
    char text[player::kCharacterKey] = {};
    if (!toUtf8(key, text, sizeof(text))) continue;
    int index = banWatchFind(text);
    if (index < 0 || now - banWatchTime[index] < kBanWatchCooldown) continue;
    banWatchTime[index] = now;
    if (kickKey(multi, key)) LOGI("Auto kick watched guest: %s", text);
  }
}

// Clearing the watch list stops the repeat kicks. The game ban list is cleared
// too when the local player is the host. That list also blocks a rejoin, and
// only the host can edit it.
void refreshBans(void* managerGuest) {
  if (!features().refreshKick.exchange(false)) return;
  int removed = banWatchClear();
  void* manager = readPtr(managerGuest, fieldManagerGuest);
  void* multi = readPtr(manager, fieldMultiManager);
  bool hostClear =
      multi && banReady && localIsHost(manager, multi) && banClear(multi);
  char message[80];
  snprintf(message, sizeof(message),
           "Data kick disegarkan. %d kunci dihapus.%s", removed,
           hostClear ? " Ban host ikut dihapus." : "");
  showToast(message);
  LOGI("Kick refresh: %d watch keys cleared, host ban list %s", removed,
       hostClear ? "cleared" : "untouched");
}

}  // namespace room
