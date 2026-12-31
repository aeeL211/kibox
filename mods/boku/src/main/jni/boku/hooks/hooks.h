#pragma once

#include <cstddef>

void installIapHook();
void installMultiplayerHook();
void installChatHook();
void installTextFormatHook();
void installSensitiveHook();
void installTextInputHook();
void installProfileHook();
void installPasswordHook();
void installSkinRangeHook();
void installAboutHook();
void installFoodHook();
void installSkinHook();
void installPrivacyHook();
void installWeaponHook();
void installEffectsHook();
void installKnockbackHook();
void installFecesHook();
void installHandHook();
void installSlotHook();
void installSpoofHook();
void installRoomHook();
void installPlayerHook();
void installWorldHook();

// True when this player manager is the local player. Used by hooks that run for
// every player so a feature never touches a guest body. While the comparison
// fields are not ready the result is true, so a feature never dies silently.
bool isLocalPlayerHook(void* manager);

// Finds the two local player comparison fields. Called before the feature hooks
// are installed, then repeated by installPlayerHook.
void findLocalPlayerFields();

// Called from the player update hook, on the game thread. Handles Teleport and
// No Clip for the local player only.
void onPlayerUpdate(void* manager);

// True while the free camera is active and takes over the local body. Tile
// sends use it to suppress the sender name effect for other players.
bool freeCamEngaged();

// Clears the local player's walk direction and walk keys for the whole player
// update and writes them back after. The body does not take the input meant for
// the camera, while every other button keeps working.
void holdFreeInput(void* manager);
void releaseFreeInput();

// Reads the tile position of any Physics__Manager.Physics object. Used by the
// room hook to find the selected guest's tile before a visit.
bool readPhysicsTile(void* physics, float& x, float& y);

// Parks a teleport request to one guest tile, in tile units. The player update
// hook consumes it on the game thread, the same as a menu teleport.
void requestVisitTile(float tileX, float tileY);

// Follow keeps the free camera on one guest. The room hook owns the guest list,
// so it starts the mode once and feeds the guest tile every guest update.
bool freeCamAvailable();
bool startFollowPlayer();
void stopFollowPlayer(const char* reason);
void updateFollowPlayer(float tileX, float tileY);

// Local background, period, and weather override. Called from the player update
// hook so the game methods run on the game thread, never from the menu thread.
void applyWorldOverride(void* playerManager);

// Applies the room permission switch: writes the local build, destroy, and
// save-world flags, the doll permissions, and every guest interaction setting.
// Called from the player update hook, on the game thread.
void applyRoomPermission(void* playerManager);

// Lets one room action see the game's host answer for the whole call, so the
// action applies locally and broadcasts instead of asking the real host. The
// multiplayer switch gates it; with the switch off the call is unchanged. Only
// the calling thread is affected, and the answer is restored by the destructor.
class HostBorrow {
 public:
  HostBorrow();
  ~HostBorrow();
  HostBorrow(const HostBorrow&) = delete;
  HostBorrow& operator=(const HostBorrow&) = delete;

 private:
  bool active;
};

// Packets only the host receives are sent with the room's host key, and the
// replacement lives for exactly one send call.
void startSpoof(void* multi);
// Same one-send replacement with a sender key the caller already owns.
void startSpoofKey(void* key);
void stopSpoof();
void* hostKeyFrom(void* multi);

// The player's own key, read only after the room has a photon object. Outside a
// room the result is nullptr, because the game getter throws
// NullReferenceException.
void* safePlayerKey(void* player);

// Same key with a fallback to MyBehaviour.Unique_Key when no room exists. The
// self row and the self-target test features use it outside a room; the fallback
// is the same value the game sends as the join key.
void* localPlayerKey(void* player);

// True while the interaction button is held for this player.
bool isActionButtonPressed(void* manager);
void findActionFields();

// Raised by features that keep their item in hand even though the stock call
// would empty the hand slot.
void setHoldHand(bool hold);

// Restores the last held id to the hand after the eating animation hides its
// sprite, so a held food item stays visible.
void refreshHand();

// Result of copying one guest's skin. A slot is only filled for Saved and
// Exists.
enum class CopyResult { Failed, Saved, Exists, Missing };

// Writes a guest model into the first empty slot, along with its owner's name.
// The model comes from the Guest__Manager.Add/Init__Model cache, then from the
// guest's live model when the cache is not filled. The caller only passes the
// key and the guest name. Called on the game thread. A successful copy marks
// the guest, so a later skin change is saved without another press.
CopyResult copyGuestModel(void* managerGuest, const char* key, const char* name,
                          int& slot);

// Writes the cached portrait string of one guest into the first free portrait
// slot, under the owner's name. A successful copy marks the guest, so a later
// portrait change is saved without another press.
CopyResult copyGuestPortrait(void* managerGuest, const char* key,
                             const char* name, int& slot);

// Keeps a guest portrait string from the account packet in the guest cache. A
// watched guest is saved at once once the owner name is known. The account
// packet hook calls this on the game thread.
void recordGuestPortrait(void* managerGuest, void* user, void* portrait);

// Finishes watched changes whose owner name only arrived after the model or
// portrait packet. The guest update hook calls this on its update tick, at most
// once a second.
void flushSkinWatch(void* managerGuest);

// Bit 1 means the skin is watched, bit 2 the portrait. The room hook copies
// this into the player list so the menu can mark the card.
int guestWatchMask(const char* key);

// The player list copy, action queue, and local player position live in
// boku/player_service.h. The room hooks only fill that copy, and the menu only
// reads it.
