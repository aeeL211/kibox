#include <cstdint>
#include <cstdio>

#include "clock.h"
#include "hooks.h"
#include "il2cpp_api.h"
#include "log.h"
#include "player_service.h"
#include "room_internal.h"
#include "targets.h"
#include "toast.h"

namespace room {
namespace {

// The host is the room's Photon master client. SetMasterClient asks the server
// to move that role to the local player. OnMasterClientSwitched then runs
// Host__Give on the old host and Host__Self here. The old host is not kicked.
// It becomes an ordinary guest and stays in the room, so nothing depends on its
// CPU, memory, or connection.
//
// "Tutup room" takes that role first, then kicks every other player without
// exception. It waits until the local player is alone in the room. Only then it
// sends the vanilla room-close packet as the new host and runs the game's own
// exit flow. A refused switch stops before any kick, so the room stays intact
// instead of losing its guests.
constexpr double kMasterWait = 5.0;
constexpr double kKickGap = 0.5;
constexpr double kKickTimeout = 10.0;
constexpr double kCloseWait = 0.8;
constexpr double kLeaveWait = 0.6;

void* methodMasterSet = nullptr;
void* methodStatusHost = nullptr;
void* methodRoomClose = nullptr;
void* methodLeaveRoom = nullptr;
Field fieldPhoton = {};
bool takeoverReady = false;
bool disbandReady = false;

enum class RoomPhase {
  Idle,
  Takeover,
  DisbandTakeover,
  DisbandKick,
  DisbandClose,
  DisbandLeave
};
RoomPhase roomPhase = RoomPhase::Idle;
double roomDeadline = 0.0;
double kickNext = 0.0;
int32_t kickCursor = 0;

// Local host status is a plain field read on the game side. The check therefore
// never runs game code that could throw while the room is being torn down.
bool localHostNow(void* multi) {
  auto status =
      reinterpret_cast<bool (*)(void*, void*)>(addressMethod(methodStatusHost));
  return multi && status && status(multi, methodStatusHost);
}

// The game wrapper resolves the key to a photon player and forwards it to
// PhotonNetwork.SetMasterClient. The room's photon object must exist, which the
// caller already checked through the guest list.
bool requestMaster(void* multi, void* own) {
  auto set = reinterpret_cast<void (*)(void*, void*, void*)>(
      addressMethod(methodMasterSet));
  void* photon =
      multi && fieldPhoton.field ? readPtr(multi, fieldPhoton) : nullptr;
  if (!photon || !own || !set) return false;
  set(photon, own, methodMasterSet);
  return true;
}

void roomReset() {
  roomPhase = RoomPhase::Idle;
  roomDeadline = 0.0;
  kickNext = 0.0;
  kickCursor = 0;
}

void roomStop(const char* action, const char* reason, bool success) {
  char message[128];
  snprintf(message, sizeof(message), "%s %s: %s", action,
           success ? "berhasil" : "gagal", reason);
  showToast(message);
  LOGI("%s stopped: %s (%s)", action, reason, success ? "ok" : "failed");
  roomReset();
}

// Room_Close__Send only builds the payload. The receiver compares the sender
// key with Host__Key(). Before the takeover, the local key is replaced with the
// host key for this one send. After the takeover, the local key is already the
// host key.
bool sendRoomClose(void* multi) {
  auto send =
      reinterpret_cast<void (*)(void*, void*)>(addressMethod(methodRoomClose));
  void* pipe = pipeFrom(multi);
  void* key = hostKeyFrom(multi);
  if (!pipe || !send || !key) return false;
  startSpoofKey(key);
  send(pipe, methodRoomClose);
  stopSpoof();
  return true;
}

// The game's own exit flow. Disconnect__Confirm__Yes picks the host or client
// branch. Disconnect__Initiative shows the disconnect panel. The class update
// then calls Disconnect__End -> Disconnect_ -> PhotonNetwork.Disconnect, which
// returns the game to single player. PhotonNetwork.LeaveRoom is not used
// because the game's OnLeftRoom is an empty stub and the UI would stay in the
// room.
bool leaveRoom(void* multi) {
  auto leave =
      reinterpret_cast<void (*)(void*, void*)>(addressMethod(methodLeaveRoom));
  if (!multi || !leave) return false;
  leave(multi, methodLeaveRoom);
  return true;
}

// Kicks one guest per tick and returns how many others are still listed. The
// game pipe only lets one kick through per frame. The cursor therefore rotates
// and every guest gets a turn instead of only the first one. The kick and the
// guest removal packets are sent together, so the local list drops the guest
// even when the target ignores the kick itself. No ban is added: these kicks
// only exist to empty the room before it closes.
int32_t kickOneGuest(void* managerGuest) {
  void* manager = readPtr(managerGuest, fieldManagerGuest);
  void* list = readPtr(manager, fieldGuestManager);
  int32_t count = guestsInRoom(managerGuest);
  if (count <= 0) return 0;
  void* item = readPtr(list, fieldItemGuest);
  char* data = item ? arrayData(item) : nullptr;
  void* multi = readPtr(manager, fieldMultiManager);
  void* own = safePlayerKey(readPtr(manager, fieldPlayerManager));
  if (!data || !multi || !own) return count;

  int32_t others = 0;
  for (int32_t i = 0; i < count; i++) {
    void* guest = *reinterpret_cast<void**>(data + i * sizeof(void*));
    if (!guest) continue;
    void* key = readPtr(guest, guestKeyField);
    if (!sameString(key, own)) others++;
  }
  if (others <= 0) return 0;

  int32_t pick = kickCursor % others;
  kickCursor++;
  int32_t seen = 0;
  for (int32_t i = 0; i < count; i++) {
    void* guest = *reinterpret_cast<void**>(data + i * sizeof(void*));
    if (!guest) continue;
    void* key = readPtr(guest, guestKeyField);
    if (sameString(key, own)) continue;
    if (seen++ != pick) continue;
    if (kickKey(multi, key)) LOGI("Tutup room: kick sent to a guest");
    break;
  }
  return others;
}

}  // namespace

bool findRoomTargets() {
  void* klassMulti = classOf("Net__Multi");
  void* klassPhoton = findClass("Net__Multi__Photon");
  methodMasterSet = findMethod(klassPhoton, "SetMasterClient", 1);
  methodStatusHost = findMethod(klassMulti, "Term__Status__Host", 0);
  methodRoomClose = findMethod(classOf("Net__Multi__Transfer__Pipe"),
                               "Host__Client__Connect__Room_Close__Send", 0);
  methodLeaveRoom = findMethod(klassMulti, "Disconnect__Confirm__Yes", 0);
  bool field = findField(klassMulti, "photon", fieldPhoton);
  bool set = methodMasterSet && addressMethod(methodMasterSet);
  bool host = methodStatusHost && addressMethod(methodStatusHost);
  bool close = methodRoomClose && addressMethod(methodRoomClose);
  bool leave = methodLeaveRoom && addressMethod(methodLeaveRoom);
  takeoverReady = field && set && host;
  disbandReady = takeoverReady && close && leave;
  return takeoverReady;
}

bool roomDisbandReady() { return disbandReady; }

void startTakeover(void* managerGuest, const player::Action& action) {
  if (roomPhase != RoomPhase::Idle) {
    showToast("Ambil alih dibatalkan");
    LOGI("Ambil alih cancelled from the menu");
    roomReset();
    return;
  }
  if (!takeoverReady) {
    showToast("Ambil alih tidak tersedia");
    LOGE("Ambil alih skipped: master switch target not found");
    return;
  }
  if (guestsInRoom(managerGuest) <= 0) {
    showToast("Ambil alih gagal karena room tidak ada");
    LOGE("Ambil alih skipped: room no longer exists");
    return;
  }
  void* manager = readPtr(managerGuest, fieldManagerGuest);
  void* multi = readPtr(manager, fieldMultiManager);
  void* own = safePlayerKey(readPtr(manager, fieldPlayerManager));
  if (!multi || !own) {
    showToast("Ambil alih gagal karena kunci pemain tidak terbaca");
    LOGE("Ambil alih failed: player key unreadable");
    return;
  }
  if (localHostNow(multi)) {
    showToast("Kamu host di room ini");
    LOGI("Ambil alih skipped: the local player is already the host");
    return;
  }
  if (!requestMaster(multi, own)) {
    showToast("Ambil alih gagal karena master client tidak tersedia");
    LOGE("Ambil alih failed: master switch request could not be sent");
    return;
  }
  roomPhase = RoomPhase::Takeover;
  roomDeadline = nowSeconds() + kMasterWait;
  showToast("Ambil alih dimulai. Mod meminta server memindahkan host");
  LOGI("Ambil alih started for %s: master switch requested, old host stays",
       action.name);
}

void startDisband(void* managerGuest) {
  if (roomPhase != RoomPhase::Idle) {
    showToast("Tutup room dibatalkan");
    LOGI("Tutup room cancelled from the menu");
    roomReset();
    return;
  }
  if (!disbandReady) {
    showToast("Tutup room tidak tersedia");
    LOGE("Tutup room skipped: close or leave target not found");
    return;
  }
  if (guestsInRoom(managerGuest) <= 0) {
    showToast("Tutup room gagal karena room tidak ada");
    LOGE("Tutup room skipped: room no longer exists");
    return;
  }
  void* manager = readPtr(managerGuest, fieldManagerGuest);
  void* multi = readPtr(manager, fieldMultiManager);
  if (!multi) {
    showToast("Tutup room gagal karena room tidak terbaca");
    LOGE("Tutup room failed: room state is unavailable");
    return;
  }
  // When this device is already the host, the players are kicked right away.
  if (localHostNow(multi)) {
    roomPhase = RoomPhase::DisbandKick;
    roomDeadline = nowSeconds() + kKickTimeout;
    kickNext = 0.0;
    kickCursor = 0;
    showToast("Tutup room dimulai. Mod menendang semua pemain lain");
    LOGI("Tutup room started: already host, kicking every other player");
    return;
  }
  void* own = safePlayerKey(readPtr(manager, fieldPlayerManager));
  if (!own) {
    showToast("Tutup room gagal karena kunci pemain tidak terbaca");
    LOGE("Tutup room failed: player key unreadable");
    return;
  }
  if (!requestMaster(multi, own)) {
    showToast("Tutup room gagal karena master client tidak tersedia");
    LOGE("Tutup room failed: master switch request could not be sent");
    return;
  }
  roomPhase = RoomPhase::DisbandTakeover;
  roomDeadline = nowSeconds() + kMasterWait;
  showToast("Tutup room dimulai. Mod meminta server memindahkan host");
  LOGI("Tutup room started: master switch requested, kicks wait for host");
}

void tickRoomAction(void* managerGuest) {
  if (roomPhase == RoomPhase::Idle) return;
  double instant = nowSeconds();
  // A takeover needs a live room, but a disband must finish even after the
  // close packet has already emptied the guest list.
  if (roomPhase == RoomPhase::Takeover && guestsInRoom(managerGuest) <= 0) {
    roomStop("Ambil alih", "room sudah bubar", false);
    return;
  }
  void* manager = readPtr(managerGuest, fieldManagerGuest);
  void* multi = readPtr(manager, fieldMultiManager);
  if (!multi) {
    roomStop(roomPhase == RoomPhase::Takeover ? "Ambil alih" : "Tutup room",
             "room tidak terbaca", false);
    return;
  }
  if (roomPhase == RoomPhase::Takeover) {
    if (localHostNow(multi)) {
      showToast("Ambil alih berhasil. Kamu host sekarang");
      LOGI(
          "Ambil alih finished: local player is host, old host stays as guest");
      roomReset();
      return;
    }
    if (instant >= roomDeadline)
      roomStop("Ambil alih", "server menolak ganti host", false);
    return;
  }
  if (roomPhase == RoomPhase::DisbandTakeover) {
    if (localHostNow(multi)) {
      roomPhase = RoomPhase::DisbandKick;
      roomDeadline = instant + kKickTimeout;
      kickNext = 0.0;
      kickCursor = 0;
      showToast("Host sudah diambil alih. Mod menendang semua pemain lain");
      LOGI("Tutup room: host switched, kicking every other player");
      return;
    }
    if (instant >= roomDeadline)
      roomStop("Tutup room", "server menolak ganti host", false);
    return;
  }
  if (roomPhase == RoomPhase::DisbandKick) {
    if (instant < kickNext) return;
    kickNext = instant + kKickGap;
    if (kickOneGuest(managerGuest) <= 0) {
      roomPhase = RoomPhase::DisbandClose;
      roomDeadline = instant + kCloseWait;
      LOGI(
          "Tutup room: local player is alone, close waits for the state to "
          "settle");
      return;
    }
    if (instant >= roomDeadline) {
      showToast("Masih ada pemain tersisa. Mod tetap menutup room");
      LOGI(
          "Tutup room: kick deadline passed, closing with guests still listed");
      roomPhase = RoomPhase::DisbandClose;
      roomDeadline = instant + kCloseWait;
    }
    return;
  }
  if (roomPhase == RoomPhase::DisbandClose) {
    if (instant < roomDeadline) return;
    if (!sendRoomClose(multi)) {
      roomStop("Tutup room", "paket tutup room tidak terkirim", false);
      return;
    }
    roomPhase = RoomPhase::DisbandLeave;
    roomDeadline = instant + kLeaveWait;
    showToast("Semua pemain lain sudah keluar. Mod menutup room");
    LOGI("Tutup room: close packet sent as host, leaving");
    return;
  }
  if (instant < roomDeadline) return;
  if (!leaveRoom(multi)) {
    roomStop("Tutup room", "keluar room tidak tersedia", false);
    return;
  }
  showToast("Tutup room selesai");
  LOGI("Tutup room finished: game exit flow started");
  roomReset();
}

}  // namespace room
