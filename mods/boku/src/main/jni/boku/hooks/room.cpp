#include <cstdint>
#include <cstdio>
#include <cstring>

#include "feature_flags.h"
#include "hook_manager.h"
#include "hooks.h"
#include "il2cpp_api.h"
#include "log.h"
#include "player_service.h"
#include "room_internal.h"
#include "targets.h"
#include "toast.h"

namespace room {

Field fieldManagerGuest = {};
Field fieldGuestManager = {};
Field fieldMultiManager = {};
Field fieldPlayerManager = {};
Field fieldItemGuest = {};
Field guestSizeField = {};
Field guestKeyField = {};
Field fieldAccountGuest = {};
Field guestNameField = {};
Field fieldTransferMulti = {};
Field fieldPipeTransfer = {};

// Visit needs the guest body and zone from the live guest object. The local
// zone is read from Manager.zone, the same value the game uses to show a zone.
Field fieldGuestPhysics = {};
Field fieldGuestZone = {};
Field fieldManagerZone = {};
Field fieldZoneCurrent = {};

bool visitReady = false;
bool visitZoneReady = false;
void* methodStatusSingle = nullptr;

void* pipeFrom(void* multi) {
  return readPtr(readPtr(multi, fieldTransferMulti), fieldPipeTransfer);
}

void* findMethod(void* klass, const char* name, int argc) {
  if (!klass) return nullptr;
  Api& api = apiIl2cpp();
  void* iterator = nullptr;
  while (void* method = api.methods(klass, &iterator)) {
    if (api.paramCount(method) == argc && !strcmp(api.methodName(method), name))
      return method;
  }
  return nullptr;
}

bool localIsHost(void* manager, void* multi) {
  void* host = multi ? hostKeyFrom(multi) : nullptr;
  void* own =
      manager ? safePlayerKey(readPtr(manager, fieldPlayerManager)) : nullptr;
  return host && own && sameString(host, own);
}

// A room with only the local player has an empty guest list, so the guest count
// cannot answer whether a room exists. The game's own state can. The guest
// count remains the fallback when the status method is not available.
bool roomActive(void* multi, int32_t guests) {
  if (multi && methodStatusSingle) {
    auto single = reinterpret_cast<bool (*)(void*, void*)>(
        addressMethod(methodStatusSingle));
    if (single) return !single(multi, methodStatusSingle);
  }
  return guests > 0;
}

// Number of guests in the live list. Zero means the room does not exist yet.
// The host key and the player key must not be read from the game in that state.
// Both getters throw NullReferenceException while the room is not formed, and
// an exception escaping a hook kills the process.
int32_t guestsInManager(void* manager) {
  void* list = readPtr(manager, fieldGuestManager);
  void* item = readPtr(list, fieldItemGuest);
  int32_t count = item ? readInt(list, guestSizeField) : 0;
  int32_t capacity = item ? lengthArray(item) : 0;
  return count > 0 && count <= capacity ? count : 0;
}

int32_t guestsInRoom(void* managerGuest) {
  return guestsInManager(readPtr(managerGuest, fieldManagerGuest));
}

void* findGuest(void* managerGuest, const char* textKey) {
  void* manager = readPtr(managerGuest, fieldManagerGuest);
  void* list = readPtr(manager, fieldGuestManager);
  int32_t count = guestsInRoom(managerGuest);
  void* item = readPtr(list, fieldItemGuest);
  char* data = item ? arrayData(item) : nullptr;
  void* key = stringFromUtf8(textKey);
  if (!data || !key) return nullptr;

  for (int32_t i = 0; i < count; i++) {
    void* guest = *reinterpret_cast<void**>(
        data + i * static_cast<size_t>(sizeof(void*)));
    if (guest && sameString(readPtr(guest, guestKeyField), key)) return guest;
  }
  return nullptr;
}

}  // namespace room

namespace {

using room::banAdd;
using room::banWatchAdd;
using room::fieldManagerGuest;
using room::fieldMultiManager;
using room::guestsInRoom;
using room::kickKey;
using room::localIsHost;
using room::startAura;
using room::startDisband;
using room::startFollow;
using room::startTakeover;
using room::startVisit;
using room::stopAuraFromMenu;
using room::stopFollowAction;

void runAction(void* managerGuest, const player::Action& action) {
  char message[player::kCharacterName + 64];
  if (action.type == player::Action::Kind::Kick ||
      action.type == player::Action::Kind::KickPermanent) {
    // A leftover action from a previous room must not send packets: the host
    // key only exists while the room is running.
    if (guestsInRoom(managerGuest) <= 0) {
      LOGE("Menu kick skipped: room no longer exists");
      return;
    }
    bool permanent = action.type == player::Action::Kind::KickPermanent;
    void* manager = readPtr(managerGuest, fieldManagerGuest);
    void* multi = readPtr(manager, fieldMultiManager);
    void* textKey = stringFromUtf8(action.key);
    // Vanilla adds the key to the host's local ban list before the packets.
    // A guest mod user cannot change the real host's list, so this is only
    // done when the local player is the host.
    bool banned = permanent && multi && textKey &&
                  localIsHost(manager, multi) && banAdd(multi, textKey);
    bool sent = multi && kickKey(multi, textKey);
    if (sent) {
      // A guest mod user cannot edit the host list, so the key is watched
      // locally and kicked again every time it enters the room.
      if (permanent) banWatchAdd(action.key);
      snprintf(message, sizeof(message),
               permanent ? "Mod mengirim kick permanen ke %s"
                         : "Mod mengirim kick sementara ke %s",
               action.name);
      LOGI("%s menu: %s%s", permanent ? "Permanent kick" : "Temporary kick",
           action.key, banned ? " (added to ban list)" : "");
    } else {
      snprintf(message, sizeof(message), "Mod gagal mengirim kick ke %s",
               action.name);
      LOGE("Menu kick failed: %s", action.key);
    }
    showToast(message);
    return;
  }

  if (action.type == player::Action::Kind::TakeoverHost) {
    startTakeover(managerGuest, action);
    return;
  }

  if (action.type == player::Action::Kind::DisbandRoom) {
    startDisband(managerGuest);
    return;
  }

  if (action.type == player::Action::Kind::Follow) {
    startFollow(managerGuest, action);
    return;
  }

  if (action.type == player::Action::Kind::StopFollow) {
    stopFollowAction();
    return;
  }

  if (action.type == player::Action::Kind::AuraLight ||
      action.type == player::Action::Kind::AuraHeavy) {
    startAura(managerGuest, action,
              action.type == player::Action::Kind::AuraHeavy);
    return;
  }

  if (action.type == player::Action::Kind::StopAura) {
    stopAuraFromMenu();
    return;
  }

  if (action.type == player::Action::Kind::Visit) {
    startVisit(managerGuest, action);
    return;
  }

  if (action.type == player::Action::Kind::CopyAvatar) {
    int slot = 0;
    CopyResult result =
        copyGuestPortrait(managerGuest, action.key, action.name, slot);
    switch (result) {
      case CopyResult::Saved:
        snprintf(message, sizeof(message), "Potret %s tersimpan di slot %d",
                 action.name, slot);
        break;
      case CopyResult::Exists:
        snprintf(message, sizeof(message), "Potret %s sudah ada di slot %d",
                 action.name, slot);
        break;
      case CopyResult::Missing:
        snprintf(message, sizeof(message),
                 "Potret %s belum tercatat. Coba lagi", action.name);
        break;
      default:
        snprintf(message, sizeof(message), "Gagal menyalin potret %s",
                 action.name);
        break;
    }
    showToast(message);
    return;
  }

  int slot = 0;
  CopyResult result =
      copyGuestModel(managerGuest, action.key, action.name, slot);
  switch (result) {
    case CopyResult::Saved:
      snprintf(message, sizeof(message), "Skin %s tersimpan di slot %d",
               action.name, slot);
      break;
    case CopyResult::Exists:
      snprintf(message, sizeof(message), "Skin %s sudah ada di slot %d",
               action.name, slot);
      break;
    case CopyResult::Missing:
      snprintf(message, sizeof(message), "Skin %s belum tercatat. Coba lagi",
               action.name);
      break;
    default:
      snprintf(message, sizeof(message), "Gagal menyalin skin %s", action.name);
      break;
  }
  showToast(message);
}

// One action per tick. A kick sends two packets, so two kicks in one frame only
// let the first through.
void tickAction(void* managerGuest) {
  player::Action action = {};
  if (!player::takeAction(action)) return;
  runAction(managerGuest, action);
}

// The key sent on join is PhotonNetwork.NickName, set from Unique_Key once at
// startup. Replacing the nickname outside a room gives the next join a key that
// the host ban list does not know. The player can then rejoin a room that
// banned the old key. The mod refuses the request inside a room. The nickname
// is already in use there and a change would desync the session.
void rotatePlayerKey(void* managerGuest) {
  if (!features().refreshPlayerKey.exchange(false)) return;
  if (guestsInRoom(managerGuest) > 0) {
    showToast("Ganti kunci pemain hanya di luar room");
    LOGE("Player key refresh skipped: still in a room");
    return;
  }
  auto makeKey = reinterpret_cast<void* (*)(void*)>(target(T_UNIQUE_KEY).addr);
  auto setNick =
      reinterpret_cast<void (*)(void*, void*)>(target(T_NICK_SET).addr);
  void* key = makeKey ? makeKey(target(T_UNIQUE_KEY).method) : nullptr;
  if (!key || !setNick) {
    showToast("Ganti kunci pemain gagal");
    LOGE("Player key refresh failed: target not available");
    return;
  }
  setNick(key, target(T_NICK_SET).method);
  char text[player::kCharacterKey] = {};
  if (toUtf8(key, text, sizeof(text))) LOGI("Player key refreshed: %s", text);
  showToast("Kunci pemain diperbarui. Masuk room lagi");
}

void hookUpdate(void* own, void* method) {
  auto original =
      reinterpret_cast<void (*)(void*, void*)>(target(T_GUEST_UPDATE).orig);
  if (original) original(own, method);
  // Game calls that leave through the send path skip the matching stop. A
  // leaked spoof then makes every following key lookup answer with the host
  // key.
  stopSpoof();
  room::applyUserName(own);
  room::tickInteraction(own);
  tickAction(own);
  room::tickRoomAction(own);
  room::tickZoneVisit(own);
  room::tickFollow(own);
  room::tickAura(own);
  rotatePlayerKey(own);
  room::enforceBans(own);
  room::refreshBans(own);
  room::refreshList(own);
  flushSkinWatch(own);
}

// The Room section and the kick button use the guest list fields. The fields
// stay separate from the chat fields, so a change in one does not disable the
// other.
bool findFieldMenu() {
  if (!findField(classOf("Guest__Manager"), "a", room::fieldManagerGuest))
    return false;
  void* managerClass = fieldClass(room::fieldManagerGuest);
  if (!findField(managerClass, "guests", room::fieldGuestManager) ||
      !findField(managerClass, "multi", room::fieldMultiManager) ||
      !findField(managerClass, "player", room::fieldPlayerManager))
    return false;

  void* klassList = fieldClass(room::fieldGuestManager);
  if (!findField(klassList, "_items", room::fieldItemGuest) ||
      !findField(klassList, "_size", room::guestSizeField))
    return false;
  void* klassGuest = fieldElementClass(room::fieldItemGuest);
  if (!findField(klassGuest, "key", room::guestKeyField)) return false;
  // The name is only used by the player list in the menu. Without this field
  // the list still works with the guest key as its label.
  if (findField(klassGuest, "account", room::fieldAccountGuest) &&
      findField(fieldClass(room::fieldAccountGuest), "user_Name",
                room::guestNameField))
    LOGI("Guest name field ready");
  else
    LOGE("Guest name field not found, using the guest key");
  if (!findField(fieldClass(room::fieldMultiManager), "transfer",
                 room::fieldTransferMulti))
    return false;
  if (!findField(fieldClass(room::fieldTransferMulti), "pipe",
                 room::fieldPipeTransfer))
    return false;
  return true;
}

// The guest list is empty in a room with only the local player. The game's own
// status answers whether a room exists, so the self row does not depend on the
// aura setup.
bool findRoomPresence() {
  room::methodStatusSingle =
      room::findMethod(classOf("Net__Multi"), "Term__Status__Single", 0);
  return room::methodStatusSingle && addressMethod(room::methodStatusSingle);
}

}  // namespace

void installRoomHook() {
  bool ready = findFieldMenu() && target(T_GUEST_UPDATE).addr &&
               target(T_KICK_SEND).addr && target(T_HOST_KEY).addr &&
               target(T_PLAYER_KEY).orig;
  player::setReady(ready);
  if (!ready) {
    LOGE("Player list field not found; Room section inactive");
    return;
  }
  LOGI("Player list field ready");
  if (findRoomPresence())
    LOGI("Room presence ready");
  else
    LOGE("Room presence not found; the list only shows guests");
  room::banReady = room::findFieldBan();
  if (room::banReady)
    LOGI("Kick ban list ready");
  else
    LOGE(
        "Kick ban list not found; host clear inactive, watch list still works");
  if (room::findRoomTargets())
    LOGI("Room actions ready: ambil alih, tutup room %s",
         room::roomDisbandReady() ? "ready" : "off");
  else
    LOGE("Room action targets not found; ambil alih and tutup room inactive");
  if (target(T_UNIQUE_KEY).addr && target(T_NICK_SET).addr)
    LOGI("Player key refresh ready");
  else
    LOGE("Player key refresh targets not found");
  room::visitReady = room::findFieldVisit();
  if (room::visitReady)
    LOGI("Visit field ready");
  else
    LOGE("Visit fields not found; Kunjungi pemain inactive");
  room::visitZoneReady = room::visitReady && room::findFieldVisitZone();
  if (room::visitZoneReady)
    LOGI("Visit zone field ready");
  else
    LOGE("Visit zone fields not found; cross-zone visit inactive");
  if (room::findFieldInteraction())
    LOGI("Guest interaction fields ready");
  else
    LOGE("Guest interaction fields not found; forced interactions inactive");
  if (room::findFieldAccountName())
    LOGI("Local account name ready");
  else
    LOGE("Local account name not found, self row uses the player key");
  room::installAuraHooks();
  // One guest update hook drives the action queue and the list copy, so there
  // is only one hook for the whole section.
  installHook(target(T_GUEST_UPDATE), reinterpret_cast<void*>(hookUpdate));
}
