#include "targets.h"

#include <cstdint>
#include <cstring>
#include <ctime>

#include "il2cpp_api.h"
#include "log.h"

namespace {

Target targets[T_COUNT] = {};
bool ready = false;

// The scan visits every class in the domain. A name hash keeps that pass
// linear, so a class is not compared against all target names one by one.
// Targets that share a class are chained, so the method loop only checks its
// own class.
constexpr size_t kBucketCount = 256;
int32_t bucketHead[kBucketCount] = {};
int32_t bucketNext[T_COUNT] = {};
int32_t classNext[T_COUNT] = {};

// The mod requests these classes by name after the scan. Binding them here
// removes three more full passes over the domain.
const char* const kExtraClass[] = {"Physics__Manager", "Physics__Detect",
                                   "Net__Multi__Photon"};

uint32_t hashName(const char* name) {
  uint32_t hash = 2166136261u;
  for (; *name; name++) {
    hash ^= static_cast<uint8_t>(*name);
    hash *= 16777619u;
  }
  return hash;
}

// Index of the first target that uses this class name, or -1.
int32_t classHead(const char* name) {
  uint32_t bucket = hashName(name) % kBucketCount;
  for (int32_t slot = bucketHead[bucket]; slot >= 0; slot = bucketNext[slot]) {
    if (!strcmp(kTargetInfo[slot].className, name)) return slot;
  }
  return -1;
}

void indexTargetClasses() {
  for (size_t i = 0; i < kBucketCount; i++) bucketHead[i] = -1;
  for (uint32_t i = 0; i < static_cast<uint32_t>(T_COUNT); i++) {
    const char* name = kTargetInfo[i].className;
    int32_t head = classHead(name);
    if (head >= 0) {
      classNext[i] = classNext[head];
      classNext[head] = static_cast<int32_t>(i);
      continue;
    }
    uint32_t bucket = hashName(name) % kBucketCount;
    bucketNext[i] = bucketHead[bucket];
    bucketHead[bucket] = static_cast<int32_t>(i);
    classNext[i] = -1;
  }
}

void bindExtraClass(const char* className, void* klass) {
  for (const char* name : kExtraClass) {
    if (!strcmp(name, className)) {
      bindKlass(name, klass);
      return;
    }
  }
}

// Overloads can share a name and an argument count, so a target may also name
// the class of its last parameter. Array classes are "String[]" and generic
// classes keep the "List`1" name, so an exact comparison is enough to select a
// single overload.
bool paramMatch(const Target& entry, void* method) {
  if (!entry.paramType) return true;
  Api& api = apiIl2cpp();
  void* type = api.param(method, static_cast<uint32_t>(entry.argc - 1));
  void* klass = type ? api.classFromType(type) : nullptr;
  const char* name = klass ? api.className(klass) : nullptr;
  return name && !strcmp(entry.paramType, name);
}

}  // namespace

bool initializeTargets() {
  if (ready) return true;

  for (uint32_t i = 0; i < static_cast<uint32_t>(T_COUNT); i++) {
    const TargetInfo& info = kTargetInfo[i];
    Target& entry = targets[i];
    entry.cls = info.className;
    entry.name = info.methodName;
    entry.paramType = info.parameterType;
    entry.argc = info.parameterCount;
  }
  indexTargetClasses();
  ready = true;
  return true;
}

Target& target(TargetId id) { return targets[id]; }

int scan() {
  if (!ready) return 0;

  Api& api = apiIl2cpp();
  void* domain = api.domain();
  if (!domain) return 0;

  size_t countAssembly = 0;
  void** assemblies = api.assemblies(domain, &countAssembly);
  if (!assemblies) return 0;

  timespec start = {};
  clock_gettime(CLOCK_MONOTONIC, &start);

  for (size_t i = 0; i < countAssembly; i++) {
    void* image = api.image(assemblies[i]);
    if (!image) continue;

    size_t countKlass = api.classCount(image);
    for (size_t j = 0; j < countKlass; j++) {
      void* klass = api.classAt(image, j);
      if (!klass) continue;

      const char* className = api.className(klass);
      if (!className) continue;

      bindExtraClass(className, klass);
      int32_t head = classHead(className);
      if (head < 0) continue;

      void* iterator = nullptr;
      while (void* method = api.methods(klass, &iterator)) {
        const char* nameMethod = api.methodName(method);
        if (!nameMethod) continue;

        int countParam = api.paramCount(method);
        for (int32_t slot = head; slot >= 0; slot = classNext[slot]) {
          Target& entry = targets[slot];
          if (entry.addr) continue;
          if (strcmp(entry.name, nameMethod) || entry.argc != countParam)
            continue;
          if (!paramMatch(entry, method)) continue;

          void* address = addressMethod(method);
          if (!ownBody(address)) continue;
          entry.addr = address;
          entry.method = method;
          bindKlass(className, klass);
        }
      }
    }
  }

  timespec end = {};
  clock_gettime(CLOCK_MONOTONIC, &end);
  long long elapsed = static_cast<long long>(end.tv_sec - start.tv_sec) * 1000 +
                      (end.tv_nsec - start.tv_nsec) / 1000000;
  LOGI("Scan time: %lld ms", elapsed);

  int found = 0;
  for (const Target& entry : targets) {
    if (entry.addr) {
      found++;
      continue;
    }
    // Names that do not match the game build are listed one by one, so a
    // count below T_COUNT can be traced without guessing.
    LOGE("Target not found during scan: %s.%s/%d", entry.cls, entry.name,
         entry.argc);
  }
  return found;
}
