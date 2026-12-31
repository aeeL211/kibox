#pragma once

#include <cstdint>

#include "il2cpp_api.h"
#include "player_service.h"

// The room section is one Guest__Manager update hook split by menu group. The
// fields and list walkers that more than one group reads stay in room.cpp, so
// each group file only owns its own state. Every declaration here is defined in
// exactly one of the room_*.cpp files.
namespace room {

// Guest list and room manager. Resolved once by findFieldMenu.
extern Field fieldManagerGuest;
extern Field fieldGuestManager;
extern Field fieldMultiManager;
extern Field fieldPlayerManager;
extern Field fieldItemGuest;
extern Field guestSizeField;
extern Field guestKeyField;
extern Field fieldAccountGuest;
extern Field guestNameField;

// Guest body and zone. Visit, follow, and aura all read these.
extern Field fieldGuestPhysics;
extern Field fieldGuestZone;
extern Field fieldManagerZone;
extern Field fieldZoneCurrent;

// Visit setup gates the cross-zone path and the aura room check.
extern bool visitReady;
extern bool visitZoneReady;
extern void* methodStatusSingle;

void* pipeFrom(void* multi);
void* findMethod(void* klass, const char* name, int argc);
bool localIsHost(void* manager, void* multi);
bool roomActive(void* multi, int32_t guests);
int32_t guestsInRoom(void* managerGuest);
int32_t guestsInManager(void* manager);
void* findGuest(void* managerGuest, const char* textKey);

// room_list.cpp
bool findFieldAccountName();
void applyUserName(void* managerGuest);
void refreshList(void* managerGuest);

// room_ban.cpp
extern bool banReady;
bool findFieldBan();
bool kickKey(void* multi, void* key);
bool banAdd(void* multi, void* key);
void banWatchAdd(const char* key);
void enforceBans(void* managerGuest);
void refreshBans(void* managerGuest);

// room_action.cpp
bool findRoomTargets();
bool roomDisbandReady();
void startTakeover(void* managerGuest, const player::Action& action);
void startDisband(void* managerGuest);
void tickRoomAction(void* managerGuest);

// room_visit.cpp
bool findFieldVisit();
bool findFieldVisitZone();
bool transitionBusy(void* manager);
void startVisit(void* managerGuest, const player::Action& action);
void startFollow(void* managerGuest, const player::Action& action);
void stopFollowAction();
void tickZoneVisit(void* managerGuest);
void tickFollow(void* managerGuest);

// room_aura.cpp
bool installAuraHooks();
void startAura(void* managerGuest, const player::Action& action, bool heavy);
void stopAuraFromMenu();
void tickAura(void* managerGuest);

// room_interaction.cpp
bool findFieldInteraction();
void applyInteractionPermission(void* manager);
void tickInteraction(void* managerGuest);

}  // namespace room
