#include "il2cpp_api.h"

#include <dlfcn.h>
#include <elf.h>

#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>

#include "log.h"

namespace {

Api api = {};

// The same simple name can exist in several assemblies ("Iap" and "_Unlock" are
// both duplicated). The mod registers every needed class here and binds it only
// after the scan matches one of its methods.
struct SlotKlass {
  const char* name;
  void* klass;
};

SlotKlass listKlass[] = {
    {"Iap", nullptr},
    {"UI__Iap", nullptr},
    {"_Unlock", nullptr},
    {"Net__Multi__Client", nullptr},
    {"UI__Menu__Net__Multi__Join__Room_List__Detail__Password", nullptr},
    {"UI__Menu__Net__Multi__Create__Room_Name", nullptr},
    {"Net__Multi__Host__Setting__Room_Name", nullptr},
    {"UIInput", nullptr},
    {"UI__Manager", nullptr},
    {"Net__Account__Manager", nullptr},
    {"Net__Account__My_Account__Detail", nullptr},
    {"Net__Account__Verify__Detail", nullptr},
    {"Net__Account__Friend_Profile", nullptr},
    {"Net__Account__Add_Friend", nullptr},
    {"UI__Menu__Option__Profile", nullptr},
    {"MyBehaviour", nullptr},
    {"UI__Menu__Model__Main__Pos", nullptr},
    {"Net__Account__Portrait__Main__Pos", nullptr},
    {"UI__Menu__Option__About", nullptr},
    {"Title__Cmn", nullptr},
    {"UI__Menu__Net__Multi__Help", nullptr},
    {"_Tile", nullptr},
    {"Tile__Explode", nullptr},
    {"Global", nullptr},
    {"Net__Multi__Transfer__Pipe", nullptr},
    {"Net__Multi__Transfer__Host", nullptr},
    {"Net__Multi__Chat", nullptr},
    {"Net__Multi", nullptr},
    {"Net__Multi__Guest__Chat", nullptr},
    {"Guest__Manager", nullptr},
    {"UI__Menu__World__New__Setting__Size", nullptr},
    {"Player__State", nullptr},
    {"Player__State__Cmn", nullptr},
    {"Player__State__Std__Air", nullptr},
    {"Player__State__Std__Action__Hh__Weapon", nullptr},
    {"Camera__Manager", nullptr},
    {"Eff__Type__Tile", nullptr},
    {"Player__Manager", nullptr},
    {"Player__State__Std__Action__Hh__Nature", nullptr},
    {"Net__Multi__Guest__Main__Console", nullptr},
    {"Net__Multi__Guest__Menu", nullptr},
    {"Input__Began__Net", nullptr},
    // These three are looked up by name outside the target table. The scan
    // binds them in the same pass, so findClass does not walk the whole domain
    // again.
    {"Physics__Manager", nullptr},
    {"Physics__Detect", nullptr},
    {"Net__Multi__Photon", nullptr},
};

// On arm64 the array header holds klass, monitor, and bounds (pointers) plus
// max_length (int32) and four bytes of padding, so data starts at 0x20.
constexpr size_t kDataArray = 4 * sizeof(void*);

}  // namespace

Api& apiIl2cpp() { return api; }

void* classOf(const char* name) {
  for (SlotKlass& s : listKlass) {
    if (!strcmp(s.name, name)) return s.klass;
  }
  return nullptr;
}

void bindKlass(const char* name, void* klass) {
  for (SlotKlass& s : listKlass) {
    if (!s.klass && !strcmp(s.name, name)) s.klass = klass;
  }
}

bool findField(void* klass, const char* name, Field& result) {
  if (!klass) return false;
  result.field = api.fieldFromName(klass, name);
  if (!result.field) return false;
  result.offset = api.fieldOffset(result.field);
  return true;
}

void* fieldClass(const Field& field) {
  if (!field.field || !api.fieldType || !api.classFromType) return nullptr;
  void* type = api.fieldType(field.field);
  return type ? api.classFromType(type) : nullptr;
}

void* fieldElementClass(const Field& field) {
  void* klass = fieldClass(field);
  if (!klass || !api.elementClass) return nullptr;
  return api.elementClass(klass);
}

void* readPtr(void* object, const Field& field) {
  if (!object || !field.field) return nullptr;
  return *reinterpret_cast<void**>(reinterpret_cast<char*>(object) +
                                   field.offset);
}

int32_t readInt(void* object, const Field& field) {
  if (!object || !field.field) return 0;
  return *reinterpret_cast<int32_t*>(reinterpret_cast<char*>(object) +
                                     field.offset);
}

void writeInt(void* object, const Field& field, int32_t value) {
  if (!object || !field.field) return;
  *reinterpret_cast<int32_t*>(reinterpret_cast<char*>(object) + field.offset) =
      value;
}

float readFloat(void* object, const Field& field) {
  if (!object || !field.field) return 0.0f;
  return *reinterpret_cast<float*>(reinterpret_cast<char*>(object) +
                                   field.offset);
}

void writeFloat(void* object, const Field& field, float value) {
  if (!object || !field.field) return;
  *reinterpret_cast<float*>(reinterpret_cast<char*>(object) + field.offset) =
      value;
}

bool readBool(void* object, const Field& field) {
  if (!object || !field.field) return false;
  return *reinterpret_cast<unsigned char*>(reinterpret_cast<char*>(object) +
                                           field.offset) != 0;
}

void writeBool(void* object, const Field& field, bool value) {
  if (!object || !field.field) return;
  *reinterpret_cast<unsigned char*>(reinterpret_cast<char*>(object) +
                                    field.offset) = value ? 1 : 0;
}

// il2cpp_field_set_value in this build stores the reference directly. The
// setter accepts an object pointer and never reads it. A pointer to a local
// variable puts a stack address in the field. The garbage collector then frees
// the string that field was supposed to keep alive. Reading it back also covers
// builds that expect a pointer to the value.
void setRef(void* object, const Field& field, void* value) {
  if (!object || !field.field) return;
  if (api.fieldSetValue) {
    api.fieldSetValue(object, field.field, value);
    if (readPtr(object, field) == value) return;
    api.fieldSetValue(object, field.field, &value);
    if (readPtr(object, field) == value) return;
  }
  *reinterpret_cast<void**>(reinterpret_cast<char*>(object) + field.offset) =
      value;
}

int32_t lengthArray(void* array) {
  if (!array || !api.arrayLength) return 0;
  return static_cast<int32_t>(api.arrayLength(array));
}

char* arrayData(void* array) {
  return reinterpret_cast<char*>(array) + kDataArray;
}

int32_t lengthString(void* text) {
  if (!text || !api.stringLength) return 0;
  return api.stringLength(text);
}

const uint16_t* characterString(void* text) {
  if (!text || !api.stringChars) return nullptr;
  return api.stringChars(text);
}

bool sameString(void* first, void* secondary) {
  if (!first || !secondary) return false;
  if (first == secondary) return true;
  int32_t length = lengthString(first);
  if (length != lengthString(secondary)) return false;
  const uint16_t* characterFirst = characterString(first);
  const uint16_t* characterSecondary = characterString(secondary);
  if (!characterFirst || !characterSecondary) return false;
  for (int32_t i = 0; i < length; i++) {
    if (characterFirst[i] != characterSecondary[i]) return false;
  }
  return true;
}

void* stringUtf16New(const uint16_t* character, int32_t length) {
  if (!api.stringNewUtf16) return nullptr;
  return api.stringNewUtf16(character, length);
}

namespace {

// A broken sequence is read as one byte and becomes U+FFFD, so the rest of the
// text still gets copied. Returns the number of bytes consumed.
size_t readPointCode(const char* text, size_t available, uint32_t& code) {
  unsigned char initial = static_cast<unsigned char>(text[0]);
  size_t length = 0;
  if (initial < 0x80) {
    code = initial;
    return 1;
  }
  if ((initial & 0xE0) == 0xC0) {
    code = initial & 0x1F;
    length = 2;
  } else if ((initial & 0xF0) == 0xE0) {
    code = initial & 0x0F;
    length = 3;
  } else if ((initial & 0xF8) == 0xF0) {
    code = initial & 0x07;
    length = 4;
  } else {
    code = 0xFFFD;
    return 1;
  }
  if (length > available) {
    code = 0xFFFD;
    return 1;
  }
  for (size_t i = 1; i < length; i++) {
    unsigned char more = static_cast<unsigned char>(text[i]);
    if ((more & 0xC0) != 0x80) {
      code = 0xFFFD;
      return 1;
    }
    code = (code << 6) | (more & 0x3F);
  }
  // The shortest form is rejected so one character cannot have two encodings.
  if ((length == 2 && code < 0x80) || (length == 3 && code < 0x800) ||
      (length == 4 && code < 0x10000) || code > 0x10FFFF ||
      (code >= 0xD800 && code <= 0xDFFF)) {
    code = 0xFFFD;
    return 1;
  }
  return length;
}

// At most four bytes, so a caller that leaves four bytes has room for any code.
size_t writePointCode(uint32_t code, char* output) {
  if (code < 0x80) {
    output[0] = static_cast<char>(code);
    return 1;
  }
  if (code < 0x800) {
    output[0] = static_cast<char>(0xC0 | (code >> 6));
    output[1] = static_cast<char>(0x80 | (code & 0x3F));
    return 2;
  }
  if (code < 0x10000) {
    output[0] = static_cast<char>(0xE0 | (code >> 12));
    output[1] = static_cast<char>(0x80 | ((code >> 6) & 0x3F));
    output[2] = static_cast<char>(0x80 | (code & 0x3F));
    return 3;
  }
  output[0] = static_cast<char>(0xF0 | (code >> 18));
  output[1] = static_cast<char>(0x80 | ((code >> 12) & 0x3F));
  output[2] = static_cast<char>(0x80 | ((code >> 6) & 0x3F));
  output[3] = static_cast<char>(0x80 | (code & 0x3F));
  return 4;
}

}  // namespace

void* stringFromUtf8(const char* text) {
  if (!text) return nullptr;
  size_t length = strlen(text);
  static const uint16_t empty = 0;
  if (!length) return stringUtf16New(&empty, 0);
  // One UTF-8 code point becomes at most two UTF-16 units, and the byte count
  // is an upper bound for the number of code points.
  size_t capacity = length * 2 + 2;
  auto* buf = static_cast<uint16_t*>(malloc(capacity * sizeof(uint16_t)));
  if (!buf) return nullptr;

  int32_t used = 0;
  for (size_t i = 0; i < length;) {
    uint32_t code = 0;
    i += readPointCode(text + i, length - i, code);
    if (code >= 0x10000) {
      code -= 0x10000;
      buf[used++] = static_cast<uint16_t>(0xD800 + (code >> 10));
      buf[used++] = static_cast<uint16_t>(0xDC00 + (code & 0x3FF));
    } else {
      buf[used++] = static_cast<uint16_t>(code);
    }
  }
  void* result = stringUtf16New(buf, used);
  free(buf);
  return result;
}

bool toUtf8(void* text, char* output, size_t size) {
  int32_t length = lengthString(text);
  const uint16_t* character = characterString(text);
  if (length <= 0 || !character) return false;

  size_t used = 0;
  for (int32_t i = 0; i < length; i++) {
    uint32_t code = character[i];
    if (code >= 0xD800 && code <= 0xDBFF && i + 1 < length) {
      uint32_t low = character[i + 1];
      if (low >= 0xDC00 && low <= 0xDFFF) {
        code = 0x10000 + ((code - 0xD800) << 10) + (low - 0xDC00);
        i++;
      }
    }
    if (code >= 0xD800 && code <= 0xDFFF) code = 0xFFFD;
    if (used + 4 >= size) return false;
    used += writePointCode(code, output + used);
  }
  output[used] = '\0';
  return true;
}

void* dataFieldStatic(void* klass) {
  if (!klass || !api.staticFieldData) return nullptr;
  return api.staticFieldData(klass);
}

bool nearValue(float value, float target) {
  float delta = value - target;
  return delta > -0.01f && delta < 0.01f;
}

void* addressMethod(void* method) {
  return method ? *reinterpret_cast<void**>(method) : nullptr;
}

bool ownBody(void* address) {
  if (!address) return false;
  uintptr_t position = reinterpret_cast<uintptr_t>(address);
  Dl_info information;
  if (!dladdr(reinterpret_cast<void*>(position), &information) ||
      !information.dli_fbase)
    return false;
  return *reinterpret_cast<uint32_t*>(position) != 0xd65f03c0;
}

// A container loads the game library into its own linker namespace, so dlopen
// and dlsym never see it. /proc/self/maps still shows the image and its bias,
// and the dynamic table points inside it, so symbols are rebuilt from memory.
struct MappedElf {
  uintptr_t bias = 0;
  const Elf64_Phdr* segments = nullptr;
  size_t segmentCount = 0;
  const Elf64_Sym* symbols = nullptr;
  const char* strings = nullptr;
  size_t stringsSize = 0;
  size_t symbolCount = 0;
  bool valid = false;
};

bool endsWith(const char* text, const char* suffix) {
  size_t lengthText = strlen(text);
  size_t lengthSuffix = strlen(suffix);
  return lengthText >= lengthSuffix &&
         strcmp(text + lengthText - lengthSuffix, suffix) == 0;
}

// Every pointer below comes from the loaded image, so it is checked against the
// PT_LOAD ranges before a single byte is read.
bool mappedRange(const MappedElf& elf, uintptr_t address, size_t length) {
  for (size_t i = 0; i < elf.segmentCount; i++) {
    const Elf64_Phdr& segment = elf.segments[i];
    if (segment.p_type != PT_LOAD) continue;
    uintptr_t start = elf.bias + segment.p_vaddr;
    if (address < start) continue;
    uintptr_t offset = address - start;
    if (offset <= segment.p_memsz && length <= segment.p_memsz - offset)
      return true;
  }
  return false;
}

size_t mappedAvailable(const MappedElf& elf, uintptr_t address) {
  for (size_t i = 0; i < elf.segmentCount; i++) {
    const Elf64_Phdr& segment = elf.segments[i];
    if (segment.p_type != PT_LOAD) continue;
    uintptr_t start = elf.bias + segment.p_vaddr;
    if (address < start) continue;
    uintptr_t offset = address - start;
    if (offset < segment.p_memsz)
      return static_cast<size_t>(segment.p_memsz - offset);
  }
  return 0;
}

// DT_HASH carries the symbol count directly. lld on Android only writes
// DT_GNU_HASH, so the count comes from the last bucket chain there.
size_t gnuSymbolCount(const uint8_t* table, size_t available) {
  if (available < 16) return 0;
  const uint32_t* word = reinterpret_cast<const uint32_t*>(table);
  uint32_t countBucket = word[0];
  uint32_t firstSymbol = word[1];
  size_t buckets = 16 + static_cast<size_t>(word[2]) * 8;
  size_t chains = buckets + static_cast<size_t>(countBucket) * 4;
  if (countBucket == 0 || chains > available) return 0;
  uint32_t last = 0;
  for (uint32_t i = 0; i < countBucket; i++)
    last = std::max(last, word[buckets / 4 + i]);
  if (last < firstSymbol) return firstSymbol;
  for (size_t symbolIndex = last;
       chains + (symbolIndex - firstSymbol) * 4 + 4 <= available;
       symbolIndex++) {
    uint32_t value = word[chains / 4 + (symbolIndex - firstSymbol)];
    if (value & 1) return symbolIndex + 1;
  }
  return 0;
}

// The lowest mapping is where the kernel placed the image first; its start
// minus the file offset gives the load bias every ELF address needs.
bool loadMappedElf(const char* soname, MappedElf& elf) {
  char generic[512];
  snprintf(generic, sizeof(generic), "/%s", soname);
  FILE* maps = fopen("/proc/self/maps", "rt");
  if (!maps) return false;
  uintptr_t bias = 0;
  uintptr_t high = 0;
  bool found = false;
  char line[512];
  char path[512];
  while (fgets(line, sizeof(line), maps)) {
    unsigned long start = 0;
    unsigned long end = 0;
    unsigned long offset = 0;
    if (sscanf(line, "%lx-%lx %*s %lx %*s %*s %511s", &start, &end, &offset,
               path) != 4)
      continue;
    if (!endsWith(path, generic)) continue;
    uintptr_t candidate = start - offset;
    if (!found || candidate < bias) bias = candidate;
    high = std::max(high, static_cast<uintptr_t>(end));
    found = true;
  }
  fclose(maps);
  if (!found || high <= bias) return false;

  const auto* header = reinterpret_cast<const Elf64_Ehdr*>(bias);
  size_t imageSize = high - bias;
  if (memcmp(header->e_ident, ELFMAG, SELFMAG) != 0 ||
      header->e_ident[EI_CLASS] != ELFCLASS64 ||
      header->e_ident[EI_DATA] != ELFDATA2LSB ||
      header->e_phentsize != sizeof(Elf64_Phdr) || header->e_phnum == 0 ||
      header->e_phnum > 128 || header->e_phoff > imageSize ||
      static_cast<uint64_t>(header->e_phnum) * sizeof(Elf64_Phdr) >
          imageSize - header->e_phoff) {
    return false;
  }

  elf.bias = bias;
  elf.segments = reinterpret_cast<const Elf64_Phdr*>(bias + header->e_phoff);
  elf.segmentCount = header->e_phnum;
  const Elf64_Phdr* dynamicSegment = nullptr;
  for (size_t i = 0; i < elf.segmentCount; i++) {
    if (elf.segments[i].p_type == PT_DYNAMIC) dynamicSegment = &elf.segments[i];
  }
  if (!dynamicSegment || !mappedRange(elf, bias + dynamicSegment->p_vaddr,
                                      dynamicSegment->p_memsz)) {
    return false;
  }

  uint64_t addressSymtab = 0;
  uint64_t addressStrtab = 0;
  uint64_t addressHash = 0;
  uint64_t addressGnuHash = 0;
  uint64_t sizeStrtab = 0;
  auto* dynamic =
      reinterpret_cast<const Elf64_Dyn*>(bias + dynamicSegment->p_vaddr);
  for (size_t i = 0; i < dynamicSegment->p_memsz / sizeof(Elf64_Dyn); i++) {
    if (dynamic[i].d_tag == DT_NULL) break;
    switch (dynamic[i].d_tag) {
      case DT_SYMTAB:
        addressSymtab = dynamic[i].d_un.d_ptr;
        break;
      case DT_STRTAB:
        addressStrtab = dynamic[i].d_un.d_ptr;
        break;
      case DT_HASH:
        addressHash = dynamic[i].d_un.d_ptr;
        break;
      case DT_GNU_HASH:
        addressGnuHash = dynamic[i].d_un.d_ptr;
        break;
      case DT_STRSZ:
        sizeStrtab = dynamic[i].d_un.d_val;
        break;
      default:
        break;
    }
  }

  if (!addressSymtab || !addressStrtab || !sizeStrtab) return false;
  uintptr_t symbolsAddress = bias + addressSymtab;
  uintptr_t stringsAddress = bias + addressStrtab;
  if (!mappedRange(elf, stringsAddress, sizeStrtab)) return false;
  size_t availableSymbols =
      mappedAvailable(elf, symbolsAddress) / sizeof(Elf64_Sym);
  if (availableSymbols == 0) return false;

  size_t count = 0;
  if (addressHash) {
    uintptr_t hashAddress = bias + addressHash;
    if (mappedRange(elf, hashAddress, sizeof(uint32_t) * 2))
      count = reinterpret_cast<const uint32_t*>(hashAddress)[1];
  } else if (addressGnuHash) {
    uintptr_t gnuAddress = bias + addressGnuHash;
    count = gnuSymbolCount(reinterpret_cast<const uint8_t*>(gnuAddress),
                           mappedAvailable(elf, gnuAddress));
  }
  if (count > availableSymbols) count = availableSymbols;
  if (count == 0) return false;

  elf.symbols = reinterpret_cast<const Elf64_Sym*>(symbolsAddress);
  elf.strings = reinterpret_cast<const char*>(stringsAddress);
  elf.stringsSize = sizeStrtab;
  elf.symbolCount = count;
  elf.valid = true;
  return true;
}

void* mappedSymbol(const MappedElf& elf, const char* name) {
  if (!elf.valid) return nullptr;
  size_t lengthName = strlen(name);
  for (size_t i = 0; i < elf.symbolCount; i++) {
    const Elf64_Sym& symbol = elf.symbols[i];
    if (symbol.st_shndx == SHN_UNDEF || symbol.st_value == 0 ||
        symbol.st_name == 0)
      continue;
    if (symbol.st_name + lengthName >= elf.stringsSize) continue;
    if (memcmp(elf.strings + symbol.st_name, name, lengthName + 1) != 0)
      continue;
    if (!mappedRange(elf, elf.bias + symbol.st_value, 1)) continue;
    return reinterpret_cast<void*>(elf.bias + symbol.st_value);
  }
  return nullptr;
}

bool bindApi() {
  // The already loaded library is the only safe handle; a plain dlopen could
  // pull a second copy of libil2cpp into this namespace.
  void* library = dlopen("libil2cpp.so", RTLD_LAZY | RTLD_NOLOAD);
  MappedElf mapped;
  bool hasMapped = loadMappedElf("libil2cpp.so", mapped);
  if (hasMapped) {
    LOGI("IL2CPP ELF: bias=0x%lx symbols=%lu",
         static_cast<unsigned long>(mapped.bias),
         static_cast<unsigned long>(mapped.symbolCount));
  }
  if (!library && !hasMapped) {
    LOGE("libil2cpp.so is not mapped");
    return false;
  }

  auto symbol = [library, &mapped](const char* name) -> void* {
    void* found = library ? dlsym(library, name) : nullptr;
    return found ? found : mappedSymbol(mapped, name);
  };

#define IKAT(member, text)                                           \
  api.member = reinterpret_cast<decltype(api.member)>(symbol(text)); \
  if (!api.member) {                                                 \
    LOGE("Symbol not found: %s", text);                              \
    return false;                                                    \
  }

  IKAT(domain, "il2cpp_domain_get");
  IKAT(assemblies, "il2cpp_domain_get_assemblies");
  IKAT(image, "il2cpp_assembly_get_image");
  IKAT(classCount, "il2cpp_image_get_class_count");
  IKAT(classAt, "il2cpp_image_get_class");
  IKAT(className, "il2cpp_class_get_name");
  IKAT(methods, "il2cpp_class_get_methods");
  IKAT(methodName, "il2cpp_method_get_name");
  IKAT(paramCount, "il2cpp_method_get_param_count");
  IKAT(param, "il2cpp_method_get_param");
  IKAT(attach, "il2cpp_thread_attach");
  IKAT(fieldFromName, "il2cpp_class_get_field_from_name");
  IKAT(fieldOffset, "il2cpp_field_get_offset");
  IKAT(arrayLength, "il2cpp_array_length");
  IKAT(stringLength, "il2cpp_string_length");
#undef IKAT

  api.fieldType = reinterpret_cast<decltype(api.fieldType)>(
      symbol("il2cpp_field_get_type"));
  api.classFromType = reinterpret_cast<decltype(api.classFromType)>(
      symbol("il2cpp_class_from_il2cpp_type"));
  api.elementClass = reinterpret_cast<decltype(api.elementClass)>(
      symbol("il2cpp_class_get_element_class"));
  api.staticFieldData = reinterpret_cast<decltype(api.staticFieldData)>(
      symbol("il2cpp_class_get_static_field_data"));
  api.fieldSetValue = reinterpret_cast<decltype(api.fieldSetValue)>(
      symbol("il2cpp_field_set_value"));
  api.stringChars = reinterpret_cast<decltype(api.stringChars)>(
      symbol("il2cpp_string_chars"));
  api.stringNewUtf16 = reinterpret_cast<decltype(api.stringNewUtf16)>(
      symbol("il2cpp_string_new_utf16"));
  return true;
}

void* findClass(const char* name) {
  if (!name) return nullptr;

  // Only Unity classes are looked up outside the target table, so results are
  // kept here and the full scan is not repeated.
  constexpr int kLimitKlassExtra = 8;
  static const char* nameSaved[kLimitKlassExtra] = {};
  static void* klassSaved[kLimitKlassExtra] = {};
  for (int i = 0; i < kLimitKlassExtra && nameSaved[i]; i++) {
    if (!strcmp(nameSaved[i], name)) return klassSaved[i];
  }

  void* known = classOf(name);
  if (known) return known;

  Api& a = api;
  void* domain = a.domain ? a.domain() : nullptr;
  if (!domain || !a.assemblies || !a.image) return nullptr;
  size_t countAssembly = 0;
  void** assemblies = a.assemblies(domain, &countAssembly);
  if (!assemblies) return nullptr;

  for (size_t i = 0; i < countAssembly; i++) {
    void* image = a.image(assemblies[i]);
    if (!image) continue;
    size_t countKlass = a.classCount(image);
    for (size_t j = 0; j < countKlass; j++) {
      void* klass = a.classAt(image, j);
      const char* className = klass ? a.className(klass) : nullptr;
      if (!className || strcmp(className, name)) continue;
      for (int slot = 0; slot < kLimitKlassExtra; slot++) {
        if (nameSaved[slot]) continue;
        nameSaved[slot] = name;
        klassSaved[slot] = klass;
        break;
      }
      return klass;
    }
  }
  return nullptr;
}

void* findKlassField(const char* name, const char* nameField) {
  if (!name || !nameField) return nullptr;

  Api& a = api;
  void* domain = a.domain ? a.domain() : nullptr;
  if (!domain || !a.assemblies || !a.image || !a.fieldFromName) return nullptr;
  size_t countAssembly = 0;
  void** assemblies = a.assemblies(domain, &countAssembly);
  if (!assemblies) return nullptr;

  // More than one class can share the same name. The mod accepts a candidate
  // only after the requested field exists in it.
  for (size_t i = 0; i < countAssembly; i++) {
    void* image = a.image(assemblies[i]);
    if (!image) continue;
    size_t countKlass = a.classCount(image);
    for (size_t j = 0; j < countKlass; j++) {
      void* klass = a.classAt(image, j);
      const char* className = klass ? a.className(klass) : nullptr;
      if (!className || strcmp(className, name)) continue;
      if (a.fieldFromName(klass, nameField)) return klass;
    }
  }
  return nullptr;
}
