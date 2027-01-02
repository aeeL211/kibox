#include <jni.h>
#include <pthread.h>
#include <unistd.h>

#include <atomic>
#include <cstdio>
#include <cstring>

#include "feature_flags.h"
#include "hook_manager.h"
#include "hooks.h"
#include "info.h"
#include "log.h"

#if !defined(__aarch64__)
#error "Only arm64-v8a is supported"
#endif

namespace {

// Launcher-owned file, polled by a dedicated thread. Empty means defaults.
char gSettingsPath[512] = {};
std::atomic<bool> gStarted{false};

char* trimWhitespace(char* text) {
  while (*text == ' ' || *text == '\t' || *text == '\r') {
    ++text;
  }
  char* end = text + std::strlen(text);
  while (end > text &&
         (end[-1] == ' ' || end[-1] == '\t' || end[-1] == '\r')) {
    *--end = '\0';
  }
  return text;
}

bool parseBoolValue(const char* text, bool* out) {
  if (std::strcmp(text, "1") == 0) {
    *out = true;
    return true;
  }
  if (std::strcmp(text, "0") == 0) {
    *out = false;
    return true;
  }
  return false;
}

bool parseNumberValue(const char* text, int minimum, int maximum, int* out) {
  if (!text || !*text) return false;
  long long value = 0;
  for (const char* cursor = text; *cursor; ++cursor) {
    if (*cursor < '0' || *cursor > '9') return false;
    value = value * 10 + (*cursor - '0');
    if (value > 2147483647LL) return false;
  }
  if (value < minimum || value > maximum) return false;
  *out = static_cast<int>(value);
  return true;
}

bool isLibraryLoaded(const char* libraryName) {
  if (!libraryName || !*libraryName) return false;
  FILE* maps = std::fopen("/proc/self/maps", "rb");
  if (!maps) return false;
  char line[512];
  bool found = false;
  while (std::fgets(line, sizeof(line), maps)) {
    if (std::strstr(line, libraryName)) {
      found = true;
      break;
    }
  }
  std::fclose(maps);
  return found;
}

int32_t settingNumber(int value) { return value > 0 ? value : -1; }

void applySettings(const char* text) {
  Features& f = features();
  bool unlockDrivers = f.unlockDrivers.load(std::memory_order_relaxed);
  bool unlockCars = f.unlockCars.load(std::memory_order_relaxed);
  bool unlockDriverSkins = f.unlockDriverSkins.load(std::memory_order_relaxed);
  bool unlockCarSkins = f.unlockCarSkins.load(std::memory_order_relaxed);
  bool freeIap = f.freeIap.load(std::memory_order_relaxed);
  bool disableAds = f.disableAds.load(std::memory_order_relaxed);
  bool maxPowerUpLevel = f.maxPowerUpLevel.load(std::memory_order_relaxed);
  bool skipTutorial = f.skipTutorial.load(std::memory_order_relaxed);
  bool unlimitedAbility = f.unlimitedAbility.load(std::memory_order_relaxed);
  bool abilityNoCooldown = f.abilityNoCooldown.load(std::memory_order_relaxed);
  bool powerupNoCooldown = f.powerupNoCooldown.load(std::memory_order_relaxed);
  int customDesign =
      f.customDesign.load(std::memory_order_relaxed) > 0
          ? f.customDesign.load(std::memory_order_relaxed)
          : 0;
  int xp = f.xp.load(std::memory_order_relaxed) > 0
               ? f.xp.load(std::memory_order_relaxed)
               : 0;
  int level = f.level.load(std::memory_order_relaxed) > 0
                  ? f.level.load(std::memory_order_relaxed)
                  : 0;
  int powerUpItems = f.powerUpItems.load(std::memory_order_relaxed) > 0
                         ? f.powerUpItems.load(std::memory_order_relaxed)
                         : 0;

  char buffer[2048];
  size_t length = std::strlen(text);
  if (length >= sizeof(buffer)) return;
  std::memcpy(buffer, text, length + 1);

  char* line = buffer;
  while (line) {
    char* next = std::strchr(line, '\n');
    if (next) {
      *next++ = '\0';
    }
    char* separator = std::strchr(line, '=');
    if (separator) {
      *separator = '\0';
      char* key = trimWhitespace(line);
      char* value = trimWhitespace(separator + 1);
      bool enabled = false;
      int number = 0;
      if (std::strcmp(key, "unlock_drivers") == 0) {
        if (parseBoolValue(value, &enabled)) unlockDrivers = enabled;
      } else if (std::strcmp(key, "unlock_cars") == 0) {
        if (parseBoolValue(value, &enabled)) unlockCars = enabled;
      } else if (std::strcmp(key, "unlock_driver_skins") == 0) {
        if (parseBoolValue(value, &enabled)) unlockDriverSkins = enabled;
      } else if (std::strcmp(key, "unlock_car_skins") == 0) {
        if (parseBoolValue(value, &enabled)) unlockCarSkins = enabled;
      } else if (std::strcmp(key, "free_iap") == 0) {
        if (parseBoolValue(value, &enabled)) freeIap = enabled;
      } else if (std::strcmp(key, "disable_ads") == 0) {
        if (parseBoolValue(value, &enabled)) disableAds = enabled;
      } else if (std::strcmp(key, "max_powerup_level") == 0) {
        if (parseBoolValue(value, &enabled)) maxPowerUpLevel = enabled;
      } else if (std::strcmp(key, "skip_tutorial") == 0) {
        if (parseBoolValue(value, &enabled)) skipTutorial = enabled;
      } else if (std::strcmp(key, "unlimited_ability") == 0) {
        if (parseBoolValue(value, &enabled)) unlimitedAbility = enabled;
      } else if (std::strcmp(key, "ability_no_cooldown") == 0) {
        if (parseBoolValue(value, &enabled)) abilityNoCooldown = enabled;
      } else if (std::strcmp(key, "powerup_no_cooldown") == 0) {
        if (parseBoolValue(value, &enabled)) powerupNoCooldown = enabled;
      } else if (std::strcmp(key, "custom_design") == 0) {
        if (parseNumberValue(value, 0, 2147483647, &number)) {
          customDesign = number;
        }
      } else if (std::strcmp(key, "set_xp") == 0) {
        if (parseNumberValue(value, 0, 2147483647, &number)) xp = number;
      } else if (std::strcmp(key, "set_level") == 0) {
        if (parseNumberValue(value, 0, 20, &number)) level = number;
      } else if (std::strcmp(key, "set_powerup") == 0) {
        if (parseNumberValue(value, 0, 2147483647, &number)) {
          powerUpItems = number;
        }
      }
    }
    line = next;
  }

  int32_t storedCustom = settingNumber(customDesign);
  int32_t storedXp = settingNumber(xp);
  int32_t storedLevel = settingNumber(level);
  int32_t storedPowerUp = settingNumber(powerUpItems);
  bool changed =
      f.unlockDrivers.load(std::memory_order_relaxed) != unlockDrivers ||
      f.unlockCars.load(std::memory_order_relaxed) != unlockCars ||
      f.unlockDriverSkins.load(std::memory_order_relaxed) !=
          unlockDriverSkins ||
      f.unlockCarSkins.load(std::memory_order_relaxed) != unlockCarSkins ||
      f.freeIap.load(std::memory_order_relaxed) != freeIap ||
      f.disableAds.load(std::memory_order_relaxed) != disableAds ||
      f.maxPowerUpLevel.load(std::memory_order_relaxed) != maxPowerUpLevel ||
      f.skipTutorial.load(std::memory_order_relaxed) != skipTutorial ||
      f.unlimitedAbility.load(std::memory_order_relaxed) != unlimitedAbility ||
      f.abilityNoCooldown.load(std::memory_order_relaxed) != abilityNoCooldown ||
      f.powerupNoCooldown.load(std::memory_order_relaxed) != powerupNoCooldown ||
      f.customDesign.load(std::memory_order_relaxed) != storedCustom ||
      f.xp.load(std::memory_order_relaxed) != storedXp ||
      f.level.load(std::memory_order_relaxed) != storedLevel ||
      f.powerUpItems.load(std::memory_order_relaxed) != storedPowerUp;
  bool xpChanged =
      f.xp.load(std::memory_order_relaxed) != storedXp;
  bool levelChanged =
      f.level.load(std::memory_order_relaxed) != storedLevel;

  f.unlockDrivers.store(unlockDrivers, std::memory_order_relaxed);
  f.unlockCars.store(unlockCars, std::memory_order_relaxed);
  f.unlockDriverSkins.store(unlockDriverSkins, std::memory_order_relaxed);
  f.unlockCarSkins.store(unlockCarSkins, std::memory_order_relaxed);
  f.freeIap.store(freeIap, std::memory_order_relaxed);
  f.disableAds.store(disableAds, std::memory_order_relaxed);
  f.maxPowerUpLevel.store(maxPowerUpLevel, std::memory_order_relaxed);
  f.skipTutorial.store(skipTutorial, std::memory_order_relaxed);
  f.unlimitedAbility.store(unlimitedAbility, std::memory_order_relaxed);
  f.abilityNoCooldown.store(abilityNoCooldown, std::memory_order_relaxed);
  f.powerupNoCooldown.store(powerupNoCooldown, std::memory_order_relaxed);
  f.customDesign.store(storedCustom, std::memory_order_relaxed);
  f.xp.store(storedXp, std::memory_order_relaxed);
  f.level.store(storedLevel, std::memory_order_relaxed);
  f.powerUpItems.store(storedPowerUp, std::memory_order_relaxed);
  if (changed) {
    requestBbr2Sync(true, xpChanged && storedXp > 0,
                     levelChanged && storedLevel > 0);
  }
}

void loadSettingsOnce() {
  FILE* file = std::fopen(gSettingsPath, "rb");
  if (!file) return;
  char buffer[2048];
  size_t size = std::fread(buffer, 1, sizeof(buffer) - 1, file);
  bool failed = std::ferror(file) != 0;
  bool truncated = !failed && !std::feof(file);
  std::fclose(file);
  if (failed || truncated) return;
  buffer[size] = '\0';
  applySettings(buffer);
}

void* settingsWorker(void*) {
  for (;;) {
    loadSettingsOnce();
    usleep(500 * 1000);
  }
  return nullptr;
}

void* worker(void*) {
  LOGI("Worker started");
  recordEnvironment();
  installCrashLog();

  // libmain and its companion libraries finish loading before hooks install.
  for (int i = 0; i < 120 && !isLibraryLoaded("libmain.so"); i++) {
    sleep(1);
  }

  installBbr2Hooks();
  if (countHookInstalled() > 0) installCrashProbe();
  refreshModules();
  LOGI("Hooks installed: %d", countHookInstalled());
  return nullptr;
}

void startMod(const char* settingsPath) {
  bool expected = false;
  if (!gStarted.compare_exchange_strong(expected, true)) return;
  if (settingsPath && *settingsPath) {
    size_t length = std::strlen(settingsPath);
    if (length < sizeof(gSettingsPath)) {
      std::memcpy(gSettingsPath, settingsPath, length + 1);
    } else {
      LOGE("settings path too long; using defaults");
    }
  } else {
    LOGE("settings path missing; using defaults");
  }

  if (gSettingsPath[0]) {
    pthread_t settingsThread;
    if (pthread_create(&settingsThread, nullptr, settingsWorker, nullptr) ==
        0) {
      pthread_detach(settingsThread);
    } else {
      LOGE("settings thread create failed; using defaults");
    }
  }

  pthread_t thread;
  if (pthread_create(&thread, nullptr, worker, nullptr) == 0) {
    pthread_detach(thread);
  } else {
    gStarted.store(false);
    LOGE("worker thread create failed");
  }
}

bool readSettingsPath(JNIEnv* env, char* out, size_t capacity) {
  jclass system = env->FindClass("java/lang/System");
  if (!system) return false;
  jmethodID getProperty = env->GetStaticMethodID(
      system, "getProperty", "(Ljava/lang/String;)Ljava/lang/String;");
  if (!getProperty) {
    env->DeleteLocalRef(system);
    return false;
  }
  jstring key = env->NewStringUTF("kibox.mod.settings");
  if (!key) {
    env->DeleteLocalRef(system);
    return false;
  }
  jstring value = reinterpret_cast<jstring>(
      env->CallStaticObjectMethod(system, getProperty, key));
  env->DeleteLocalRef(key);
  env->DeleteLocalRef(system);
  if (!value) return false;
  const char* text = env->GetStringUTFChars(value, nullptr);
  if (text) {
    size_t length = std::strlen(text);
    if (length > 0 && length < capacity) {
      std::memcpy(out, text, length + 1);
    }
    env->ReleaseStringUTFChars(value, text);
  }
  env->DeleteLocalRef(value);
  return out[0] != '\0';
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
  JNIEnv* env = nullptr;
  if (!vm ||
      vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
    LOGE("JNI_OnLoad without JNIEnv");
    return JNI_VERSION_1_6;
  }
  char settingsPath[sizeof(gSettingsPath)] = {};
  if (!readSettingsPath(env, settingsPath, sizeof(settingsPath))) {
    if (env->ExceptionCheck()) env->ExceptionClear();
    LOGE("settings property missing; using defaults");
  }
  startMod(settingsPath);
  return JNI_VERSION_1_6;
}
