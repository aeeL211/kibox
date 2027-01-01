#include "info.h"

#include "log.h"

#ifndef BBR2_BUILD_COMMIT
#define BBR2_BUILD_COMMIT "dev"
#endif

void recordEnvironment() {
  LOGI("Mod by Febrian (code aeeL), build %s", BBR2_BUILD_COMMIT);
}
