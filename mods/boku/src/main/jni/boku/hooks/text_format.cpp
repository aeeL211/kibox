#include <cstdint>
#include <cstdlib>

#include "feature_flags.h"
#include "hook_manager.h"
#include "hooks.h"
#include "il2cpp_api.h"
#include "log.h"
#include "targets.h"

namespace {

// UILabel.set_text(string) and UILabel.UpdateNGUIText(). IL2CPP appends the
// MethodInfo pointer as the last argument.
using FnSetText = void (*)(void*, void*, void*);
using FnUpdateText = void (*)(void*, void*);

Field fieldEncoding = {};
void* klassText = nullptr;

bool isHex(uint16_t value) {
  return (value >= '0' && value <= '9') || (value >= 'a' && value <= 'f') ||
         (value >= 'A' && value <= 'F');
}

// Size tags [y], [y=...], and [/y], plus the alpha tag [XX]. The game
// lowercases the tag letter, so both cases count. Any other bracket run is left
// for the game parser.
int32_t tagLength(const uint16_t* text, int32_t length, int32_t start) {
  if (start + 2 >= length || text[start] != '[') return 0;

  uint16_t tag = text[start + 1];
  if (tag == '/') {
    if (start + 3 < length &&
        (text[start + 2] == 'y' || text[start + 2] == 'Y') &&
        text[start + 3] == ']')
      return 4;
    return 0;
  }
  if (tag == 'y' || tag == 'Y') {
    if (text[start + 2] == ']') return 3;
    if (text[start + 2] != '=') return 0;
    for (int32_t end = start + 3; end < length; end++) {
      if (text[end] == ']') return end - start + 1;
    }
    return 0;
  }

  if (start + 3 < length && isHex(tag) && isHex(text[start + 2]) &&
      text[start + 3] == ']')
    return 4;
  return 0;
}

// Only allocates when a tag is present, so the common label costs one pass and
// keeps its original string.
void* withoutTags(void* text) {
  const uint16_t* character = characterString(text);
  int32_t length = lengthString(text);
  if (!character || length <= 0) return nullptr;

  int32_t removed = 0;
  for (int32_t i = 0; i < length;) {
    int32_t tag = tagLength(character, length, i);
    if (tag > 0) {
      removed += tag;
      i += tag;
    } else {
      i++;
    }
  }
  if (removed == 0) return nullptr;

  int32_t size = length - removed;
  auto* buffer = static_cast<uint16_t*>(
      malloc(static_cast<size_t>(size + 1) * sizeof(uint16_t)));
  if (!buffer) return nullptr;

  int32_t used = 0;
  for (int32_t i = 0; i < length;) {
    int32_t tag = tagLength(character, length, i);
    if (tag > 0) {
      i += tag;
      continue;
    }
    buffer[used++] = character[i++];
  }

  void* result = stringUtf16New(buffer, used);
  free(buffer);
  return result;
}

void hookSetText(void* label, void* text, void* method) {
  auto original = reinterpret_cast<FnSetText>(target(T_SET_TEXT).orig);
  if (!original) return;

  if (!features().textFormat || !label || !text) {
    original(label, text, method);
    return;
  }

  void* clean = withoutTags(text);
  original(label, clean ? clean : text, method);
}

void hookUpdateText(void* label, void* method) {
  auto original =
      reinterpret_cast<FnUpdateText>(target(T_UPDATE_NGUI_TEXT).orig);
  if (!original) return;

  original(label, method);

  // UpdateNGUIText copies the label's supportEncoding into the shared parser
  // flag right before Fill prints. Only chat prefabs ship it on, so the flag is
  // forced here instead of writing the label field, which keeps the switch
  // reversible and covers every label, including those drawn again later.
  if (!features().textFormat) return;
  void* data = dataFieldStatic(klassText);
  if (data) writeBool(data, fieldEncoding, true);
}

}  // namespace

void installTextFormatHook() {
  klassText = findKlassField("NGUIText", "encoding");
  if (!klassText || !findField(klassText, "encoding", fieldEncoding)) {
    LOGE("Text format field not found; tags stay plain text");
    return;
  }

  LOGI("Text format field ready");
  installHook(target(T_SET_TEXT), reinterpret_cast<void*>(hookSetText));
  installHook(target(T_UPDATE_NGUI_TEXT),
              reinterpret_cast<void*>(hookUpdateText));
}
