#include "feature_registry.h"

#include "feature_flags.h"
#include "hooks.h"

void applyFeatureChange(jint number, jboolean active, jint value) {
  Features& switchFlag = features();
  constexpr jint kMaxLevel = 20;
  // Numeric rows load as 0 until the user enters a value; 0 is not a useful
  // target for any of these stats, so treat it as unset like -1.
  const int32_t target = value > 0 ? value : -1;
  switch (number) {
    case feature_number::kUnlockDrivers:
      switchFlag.unlockDrivers = active;
      break;
    case feature_number::kUnlockCars:
      switchFlag.unlockCars = active;
      break;
    case feature_number::kUnlockDriverSkins:
      switchFlag.unlockDriverSkins = active;
      break;
    case feature_number::kUnlockCarSkins:
      switchFlag.unlockCarSkins = active;
      break;
    case feature_number::kFreeIap:
      switchFlag.freeIap = active;
      break;
    case feature_number::kDisableAds:
      switchFlag.disableAds = active;
      break;
    case feature_number::kSetCoins:
      switchFlag.coins.store(target);
      break;
    case feature_number::kSetGems:
      switchFlag.gems.store(target);
      break;
    case feature_number::kSetDecals:
      switchFlag.decals.store(target);
      break;
    case feature_number::kSetXp:
      switchFlag.xp.store(target);
      if (target > 0) switchFlag.level.store(-1);
      break;
    case feature_number::kSetLevel:
      switchFlag.level.store(target > kMaxLevel ? kMaxLevel : target);
      if (target > 0) switchFlag.xp.store(-1);
      break;
    case feature_number::kSetPowerUp:
      switchFlag.powerUpItems.store(target);
      break;
    case feature_number::kMaxPowerUpLevel:
      switchFlag.maxPowerUpLevel.store(target > 9999 ? 9999 : target);
      break;
    case feature_number::kRichestChest:
      switchFlag.richestChest = active;
      break;
    default:
      break;
  }
  syncBbr2Features(number, target);
}
