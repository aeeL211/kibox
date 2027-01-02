#pragma once

#include <atomic>
#include <cstdint>

// Settings are written by the host-owned settings file poller. Every hook
// reads the switch on each call, so turning a feature on or off never installs
// or removes a hook while the game runs. Writes come from the settings thread
// and reads from the game thread, so every switch is atomic. A value below 0
// means the user has not set it yet.
struct Features {
  std::atomic<bool> unlockDrivers{false};
  std::atomic<bool> unlockCars{false};
  std::atomic<bool> unlockDriverSkins{false};
  std::atomic<bool> unlockCarSkins{false};
  std::atomic<bool> freeIap{false};
  std::atomic<bool> disableAds{true};
  std::atomic<int32_t> customDesign{-1};
  std::atomic<int32_t> xp{-1};
  std::atomic<int32_t> level{-1};
  std::atomic<int32_t> powerUpItems{-1};
  std::atomic<bool> maxPowerUpLevel{false};
  std::atomic<bool> skipTutorial{false};
  std::atomic<bool> unlimitedAbility{false};
  std::atomic<bool> abilityNoCooldown{false};
  std::atomic<bool> powerupNoCooldown{false};
};

Features& features();
