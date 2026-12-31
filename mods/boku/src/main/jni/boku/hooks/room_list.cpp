#include <cstdint>
#include <cstdio>
#include <cstring>

#include "hooks.h"
#include "il2cpp_api.h"
#include "log.h"
#include "player_service.h"
#include "room_internal.h"
#include "toast.h"

namespace room {
namespace {

Field fieldSettingAccount = {};
Field fieldSettingUserName = {};
void* klassSettingAccount = nullptr;
char nameUser[player::kCharacterName] = {};
bool nameUserLoaded = false;
bool nameUserReady = false;

// Manager.account.local.__user.key.user_Name is the same account data the game
// shows on the local profile.
Field fieldManagerAccount = {};
Field fieldAccountLocal = {};
Field fieldLocalUser = {};
Field fieldUserKey = {};
Field fieldUserName = {};

void textFrom(void* text, char* output, size_t size, const char* backup) {
  output[0] = '\0';
  if (text && toUtf8(text, output, size) && output[0]) return;
  snprintf(output, size, "%s", backup);
}

// Menu rows use tabs and newlines as separators, so control characters in a
// player name are replaced with spaces.
void sanitizeName(char* text) {
  for (char* p = text; *p; p++) {
    if (static_cast<unsigned char>(*p) < 0x20) *p = ' ';
  }
}

// The guest name is read from the guest account, the same source as the player
// list in the room. When the name cannot be read, the row falls back to the
// guest key so it stays usable.
void copyName(void* guest, char* output, size_t size, const char* backup) {
  void* account =
      fieldAccountGuest.field ? readPtr(guest, fieldAccountGuest) : nullptr;
  void* name = account && guestNameField.field
                   ? readPtr(account, guestNameField)
                   : nullptr;
  textFrom(name, output, size, backup);
  sanitizeName(output);
}

// A fresh game profile carries the literal default "User_Name". The mod treats
// that value as empty, so the name from Setting/User_Name.txt replaces it.
bool placeholderName(const char* name) {
  return !name || !name[0] || !strcmp(name, "User_Name") ||
         !strcmp(name, "User_Nam") || !strcmp(name, "User Name") ||
         !strcmp(name, "PLAYER");
}

// The file is read once per session and kept, so a missing file does not touch
// the disk on every frame. An edited file takes effect on the next launch.
bool loadUserName() {
  if (!nameUserLoaded) {
    nameUserLoaded = true;
    // A file that still holds the game default is not a replacement, or the
    // write below would keep replacing a placeholder with the same value.
    nameUserReady =
        readUserName(nameUser, sizeof(nameUser)) && !placeholderName(nameUser);
    if (nameUserReady)
      LOGI("Profile name file: %s", nameUser);
    else
      LOGI("Profile name file not used, game name stays");
  }
  return nameUserReady;
}

bool replacePlaceholderName(void* object, const Field& field) {
  if (!object || !field.field) return false;
  void* current = readPtr(object, field);
  char text[player::kCharacterName] = {};
  if (toUtf8(current, text, sizeof(text)) && !placeholderName(text))
    return false;
  void* name = stringFromUtf8(nameUser);
  if (!name) return false;
  setRef(object, field, name);
  return true;
}

// Manager.account.local.__user.key.user_Name is the same account data the game
// shows on the local profile. The name file replaces the game's default, so the
// self row never shows the placeholder.
void copyOwnName(void* manager, char* output, size_t size, const char* backup) {
  void* account = readPtr(manager, fieldManagerAccount);
  void* local = readPtr(account, fieldAccountLocal);
  void* user = readPtr(local, fieldLocalUser);
  void* key = readPtr(user, fieldUserKey);
  void* name = readPtr(key, fieldUserName);
  char raw[player::kCharacterName] = {};
  if (toUtf8(name, raw, sizeof(raw)) && !placeholderName(raw))
    snprintf(output, size, "%s", raw);
  else if (loadUserName())
    snprintf(output, size, "%s", nameUser);
  else
    textFrom(name, output, size, backup);
  sanitizeName(output);
}

}  // namespace

// _Setting.account.user_Name is the value the game copies into the profile, the
// name label, and the saved User_Name.txt. The local account key is what the
// game's player list and the menu self row read. Both follow the name file when
// they still hold the default, so the user's edited name wins.
void applyUserName(void* managerGuest) {
  if (!loadUserName()) return;
  bool applied = false;
  if (klassSettingAccount && fieldSettingAccount.field &&
      fieldSettingUserName.field) {
    void* statics = dataFieldStatic(klassSettingAccount);
    void* account = readPtr(statics, fieldSettingAccount);
    if (replacePlaceholderName(account, fieldSettingUserName)) applied = true;
  }
  void* manager = readPtr(managerGuest, fieldManagerGuest);
  void* account = readPtr(manager, fieldManagerAccount);
  void* local = readPtr(account, fieldAccountLocal);
  void* user = readPtr(local, fieldLocalUser);
  void* key = readPtr(user, fieldUserKey);
  if (replacePlaceholderName(key, fieldUserName)) applied = true;
  if (applied) LOGI("Profile name from User_Name.txt applied: %s", nameUser);
}

// Copy of the player list for the menu, refreshed on the game thread. The list
// shows the host and the local player too, with their role. The menu only
// offers a kick for guests, because kicking either of them ends the room.
void refreshList(void* managerGuest) {
  if (!player::serveList()) return;

  void* manager = readPtr(managerGuest, fieldManagerGuest);
  void* list = readPtr(manager, fieldGuestManager);
  int32_t count = guestsInRoom(managerGuest);

  // Outside a room the guest list is empty, but the local row is still shown.
  // The host key only exists while the room is running, so it stays gated.
  void* multi = readPtr(manager, fieldMultiManager);
  bool room = roomActive(multi, count);
  void* host = room ? hostKeyFrom(multi) : nullptr;
  void* own = localPlayerKey(readPtr(manager, fieldPlayerManager));

  player::Summary fresh[player::kMaxPlayer] = {};
  void* item = readPtr(list, fieldItemGuest);
  char* data = item ? arrayData(item) : nullptr;
  bool listed = false;
  int filled = 0;
  for (int32_t i = 0; data && i < count && filled < player::kMaxPlayer; i++) {
    void* guest = *reinterpret_cast<void**>(data + i * sizeof(void*));
    if (!guest) continue;
    void* key = readPtr(guest, guestKeyField);
    textFrom(key, fresh[filled].key, player::kCharacterKey, "");
    if (!fresh[filled].key[0]) continue;
    copyName(guest, fresh[filled].name, player::kCharacterName,
             fresh[filled].key);
    if (sameString(key, own)) {
      snprintf(fresh[filled].role, sizeof(fresh[filled].role), "kamu");
      listed = true;
    } else if (sameString(key, host)) {
      snprintf(fresh[filled].role, sizeof(fresh[filled].role), "host");
    } else {
      snprintf(fresh[filled].role, sizeof(fresh[filled].role), "tamu");
    }
    fresh[filled].watch =
        static_cast<unsigned char>(guestWatchMask(fresh[filled].key));
    filled++;
  }

  // The game keeps only remote guests in this list. The local player is added
  // here, so a room with only self still shows its row and the row stays
  // visible outside a room.
  if (own && !listed && filled < player::kMaxPlayer) {
    textFrom(own, fresh[filled].key, player::kCharacterKey, "");
    if (fresh[filled].key[0]) {
      copyOwnName(manager, fresh[filled].name, player::kCharacterName,
                  fresh[filled].key);
      snprintf(fresh[filled].role, sizeof(fresh[filled].role), "kamu");
      fresh[filled].watch =
          static_cast<unsigned char>(guestWatchMask(fresh[filled].key));
      filled++;
    }
  }

  player::storeList(fresh, filled);
}

// Manager.account.local.__user.key.user_Name is the local profile name. The
// player list still works with the player key when this chain is unavailable.
bool findFieldAccountName() {
  void* managerClass = fieldClass(fieldManagerGuest);
  if (!findField(managerClass, "account", fieldManagerAccount)) return false;
  if (!findField(fieldClass(fieldManagerAccount), "local", fieldAccountLocal))
    return false;
  if (!findField(fieldClass(fieldAccountLocal), "__user", fieldLocalUser))
    return false;
  if (!findField(fieldClass(fieldLocalUser), "key", fieldUserKey)) return false;
  if (!findField(fieldClass(fieldUserKey), "user_Name", fieldUserName))
    return false;

  // _Setting is duplicated in the metadata; the gameplay one is the class that
  // owns the account object.
  klassSettingAccount = findKlassField("_Setting", "account");
  if (klassSettingAccount &&
      !findField(klassSettingAccount, "account", fieldSettingAccount))
    klassSettingAccount = nullptr;
  if (klassSettingAccount)
    findField(fieldClass(fieldSettingAccount), "user_Name",
              fieldSettingUserName);
  if (klassSettingAccount && fieldSettingUserName.field)
    LOGI("Profile name field ready");
  else
    LOGE(
        "Profile name field not found, only the local key follows the name "
        "file");
  return true;
}

}  // namespace room
