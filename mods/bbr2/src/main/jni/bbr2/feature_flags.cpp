#include "feature_flags.h"

namespace {

Features switchFlag;

}  // namespace

Features& features() { return switchFlag; }
