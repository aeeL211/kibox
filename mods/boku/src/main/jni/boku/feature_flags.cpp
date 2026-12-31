#include "feature_flags.h"

namespace {

Features switchFlag;
TeleportRequest teleport;
VisitRequest visit;

}  // namespace

Features& features() { return switchFlag; }

TeleportRequest& teleportRequest() { return teleport; }

VisitRequest& visitRequest() { return visit; }
