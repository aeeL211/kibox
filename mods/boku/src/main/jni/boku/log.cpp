#include "log.h"

#ifdef BOKU_LOG

#include <android/log.h>
#include <dlfcn.h>
#include <elf.h>
#include <fcntl.h>
#include <link.h>
#include <signal.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/uio.h>
#include <ucontext.h>
#include <unistd.h>

#include <atomic>
#include <cerrno>
#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <mutex>

#include "hook_manager.h"

// One file for every writer. Java opens it, writes the header, and owns
// rotation; native appends to the fd Java passes in, with no native queue.
namespace {

constexpr size_t kTagMax = 32;
constexpr size_t kPathMax = 1024;
constexpr size_t kHeaderMax = 256;
constexpr size_t kRowMax = 1024;
constexpr int kPendingMax = 32;
constexpr size_t kPendingLength = 512;
constexpr int kModuleMax = 256;
constexpr size_t kBuildIdMax = 20;
constexpr int kFrameMax = 16;

std::atomic<int> gFd{-1};
std::atomic<bool> gReady{false};
std::atomic<bool> gDebug{false};
std::atomic<uint32_t> gClock{0};
std::atomic<int> gMonth{0};
std::atomic<int> gDayOfMonth{0};
std::atomic<int> gCurrentDay{-1};
std::atomic<int> gHeaderDay{-1};

// Serializes native writers while Java swaps the fd during rotation. The crash
// handler never takes this lock; it writes to the fd it reads atomically.
std::mutex gWrite;

char gPath[kPathMax] = {};
char gHeaderPrefix[kHeaderMax] = {};
char gHeaderSuffix[kHeaderMax] = {};

// Lines produced before Java calls init are kept here and flushed once the fd
// exists, so the library constructor and the menu start are not lost.
char gPending[kPendingMax][kPendingLength] = {};
int gPendingNext = 0;
int gPendingCount = 0;

void copyText(const char* from, char* to, size_t size) {
  if (!from || size == 0) return;
  size_t used = 0;
  while (from[used] && used + 1 < size) {
    to[used] = from[used];
    used++;
  }
  to[used] = '\0';
}

void copyJString(JNIEnv* env, jstring value, char* out, size_t size) {
  out[0] = '\0';
  if (!env || !value) return;
  const char* text = env->GetStringUTFChars(value, nullptr);
  if (!text) {
    env->ExceptionClear();
    return;
  }
  copyText(text, out, size);
  env->ReleaseStringUTFChars(value, text);
}

// Tag is the source file name without the extension: player.cpp -> player.
void tagFromFile(const char* file, char* out, size_t size) {
  const char* base = file ? file : "log";
  const char* slash = strrchr(base, '/');
  if (slash) base = slash + 1;
  const char* dot = strrchr(base, '.');
  size_t length = dot ? static_cast<size_t>(dot - base) : strlen(base);
  if (length == 0) {
    copyText("log", out, size);
    return;
  }
  if (length + 1 > size) length = size - 1;
  memcpy(out, base, length);
  out[length] = '\0';
}

void packClock(const char* text, int day, int month, int dayOfMonth) {
  uint32_t hour = static_cast<uint32_t>((text[0] - '0') * 10 + (text[1] - '0'));
  uint32_t minute =
      static_cast<uint32_t>((text[3] - '0') * 10 + (text[4] - '0'));
  uint32_t second =
      static_cast<uint32_t>((text[6] - '0') * 10 + (text[7] - '0'));
  gClock.store(hour * 3600 + minute * 60 + second + 1,
               std::memory_order_relaxed);
  gMonth.store(month, std::memory_order_relaxed);
  gDayOfMonth.store(dayOfMonth, std::memory_order_relaxed);
  gCurrentDay.store(day, std::memory_order_relaxed);
}

// localtime_r and strftime are not safe in the crash handler. The normal path
// formats the clock once per second and stores it for the crash row.
const char* timeNow() {
  thread_local std::time_t second = 0;
  thread_local char text[16] = {};
  thread_local bool used = false;
  std::time_t now = std::time(nullptr);
  if (!used || now != second) {
    std::tm broken = {};
    localtime_r(&now, &broken);
    std::strftime(text, sizeof(text), "%H:%M:%S", &broken);
    packClock(text, broken.tm_yday, broken.tm_mon + 1, broken.tm_mday);
    second = now;
    used = true;
  }
  return text;
}

// Row builds one line with plain loops so the crash handler never calls
// printf. The normal path may append a formatted message.
struct Row {
  char text[kRowMax] = {};
  size_t used = 0;

  void ch(char value) {
    if (used + 1 < sizeof(text)) text[used++] = value;
  }

  void add(const char* value) {
    if (!value) return;
    while (*value) ch(*value++);
  }

  void number(unsigned long value) {
    char digits[24];
    size_t count = 0;
    do {
      digits[count++] = static_cast<char>('0' + value % 10);
      value /= 10;
    } while (value > 0 && count < sizeof(digits));
    while (count > 0) ch(digits[--count]);
  }

  void signedNumber(long value) {
    if (value < 0) {
      ch('-');
      number(static_cast<unsigned long>(-value));
      return;
    }
    number(static_cast<unsigned long>(value));
  }

  void hex(uintptr_t value) {
    static constexpr char kHex[] = "0123456789abcdef";
    char digits[2 * sizeof(uintptr_t)];
    size_t count = 0;
    do {
      digits[count++] = kHex[value & 0xF];
      value >>= 4;
    } while (value > 0 && count < sizeof(digits));
    add("0x");
    while (count > 0) ch(digits[--count]);
  }

  void hexBytes(const uint8_t* data, size_t size) {
    static constexpr char kHex[] = "0123456789abcdef";
    for (size_t i = 0; i < size; i++) {
      ch(kHex[data[i] >> 4]);
      ch(kHex[data[i] & 0xF]);
    }
  }

  void twoDigits(int value) {
    ch(static_cast<char>('0' + (value / 10) % 10));
    ch(static_cast<char>('0' + value % 10));
  }

  void clock() {
    uint32_t packed = gClock.load(std::memory_order_relaxed);
    if (packed == 0) {
      add("--:--:--");
      return;
    }
    uint32_t second = packed - 1;
    twoDigits(static_cast<int>(second / 3600));
    ch(':');
    twoDigits(static_cast<int>((second / 60) % 60));
    ch(':');
    twoDigits(static_cast<int>(second % 60));
  }

  void flatten() {
    for (size_t i = 0; i < used; i++) {
      if (text[i] == '\n' || text[i] == '\r') text[i] = ' ';
    }
  }

  // Nine spaces put the tree under the first letter of the level column.
  void tree(const char* glyph) {
    add("         ");
    add(glyph);
    add(" ");
  }

  void childTree(const char* glyph) {
    add("             ");
    add(glyph);
    add(" ");
  }

  void endLine() { ch('\n'); }

  const char* terminated() {
    if (used < sizeof(text))
      text[used] = '\0';
    else
      text[sizeof(text) - 1] = '\0';
    return text;
  }

  // A short write would cut the crash block, so every byte is retried here.
  void writeTo(int fd) {
    if (fd < 0 || used == 0) return;
    size_t offset = 0;
    while (offset < used) {
      ssize_t written = write(fd, text + offset, used - offset);
      if (written > 0)
        offset += static_cast<size_t>(written);
      else if (written < 0 && errno == EINTR)
        continue;
      else
        break;
    }
  }
};

void copyComm(char* out, size_t size, long tid) {
  if (size == 0) return;
  out[0] = '\0';
  Row path;
  path.add("/proc/self/task/");
  path.number(static_cast<unsigned long>(tid));
  path.add("/comm");
  int file = open(path.terminated(), O_RDONLY | O_CLOEXEC);
  if (file < 0) return;
  char buffer[64] = {};
  ssize_t readBytes = read(file, buffer, sizeof(buffer) - 1);
  close(file);
  if (readBytes <= 0) return;
  buffer[readBytes] = '\0';
  char* newline = strchr(buffer, '\n');
  if (newline) *newline = '\0';
  copyText(buffer, out, size);
}

void pushPending(const char* row) {
  if (gPendingCount == kPendingMax) {
    gPendingNext = (gPendingNext + 1) % kPendingMax;
    gPendingCount--;
  }
  int slot = (gPendingNext + gPendingCount) % kPendingMax;
  copyText(row, gPending[slot], kPendingLength);
  gPendingCount++;
}

void flushPending(int fd) {
  for (int i = 0; i < gPendingCount; i++) {
    int slot = (gPendingNext + i) % kPendingMax;
    write(fd, gPending[slot], strlen(gPending[slot]));
  }
  gPendingNext = 0;
  gPendingCount = 0;
}

// Called from the normal path and from the crash handler, so it uses Row and
// never printf. The date fields are already stored by the normal clock path.
void writeHeader(int fd, int day) {
  if (gHeaderPrefix[0] != '\0' || gHeaderSuffix[0] != '\0') {
    Row row;
    row.add(gHeaderPrefix);
    row.twoDigits(gMonth.load(std::memory_order_relaxed));
    row.ch('-');
    row.twoDigits(gDayOfMonth.load(std::memory_order_relaxed));
    row.add(gHeaderSuffix);
    row.endLine();
    row.terminated();
    row.writeTo(fd);
  }
  gHeaderDay.store(day, std::memory_order_relaxed);
}

void writeNormal(char level, const char* tag, const char* format,
                 va_list argument) {
  Row row;
  row.add(timeNow());
  row.ch(' ');
  row.ch(level);
  row.ch('/');
  row.add(tag);
  row.add(": ");
  if (row.used + 1 < sizeof(row.text)) {
    int written = vsnprintf(row.text + row.used, sizeof(row.text) - row.used,
                            format, argument);
    if (written > 0) {
      size_t added = static_cast<size_t>(written);
      size_t room = sizeof(row.text) - row.used - 1;
      row.used += added < room ? added : room;
    }
  }
  row.flatten();
  row.endLine();
  row.terminated();

  std::lock_guard<std::mutex> hold(gWrite);
  int fd = gFd.load(std::memory_order_relaxed);
  if (fd < 0) {
    if (!gReady.load(std::memory_order_relaxed)) pushPending(row.text);
    return;
  }
  int today = gCurrentDay.load(std::memory_order_relaxed);
  if (today != gHeaderDay.load(std::memory_order_relaxed))
    writeHeader(fd, today);
  row.writeTo(fd);
  if (gDebug.load(std::memory_order_relaxed)) {
    int priority = ANDROID_LOG_INFO;
    if (level == 'E')
      priority = ANDROID_LOG_ERROR;
    else if (level == 'W')
      priority = ANDROID_LOG_WARN;
    else if (level == 'D')
      priority = ANDROID_LOG_DEBUG;
    __android_log_write(priority, "BK_Native", row.text);
  }
}

// ---------------------------------------------------------------------------
// Module table and crash handler
// ---------------------------------------------------------------------------

struct Module {
  const char* name;
  uintptr_t bias;
  uintptr_t start;
  uintptr_t end;
  uint8_t buildId[kBuildIdMax];
  uint8_t buildIdLength;
};

Module gModules[2][kModuleMax] = {};
std::atomic<int> gModuleCount[2] = {};
std::atomic<int> gModuleActive{0};
int gBuildingSet = 0;
int gBuildingCount = 0;
std::mutex gModuleLock;
std::atomic<bool> gHandlerInstalled{false};

uintptr_t withoutPac(uintptr_t address) {
#if defined(__aarch64__)
  return address & 0x0000FFFFFFFFFFFFull;
#else
  return address;
#endif
}

bool safeReadBuffer(uintptr_t address, void* out, size_t size) {
  struct iovec local = {out, size};
  struct iovec remote = {reinterpret_cast<void*>(address), size};
  long readBytes =
      syscall(SYS_process_vm_readv, getpid(), &local, 1, &remote, 1, 0);
  return readBytes == static_cast<long>(size);
}

bool safeReadWord(uintptr_t address, uintptr_t* out) {
  return safeReadBuffer(address, out, sizeof(*out));
}

void readBuildId(const dl_phdr_info* info, Module* module) {
  for (int i = 0; i < info->dlpi_phnum; i++) {
    const ElfW(Phdr)& header = info->dlpi_phdr[i];
    if (header.p_type != PT_NOTE) continue;
    uintptr_t cursor = info->dlpi_addr + header.p_vaddr;
    size_t remaining = header.p_memsz;
    while (remaining >= sizeof(ElfW(Nhdr))) {
      ElfW(Nhdr) note = {};
      if (!safeReadBuffer(cursor, &note, sizeof(note))) return;
      size_t nameSize = (note.n_namesz + 3u) & ~static_cast<size_t>(3u);
      size_t descSize = (note.n_descsz + 3u) & ~static_cast<size_t>(3u);
      size_t total = sizeof(note) + nameSize + descSize;
      if (total > remaining) return;
      if (note.n_type == NT_GNU_BUILD_ID && note.n_namesz == 4 &&
          note.n_descsz > 0) {
        char owner[4] = {};
        if (!safeReadBuffer(cursor + sizeof(note), owner, sizeof(owner)))
          return;
        if (memcmp(owner, "GNU", sizeof(owner)) == 0) {
          size_t take = note.n_descsz < sizeof(module->buildId)
                            ? note.n_descsz
                            : sizeof(module->buildId);
          if (!safeReadBuffer(cursor + sizeof(note) + nameSize, module->buildId,
                              take))
            return;
          module->buildIdLength = static_cast<uint8_t>(take);
          return;
        }
      }
      cursor += total;
      remaining -= total;
    }
  }
}

int collectModule(struct dl_phdr_info* info, size_t, void*) {
  if (!info->dlpi_name || info->dlpi_name[0] == '\0') return 0;
  if (gBuildingCount >= kModuleMax) return 1;
  uintptr_t start = UINTPTR_MAX;
  uintptr_t end = 0;
  for (int i = 0; i < info->dlpi_phnum; i++) {
    const ElfW(Phdr)& header = info->dlpi_phdr[i];
    if (header.p_type != PT_LOAD || (header.p_flags & PF_X) == 0) continue;
    uintptr_t low = info->dlpi_addr + header.p_vaddr;
    uintptr_t high = low + header.p_memsz;
    if (low < start) start = low;
    if (high > end) end = high;
  }
  if (end <= start) return 0;
  Module* module = &gModules[gBuildingSet][gBuildingCount];
  const char* slash = strrchr(info->dlpi_name, '/');
  module->name = slash ? slash + 1 : info->dlpi_name;
  module->bias = info->dlpi_addr;
  module->start = start;
  module->end = end;
  module->buildIdLength = 0;
  readBuildId(info, module);
  gBuildingCount++;
  return 0;
}

const Module* moduleFor(uintptr_t address) {
  int set = gModuleActive.load(std::memory_order_acquire);
  int count = gModuleCount[set].load(std::memory_order_relaxed);
  address = withoutPac(address);
  for (int i = 0; i < count; i++) {
    const Module* module = &gModules[set][i];
    if (address >= module->start && address < module->end) return module;
  }
  return nullptr;
}

void addModule(Row* row, uintptr_t address) {
  const Module* module = moduleFor(address);
  if (!module) {
    row->add("?");
    return;
  }
  row->add(module->name);
  row->add("+");
  row->hex(withoutPac(address) - module->bias);
}

const char* signalName(int number) {
  switch (number) {
    case SIGSEGV:
      return "SIGSEGV";
    case SIGBUS:
      return "SIGBUS";
    case SIGILL:
      return "SIGILL";
    case SIGABRT:
      return "SIGABRT";
    case SIGFPE:
      return "SIGFPE";
    default:
      return "UNKNOWN";
  }
}

struct SlotSignal {
  int number;
  struct sigaction old;
};

SlotSignal gSlots[] = {
    {SIGSEGV, {}}, {SIGBUS, {}}, {SIGILL, {}}, {SIGABRT, {}}, {SIGFPE, {}},
};

// Cleared by the crash handler before it returns. A second fault inside the
// handler then falls through to the previous handler instead of recursing.
std::atomic_flag gInCrash{};

// Probes: abort() and __stack_chk_fail() never name their caller in the signal
// context, so the caller is recorded before the libc function runs.
std::atomic<uintptr_t> gAbortCaller{0};
std::atomic<uintptr_t> gStackCheckCaller{0};
void* gAbortOriginal = nullptr;
void* gStackCheckOriginal = nullptr;
char gAbortMessage[256] = {};
void* gAbortMessageOriginal = nullptr;

using FatalFunction = void (*)(void);

void probeAbort() {
  gAbortCaller.store(reinterpret_cast<uintptr_t>(__builtin_return_address(0)),
                     std::memory_order_relaxed);
  auto original = reinterpret_cast<FatalFunction>(gAbortOriginal);
  if (original) original();
  _exit(127);
}

void probeStackCheck() {
  gStackCheckCaller.store(
      reinterpret_cast<uintptr_t>(__builtin_return_address(0)),
      std::memory_order_relaxed);
  auto original = reinterpret_cast<FatalFunction>(gStackCheckOriginal);
  if (original) original();
  _exit(127);
}

void probeAbortMessage(const char* message) {
  if (message) {
    size_t used = 0;
    while (message[used] && used + 1 < sizeof(gAbortMessage)) {
      gAbortMessage[used] = message[used];
      used++;
    }
    gAbortMessage[used] = '\0';
  }
  auto original =
      reinterpret_cast<void (*)(const char*)>(gAbortMessageOriginal);
  if (original) original(message);
}

void chainSignal(int number) {
  for (SlotSignal& slot : gSlots) {
    if (slot.number == number) {
      sigaction(number, &slot.old, nullptr);
      break;
    }
  }
  raise(number);
  _exit(128 + number);
}

void handleCrash(int number, siginfo_t* info, void* context) {
  if (gInCrash.test_and_set(std::memory_order_acquire)) chainSignal(number);

  auto* machine = static_cast<ucontext_t*>(context);
  uintptr_t pc = static_cast<uintptr_t>(machine->uc_mcontext.pc);
  uintptr_t lr = static_cast<uintptr_t>(machine->uc_mcontext.regs[30]);
  uintptr_t sp = static_cast<uintptr_t>(machine->uc_mcontext.sp);
  uintptr_t fault = reinterpret_cast<uintptr_t>(info ? info->si_addr : nullptr);
  int code = info ? info->si_code : 0;
  long tid = syscall(SYS_gettid);
  int fd = gFd.load(std::memory_order_relaxed);

  // The normal clock path stores the date, so the handler never calls
  // localtime_r. A new day repeats the header before the crash block.
  int today = gCurrentDay.load(std::memory_order_relaxed);
  if (today >= 0 && today != gHeaderDay.load(std::memory_order_relaxed))
    writeHeader(fd, today);

  char comm[64] = {};
  copyComm(comm, sizeof(comm), tid);

  Row row;
  row.clock();
  row.add(" F/CRASH: ");
  row.add(signalName(number));
  row.add(" at ");
  row.hex(fault);
  row.add(" (code ");
  row.signedNumber(code);
  row.add(") thread=");
  if (comm[0])
    row.add(comm);
  else
    row.number(static_cast<unsigned long>(tid));
  row.endLine();
  row.writeTo(fd);

  row = Row();
  row.tree("├");
  row.add("fault ");
  row.hex(fault);
  const Module* crashModule = moduleFor(fault);
  if (crashModule) {
    row.add(" in ");
    addModule(&row, fault);
    if (crashModule->buildIdLength > 0) {
      row.add(" (build-id ");
      row.hexBytes(crashModule->buildId, crashModule->buildIdLength);
      row.ch(')');
    }
  } else {
    row.add(" (unmapped)");
  }
  row.endLine();
  row.writeTo(fd);

  row = Row();
  row.tree("├");
  row.add("pc ");
  row.hex(pc);
  row.add(" in ");
  addModule(&row, pc);
  if (lr) {
    row.add(" · lr ");
    row.hex(lr);
    row.add(" in ");
    addModule(&row, lr);
  }
  row.endLine();
  row.writeTo(fd);

  row = Row();
  row.tree("├");
  row.add("registers x0=");
  row.hex(static_cast<uintptr_t>(machine->uc_mcontext.regs[0]));
  row.add(" x1=");
  row.hex(static_cast<uintptr_t>(machine->uc_mcontext.regs[1]));
  row.add(" x2=");
  row.hex(static_cast<uintptr_t>(machine->uc_mcontext.regs[2]));
  row.add(" x8=");
  row.hex(static_cast<uintptr_t>(machine->uc_mcontext.regs[8]));
  row.add(" sp=");
  row.hex(sp);
  row.endLine();
  row.writeTo(fd);

  uintptr_t abortCaller = gAbortCaller.load(std::memory_order_relaxed);
  if (abortCaller) {
    row = Row();
    row.tree("├");
    row.add("abort caller ");
    addModule(&row, abortCaller);
    row.endLine();
    row.writeTo(fd);
  }
  uintptr_t stackCaller = gStackCheckCaller.load(std::memory_order_relaxed);
  if (stackCaller) {
    row = Row();
    row.tree("├");
    row.add("stack check caller ");
    addModule(&row, stackCaller);
    row.endLine();
    row.writeTo(fd);
  }
  if (gAbortMessage[0]) {
    row = Row();
    row.tree("├");
    row.add("abort message ");
    row.add(gAbortMessage);
    row.endLine();
    row.writeTo(fd);
  }

  row = Row();
  row.tree("└");
  row.add("stack");
  row.endLine();
  row.writeTo(fd);

  // Only words that sit inside an executable segment are printed. Reads use
  // process_vm_readv so a stale stack word cannot fault the handler again.
  uintptr_t frames[kFrameMax] = {};
  int frameCount = 0;
  for (int i = 0; i < 512 && frameCount < kFrameMax; i++) {
    uintptr_t candidate = 0;
    if (!safeReadWord(sp + static_cast<uintptr_t>(i) * sizeof(uintptr_t),
                      &candidate))
      break;
    candidate = withoutPac(candidate);
    if (!candidate || !moduleFor(candidate)) continue;
    bool seen = false;
    for (int j = 0; j < frameCount; j++) {
      if (frames[j] == candidate) seen = true;
    }
    if (!seen) frames[frameCount++] = candidate;
  }
  if (frameCount == 0) {
    row = Row();
    row.childTree("└");
    row.add("no executable frame in range");
    row.endLine();
    row.writeTo(fd);
  } else {
    for (int i = 0; i < frameCount; i++) {
      row = Row();
      row.childTree(i + 1 == frameCount ? "└" : "├");
      addModule(&row, frames[i]);
      row.endLine();
      row.writeTo(fd);
    }
  }
  chainSignal(number);
}

}  // namespace

// ---------------------------------------------------------------------------
// Public native API
// ---------------------------------------------------------------------------

const char* logFilePath() { return gPath[0] ? gPath : nullptr; }

void printLog(char level, const char* file, const char* format, ...) {
  char tag[kTagMax] = {};
  tagFromFile(file, tag, sizeof(tag));
  va_list argument;
  va_start(argument, format);
  writeNormal(level, tag, format, argument);
  va_end(argument);
}

void refreshModules() {
  std::lock_guard<std::mutex> hold(gModuleLock);
  int active = gModuleActive.load(std::memory_order_relaxed);
  gBuildingSet = 1 - active;
  gBuildingCount = 0;
  dl_iterate_phdr(collectModule, nullptr);
  gModuleCount[gBuildingSet].store(gBuildingCount, std::memory_order_release);
  gModuleActive.store(gBuildingSet, std::memory_order_release);
}

void installCrashLog() {
  refreshModules();
  // The main thread owns an alternate signal stack, so a stack overflow still
  // leaves room to write the crash block.
  static unsigned char gAltStack[64 * 1024] __attribute__((aligned(16)));
  if (!gHandlerInstalled.exchange(true, std::memory_order_acq_rel)) {
    stack_t stack = {};
    stack.ss_sp = gAltStack;
    stack.ss_size = sizeof(gAltStack);
    stack.ss_flags = 0;
    sigaltstack(&stack, nullptr);
  }

  for (SlotSignal& slot : gSlots) {
    struct sigaction action = {};
    action.sa_sigaction = handleCrash;
    action.sa_flags = SA_SIGINFO | SA_ONSTACK;
    sigemptyset(&action.sa_mask);
    for (SlotSignal& other : gSlots) sigaddset(&action.sa_mask, other.number);
    struct sigaction previous = {};
    sigaction(slot.number, &action, &previous);
    // init() runs before Unity installs its handler, so the worker calls
    // this again to chain to Unity instead of the default action. Never
    // chain to this handler.
    if (previous.sa_sigaction != handleCrash) slot.old = previous;
  }
}

void installCrashProbe() {
  void* abortAddress = dlsym(RTLD_DEFAULT, "abort");
  installProbeHook(abortAddress, reinterpret_cast<void*>(probeAbort),
                   &gAbortOriginal, "abort");
  void* stackAddress = dlsym(RTLD_DEFAULT, "__stack_chk_fail");
  installProbeHook(stackAddress, reinterpret_cast<void*>(probeStackCheck),
                   &gStackCheckOriginal, "__stack_chk_fail");
  void* messageAddress = dlsym(RTLD_DEFAULT, "android_set_abort_message");
  installProbeHook(messageAddress, reinterpret_cast<void*>(probeAbortMessage),
                   &gAbortMessageOriginal, "android_set_abort_message");
}

void logNativeInit(JNIEnv* env, jclass, jstring path, jstring headerPrefix,
                   jstring headerSuffix, jboolean debug) {
  gDebug.store(debug == JNI_TRUE, std::memory_order_relaxed);
  if (!env || !path) return;
  if (gReady.load(std::memory_order_acquire)) return;
  char pathBuffer[kPathMax] = {};
  copyJString(env, path, pathBuffer, sizeof(pathBuffer));
  if (!pathBuffer[0]) return;

  int fd = open(pathBuffer, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0666);
  if (fd < 0) return;
  fchmod(fd, 0666);

  std::time_t now = std::time(nullptr);
  std::tm broken = {};
  localtime_r(&now, &broken);

  {
    std::lock_guard<std::mutex> hold(gWrite);
    if (gReady.load(std::memory_order_relaxed)) {
      close(fd);
      return;
    }
    copyText(pathBuffer, gPath, sizeof(gPath));
    char prefix[kHeaderMax] = {};
    char suffix[kHeaderMax] = {};
    copyJString(env, headerPrefix, prefix, sizeof(prefix));
    copyJString(env, headerSuffix, suffix, sizeof(suffix));
    copyText(prefix, gHeaderPrefix, sizeof(gHeaderPrefix));
    copyText(suffix, gHeaderSuffix, sizeof(gHeaderSuffix));
    gMonth.store(broken.tm_mon + 1, std::memory_order_relaxed);
    gDayOfMonth.store(broken.tm_mday, std::memory_order_relaxed);
    gCurrentDay.store(broken.tm_yday, std::memory_order_relaxed);
    // Java wrote the header before this call, so no header repeats.
    gHeaderDay.store(broken.tm_yday, std::memory_order_relaxed);
    gFd.store(fd, std::memory_order_release);
    gReady.store(true, std::memory_order_release);
    flushPending(fd);
  }
  // Installed before ShadowHook and before the first hook. The fd is already
  // open, so a crash from here on lands in the file.
  installCrashLog();
}

void logNativeCloseForRotation(JNIEnv*, jclass) {
  std::lock_guard<std::mutex> hold(gWrite);
  int fd = gFd.exchange(-1, std::memory_order_acq_rel);
  if (fd >= 0) close(fd);
}

void logNativeReopen(JNIEnv* env, jclass, jstring path) {
  if (!env || !path) return;
  char pathBuffer[kPathMax] = {};
  copyJString(env, path, pathBuffer, sizeof(pathBuffer));
  if (!pathBuffer[0]) return;
  int fd = open(pathBuffer, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0666);
  if (fd < 0) return;
  fchmod(fd, 0666);
  std::lock_guard<std::mutex> hold(gWrite);
  int previous = gFd.exchange(fd, std::memory_order_acq_rel);
  if (previous >= 0) close(previous);
  std::time_t now = std::time(nullptr);
  std::tm broken = {};
  localtime_r(&now, &broken);
  gMonth.store(broken.tm_mon + 1, std::memory_order_relaxed);
  gDayOfMonth.store(broken.tm_mday, std::memory_order_relaxed);
  gCurrentDay.store(broken.tm_yday, std::memory_order_relaxed);
  // Java wrote the header for the new file, so it does not repeat here.
  gHeaderDay.store(broken.tm_yday, std::memory_order_relaxed);
  gReady.store(true, std::memory_order_release);
}

void logNativeDebugCrash(JNIEnv*, jclass, jint type) {
  if (!gDebug.load(std::memory_order_relaxed)) return;
  switch (type) {
    case 1: {
      volatile int* address =
          reinterpret_cast<volatile int*>(static_cast<uintptr_t>(1));
      *address = 1;
      break;
    }
    case 2: {
      abort();
      break;
    }
    case 3: {
      volatile int zero = 0;
      volatile int value = 1 / zero;
      (void)value;
      break;
    }
    default:
      break;
  }
}

#else

// log.h provides no-op stubs; this keeps the translation unit non-empty.
static_assert(true, "");

#endif
