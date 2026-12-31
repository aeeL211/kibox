#include "info.h"

#include "log.h"

#ifndef BOKU_BUILD_COMMIT
#define BOKU_BUILD_COMMIT "dev"
#endif

void recordEnvironment() {
  LOGI("Mod by Febrian (code aeeL), build %s", BOKU_BUILD_COMMIT);
}
