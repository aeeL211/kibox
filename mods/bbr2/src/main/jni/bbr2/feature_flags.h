#pragma once

#include <atomic>
#include <cstdint>

// The menu only writes values here. Every hook reads the switch on each call,
// so turning a feature on or off never installs or removes a hook while the
// game runs. Writes come from the UI thread and reads from the game thread, so
// every switch is atomic. A value of -1 means the user has not set it yet.
struct Features {
  std::atomic<bool> unlockDrivers{false};
  std::atomic<bool> unlockCars{false};
  std::atomic<bool> unlockDriverSkins{false};
  std::atomic<bool> unlockCarSkins{false};
  std::atomic<bool> freeIap{false};
  std::atomic<bool> disableAds{true};
  std::atomic<int32_t> coins{-1};
  std::atomic<int32_t> gems{-1};
  std::atomic<int32_t> decals{-1};
  std::atomic<int32_t> xp{-1};
  std::atomic<int32_t> level{-1};
  std::atomic<int32_t> powerUpItems{-1};
  std::atomic<int32_t> maxPowerUpLevel{-1};
  std::atomic<bool> richestChest{false};
};

Features& features();
