#pragma once

#include <jni.h>

// Feature numbers are a contract with Java: the values are written in the
// feature list and sent back by Features.change. These constants only name
// numbers that already exist; their order must not change.
namespace feature_number {
constexpr jint kUnlockDrivers = 100;
constexpr jint kUnlockCars = 101;
constexpr jint kUnlockDriverSkins = 102;
constexpr jint kUnlockCarSkins = 103;
constexpr jint kFreeIap = 104;
constexpr jint kSetCoins = 105;
constexpr jint kSetGems = 106;
constexpr jint kSetDecals = 107;
constexpr jint kSetXp = 108;
constexpr jint kSetLevel = 109;
constexpr jint kSetPowerUp = 110;
constexpr jint kDisableAds = 111;
constexpr jint kMaxPowerUpLevel = 112;
constexpr jint kRichestChest = 113;
}  // namespace feature_number

// Writes one change from the menu into the atomic state. Unknown numbers are
// ignored, the same as the stock switch.
void applyFeatureChange(jint number, jboolean active, jint value);
