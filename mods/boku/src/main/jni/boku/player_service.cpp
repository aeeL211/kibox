#include "player_service.h"

#include <atomic>
#include <cstdio>
#include <cstring>
#include <mutex>

#include "clock.h"

namespace {

constexpr double kDelayAction = 0.25;
constexpr double kDelayList = 0.4;

// The copy lives two seconds after the last read. The menu reads once per
// second, so closing the menu stops the updates without dropping data that is
// still on screen.
constexpr double kPeriodList = 2.0;
constexpr double kPeriodPosition = 2.0;

std::atomic<bool> serviceReady{false};

std::mutex listKey;
player::Summary playerList[player::kMaxPlayer] = {};
int countPlayer = 0;
double nextList = 0.0;
std::atomic<double> listRequested{0.0};
std::atomic<uint32_t> listVersion{0};

std::mutex actionKey;
player::Action queue[player::kLimitAction] = {};
int countQueue = 0;
double nextAction = 0.0;

std::mutex permissionKey;
player::PermissionRow permissionList[player::kMaxPlayer] = {};
int countPermission = 0;
uint32_t permissionVersion = 0;

struct PositionSummary {
  bool has;
  bool hasTile;
  float tileX;
  float tileY;
  float worldX;
  float worldY;
};

std::mutex keyPosition;
PositionSummary positionSummary = {};
std::atomic<double> positionRequested{0.0};

bool enqueue(player::Action::Kind type, const char* key, const char* name,
             int permission = 0, bool allowed = false) {
  bool needKey = type == player::Action::Kind::Kick ||
                 type == player::Action::Kind::KickPermanent ||
                 type == player::Action::Kind::Copy ||
                 type == player::Action::Kind::CopyAvatar ||
                 type == player::Action::Kind::Visit ||
                 type == player::Action::Kind::Follow ||
                 type == player::Action::Kind::AuraLight ||
                 type == player::Action::Kind::AuraHeavy ||
                 type == player::Action::Kind::SpamSlap ||
                 type == player::Action::Kind::FecesRain ||
                 type == player::Action::Kind::SetPermission ||
                 type == player::Action::Kind::RoomDisconnect ||
                 type == player::Action::Kind::RoomDisconnectPermanent;
  if (!serviceReady.load() || (needKey && (!key || !*key)) ||
      (key && std::strlen(key) >= player::kCharacterKey))
    return false;

  std::lock_guard<std::mutex> hold(actionKey);
  bool accepted = countQueue < player::kLimitAction;
  if (accepted) {
    player::Action& action = queue[countQueue++];
    action.type = type;
    std::snprintf(action.key, sizeof(action.key), "%s", key ? key : "");
    std::snprintf(action.name, sizeof(action.name), "%s",
                  name && *name ? name : (key ? key : ""));
    action.permission = permission;
    action.allowed = allowed;
  }
  return accepted;
}

}  // namespace

namespace player {

void setReady(bool ready) { serviceReady.store(ready); }

bool serveList() {
  double now = nowSeconds();
  if (now < nextList || now > listRequested.load()) return false;
  nextList = now + kDelayList;
  return true;
}

void requestList() { listRequested.store(nowSeconds() + kPeriodList); }

uint32_t listRevision() {
  return listVersion.load(std::memory_order_acquire);
}

void storeList(const Summary* data, int count) {
  if (!data || count < 0 || count > kMaxPlayer) return;
  std::lock_guard<std::mutex> hold(listKey);
  // The game thread rebuilds the list every 0.4 s. Bumping the revision only
  // for a real change lets the menu reuse its last text and skip the parse.
  if (count == countPlayer &&
      (count == 0 ||
       std::memcmp(playerList, data,
                   sizeof(Summary) * static_cast<std::size_t>(count)) == 0))
    return;
  std::memcpy(playerList, data,
              sizeof(Summary) * static_cast<std::size_t>(count));
  countPlayer = count;
  listVersion.fetch_add(1, std::memory_order_relaxed);
}

uint32_t copyList(char* output, std::size_t size) {
  if (!output || size == 0) return 0;
  output[0] = '\0';

  Summary copy[kMaxPlayer] = {};
  int count = 0;
  uint32_t version = 0;
  {
    std::lock_guard<std::mutex> hold(listKey);
    count = countPlayer;
    std::memcpy(copy, playerList,
                sizeof(Summary) * static_cast<std::size_t>(count));
    version = listVersion.load(std::memory_order_relaxed);
  }

  std::size_t position = 0;
  char line[256];
  for (int i = 0; i < count; i++) {
    // Format the whole line first, so a line that does not fit is dropped
    // instead of leaving its start in the output.
    int written =
        std::snprintf(line, sizeof(line), "%s%s\t%s\t%s\t%d", i ? "\n" : "",
                      copy[i].name, copy[i].key, copy[i].role, copy[i].watch);
    if (written < 0 || static_cast<std::size_t>(written) >= sizeof(line))
      continue;
    std::size_t length = static_cast<std::size_t>(written);
    if (length >= size - position) break;
    std::memcpy(output + position, line, length);
    position += length;
    output[position] = '\0';
  }
  return version;
}

bool enqueueKick(const char* key, const char* name, bool permanent) {
  return enqueue(permanent ? Action::Kind::KickPermanent : Action::Kind::Kick,
                 key, name);
}

bool enqueueTakeover(const char* name) {
  return enqueue(Action::Kind::TakeoverHost, nullptr, name);
}

bool enqueueDisband() {
  return enqueue(Action::Kind::DisbandRoom, nullptr, "room");
}

bool enqueueCopy(const char* key, const char* name) {
  return enqueue(Action::Kind::Copy, key, name);
}

bool enqueueCopyAvatar(const char* key, const char* name) {
  return enqueue(Action::Kind::CopyAvatar, key, name);
}

bool enqueueVisit(const char* key, const char* name) {
  return enqueue(Action::Kind::Visit, key, name);
}

bool enqueueFollow(const char* key, const char* name) {
  return enqueue(Action::Kind::Follow, key, name);
}

bool enqueueStopFollow() {
  return enqueue(Action::Kind::StopFollow, nullptr, "follow");
}

bool enqueueAura(const char* key, const char* name, bool heavy) {
  return enqueue(heavy ? Action::Kind::AuraHeavy : Action::Kind::AuraLight, key,
                 name);
}

bool enqueueStopAura() {
  return enqueue(Action::Kind::StopAura, nullptr, "aura");
}

bool enqueueStopAuraMode(bool heavy) {
  return enqueue(heavy ? Action::Kind::StopAuraHeavy
                       : Action::Kind::StopAuraLight,
                 nullptr, "aura");
}

bool enqueueSpamSlap(const char* key, const char* name) {
  return enqueue(Action::Kind::SpamSlap, key, name);
}

bool enqueueStopSpamSlap() {
  return enqueue(Action::Kind::StopSpamSlap, nullptr, "slap");
}

bool enqueueFecesRain(const char* key, const char* name) {
  return enqueue(Action::Kind::FecesRain, key, name);
}

bool enqueuePermission(const char* key, const char* name, int permission,
                       bool allowed) {
  if (permission < 0 || permission > 2) return false;
  return enqueue(Action::Kind::SetPermission, key, name, permission, allowed);
}

bool enqueueRoomDisconnect(const char* key, const char* name, bool permanent) {
  return enqueue(permanent ? Action::Kind::RoomDisconnectPermanent
                           : Action::Kind::RoomDisconnect,
                 key, name);
}

bool takeAction(Action& exit) {
  double now = nowSeconds();
  if (now < nextAction) return false;

  bool has = false;
  {
    std::lock_guard<std::mutex> hold(actionKey);
    if (countQueue > 0) {
      exit = queue[0];
      for (int i = 1; i < countQueue; i++) queue[i - 1] = queue[i];
      countQueue--;
      has = true;
    }
  }
  if (!has) return false;

  nextAction = now + kDelayAction;
  return true;
}

bool servePosition() { return nowSeconds() < positionRequested.load(); }

void storePosition(bool hasTile, float tileX, float tileY, float worldX,
                   float worldY) {
  std::lock_guard<std::mutex> hold(keyPosition);
  positionSummary.has = true;
  positionSummary.hasTile = hasTile;
  positionSummary.tileX = hasTile ? tileX : 0.0f;
  positionSummary.tileY = hasTile ? tileY : 0.0f;
  positionSummary.worldX = worldX;
  positionSummary.worldY = worldY;
}

void copyPosition(char* output, std::size_t size) {
  if (!output || size == 0) return;
  output[0] = '\0';
  positionRequested.store(nowSeconds() + kPeriodPosition);

  PositionSummary copy = {};
  {
    std::lock_guard<std::mutex> hold(keyPosition);
    copy = positionSummary;
  }

  if (!copy.has) return;
  if (copy.hasTile) {
    std::snprintf(output, size, "%.2f\t%.2f\t%.1f\t%.1f", copy.tileX,
                  copy.tileY, copy.worldX, copy.worldY);
  } else {
    std::snprintf(output, size, "\t\t%.1f\t%.1f", copy.worldX, copy.worldY);
  }
}

void storePermissionList(const PermissionRow* data, int count) {
  if (!data || count < 0 || count > kMaxPlayer) return;
  std::lock_guard<std::mutex> hold(permissionKey);
  if (count == countPermission &&
      (count == 0 ||
       std::memcmp(permissionList, data,
                   sizeof(PermissionRow) * static_cast<std::size_t>(count)) ==
           0))
    return;
  std::memcpy(permissionList, data,
              sizeof(PermissionRow) * static_cast<std::size_t>(count));
  countPermission = count;
  permissionVersion++;
}

uint32_t copyPermissionList(char* output, std::size_t size) {
  if (!output || size == 0) return 0;
  output[0] = '\0';

  PermissionRow copy[kMaxPlayer] = {};
  int count = 0;
  uint32_t version = 0;
  {
    std::lock_guard<std::mutex> hold(permissionKey);
    count = countPermission;
    std::memcpy(copy, permissionList,
                sizeof(PermissionRow) * static_cast<std::size_t>(count));
    version = permissionVersion;
  }

  std::size_t position = 0;
  char line[96];
  for (int i = 0; i < count; i++) {
    int written = std::snprintf(line, sizeof(line), "%s%s\t%d", i ? "\n" : "",
                                copy[i].key, copy[i].bits);
    if (written < 0 || static_cast<std::size_t>(written) >= sizeof(line))
      continue;
    std::size_t length = static_cast<std::size_t>(written);
    if (length >= size - position) break;
    std::memcpy(output + position, line, length);
    position += length;
    output[position] = '\0';
  }
  return version;
}

}  // namespace player
