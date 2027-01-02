// Copyright (c) 2021-2026 ByteDance Inc.
//
// Permission is hereby granted, free of charge, to any person obtaining a copy
// of this software and associated documentation files (the "Software"), to deal
// in the Software without restriction, including without limitation the rights
// to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
// copies of the Software, and to permit persons to whom the Software is
// furnished to do so, subject to the following conditions:
//
// The above copyright notice and this permission notice shall be included in all
// copies or substantial portions of the Software.
//
// THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
// IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
// FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
// AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
// LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
// OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
// SOFTWARE.
//

// kihook is Kibox's renamed vendor copy of ByteDance's ShadowHook. The
// original project is credited to all its contributors; before ShadowHook was
// open sourced in February 2022, it was developed by the following developers
// from ByteDance's App Health Team:
//
// Kelun Cai (caikelun@bytedance.com)
// Pengying Xu (xupengying@bytedance.com)
//

#ifndef KIBOX_KIHOOK_H
#define KIBOX_KIHOOK_H

#include <link.h>
#include <stdbool.h>
#include <stdint.h>

#define KIHOOK_VERSION "2.0.1"

#define KIHOOK_ERRNO_OK                     0
#define KIHOOK_ERRNO_PENDING                1
#define KIHOOK_ERRNO_UNINIT                 2
#define KIHOOK_ERRNO_INVALID_ARG            3
#define KIHOOK_ERRNO_OOM                    4
#define KIHOOK_ERRNO_MPROT                  5
#define KIHOOK_ERRNO_WRITE_CRASH            6
#define KIHOOK_ERRNO_INIT_ERRNO             7
#define KIHOOK_ERRNO_INIT_SIGSEGV           8
#define KIHOOK_ERRNO_INIT_SIGBUS            9
#define KIHOOK_ERRNO_INTERCEPT_DUP          10
#define KIHOOK_ERRNO_INIT_SAFE              11
#define KIHOOK_ERRNO_INIT_LINKER            12
#define KIHOOK_ERRNO_INIT_HUB               13
#define KIHOOK_ERRNO_HUB_CREAT              14
#define KIHOOK_ERRNO_MONITOR_DLOPEN         15
#define KIHOOK_ERRNO_HOOK_UNIQUE_DUP        16
#define KIHOOK_ERRNO_HOOK_DLOPEN_CRASH      17
#define KIHOOK_ERRNO_HOOK_DLSYM             18
#define KIHOOK_ERRNO_HOOK_DLSYM_CRASH       19
#define KIHOOK_ERRNO_HOOK_DUP               20
#define KIHOOK_ERRNO_HOOK_DLADDR_CRASH      21
#define KIHOOK_ERRNO_HOOK_DLINFO            22
#define KIHOOK_ERRNO_HOOK_SYMSZ             23
#define KIHOOK_ERRNO_HOOK_ENTER             24
#define KIHOOK_ERRNO_HOOK_REWRITE_CRASH     25
#define KIHOOK_ERRNO_HOOK_REWRITE_FAILED    26
#define KIHOOK_ERRNO_UNHOOK_NOTFOUND        27
#define KIHOOK_ERRNO_UNHOOK_CMP_CRASH       28
#define KIHOOK_ERRNO_UNHOOK_TRAMPO_MISMATCH 29
#define KIHOOK_ERRNO_UNHOOK_EXIT_MISMATCH   30
#define KIHOOK_ERRNO_UNHOOK_EXIT_CRASH      31
#define KIHOOK_ERRNO_UNHOOK_ON_ERROR        32
#define KIHOOK_ERRNO_UNHOOK_ON_UNFINISHED   33
#define KIHOOK_ERRNO_ELF_ARCH_MISMATCH      34
#define KIHOOK_ERRNO_LINKER_ARCH_MISMATCH   35
#define KIHOOK_ERRNO_DUP                    36
#define KIHOOK_ERRNO_NOT_FOUND              37
#define KIHOOK_ERRNO_NOT_SUPPORT            38
#define KIHOOK_ERRNO_INIT_TASK              39
#define KIHOOK_ERRNO_HOOK_ISLAND_EXIT       40
#define KIHOOK_ERRNO_HOOK_ISLAND_ENTER      41
#define KIHOOK_ERRNO_HOOK_ISLAND_REWRITE    42
#define KIHOOK_ERRNO_MODE_CONFLICT          43
#define KIHOOK_ERRNO_HOOK_MULTI_DUP         44
#define KIHOOK_ERRNO_DISABLED               45

#ifdef __cplusplus
extern "C" {
#endif

const char *kihook_get_version(void);

// init
typedef enum {
  // The same address can be hooked multiple times (with proxies management, avoid recursion)
  KIHOOK_MODE_SHARED = 0,
  // The same address can only be hooked once
  KIHOOK_MODE_UNIQUE = 1,
  // The same address can be hooked multiple times
  KIHOOK_MODE_MULTI = 2
} kihook_mode_t;
int kihook_init(kihook_mode_t default_mode, bool debuggable);
int kihook_get_init_errno(void);

// get and set attributes
#define KIHOOK_IS_SHARED_MODE (KIHOOK_MODE_SHARED == kihook_get_mode())
#define KIHOOK_IS_UNIQUE_MODE (KIHOOK_MODE_UNIQUE == kihook_get_mode())
#define KIHOOK_IS_MULTI_MODE  (KIHOOK_MODE_MULTI == kihook_get_mode())
kihook_mode_t kihook_get_mode(void);
bool kihook_get_debuggable(void);
void kihook_set_debuggable(bool debuggable);
bool kihook_get_recordable(void);
void kihook_set_recordable(bool recordable);
bool kihook_get_disable(void);
void kihook_set_disable(bool disable);

// get error-number and error message
int kihook_get_errno(void);
const char *kihook_to_errmsg(int error_number);

// hook and unhook
typedef void (*kihook_hooked_t)(int error_number, const char *lib_name, const char *sym_name,
                                    void *sym_addr, void *new_addr, void *orig_addr, void *arg);
void *kihook_hook_func_addr(void *func_addr, void *new_addr, void **orig_addr);
void *kihook_hook_sym_addr(void *sym_addr, void *new_addr, void **orig_addr);
void *kihook_hook_sym_name(const char *lib_name, const char *sym_name, void *new_addr, void **orig_addr);
void *kihook_hook_sym_name_callback(const char *lib_name, const char *sym_name, void *new_addr,
                                        void **orig_addr, kihook_hooked_t hooked, void *hooked_arg);
int kihook_unhook(void *stub);

// hook with flags
#define KIHOOK_HOOK_DEFAULT          0  // 0b0000
#define KIHOOK_HOOK_WITH_SHARED_MODE 1  // 0b0001
#define KIHOOK_HOOK_WITH_UNIQUE_MODE 2  // 0b0010
#define KIHOOK_HOOK_WITH_MULTI_MODE  4  // 0b0100
#define KIHOOK_HOOK_RECORD           8  // 0b1000
void *kihook_hook_func_addr_2(void *func_addr, void *new_addr, void **orig_addr, uint32_t flags,
                                  ... /* char *record_lib_name, char *record_sym_name */);
void *kihook_hook_sym_addr_2(void *sym_addr, void *new_addr, void **orig_addr, uint32_t flags,
                                 ... /* char *record_lib_name, char *record_sym_name */);
void *kihook_hook_sym_name_2(const char *lib_name, const char *sym_name, void *new_addr, void **orig_addr,
                                 uint32_t flags);
void *kihook_hook_sym_name_callback_2(const char *lib_name, const char *sym_name, void *new_addr,
                                          void **orig_addr, uint32_t flags, kihook_hooked_t hooked,
                                          void *hooked_arg);

// intercept and unintercept
typedef union {
#if defined(__aarch64__)
  __uint128_t q;
#endif
  uint64_t d[2];
  uint32_t s[4];
  uint16_t h[8];
  uint8_t b[16];
} kihook_vreg_t;

#if defined(__aarch64__)
typedef struct {
  uint64_t regs[31];  // x0-x30
  uint64_t sp;
  uint64_t pc;
  uint64_t pstate;
  kihook_vreg_t vregs[32];  // q0-q31
  uint64_t fpsr;
  uint64_t fpcr;
} kihook_cpu_context_t;
#elif defined(__arm__)
typedef struct {
  uint32_t regs[16];  // r0-r15
  uint32_t cpsr;
  uint32_t fpscr;
  // (1) NEON, VFPv4, VFPv3-D32: q0-q15(d0-d31)
  // (2) VFPv3-D16: q0-q7(d0-d15)
  kihook_vreg_t vregs[16];
} kihook_cpu_context_t;
#endif

#define KIHOOK_INTERCEPT_DEFAULT                0  // 0b000
#define KIHOOK_INTERCEPT_WITH_FPSIMD_READ_ONLY  1  // 0b001
#define KIHOOK_INTERCEPT_WITH_FPSIMD_WRITE_ONLY 2  // 0b010
#define KIHOOK_INTERCEPT_WITH_FPSIMD_READ_WRITE 3  // 0b011
#define KIHOOK_INTERCEPT_RECORD                 4  // 0b100
typedef void (*kihook_interceptor_t)(kihook_cpu_context_t *cpu_context, void *data);
typedef void (*kihook_intercepted_t)(int error_number, const char *lib_name, const char *sym_name,
                                         void *sym_addr, kihook_interceptor_t pre, void *data, void *arg);
void *kihook_intercept_instr_addr(void *instr_addr, kihook_interceptor_t pre, void *data,
                                      uint32_t flags, ... /* char *record_lib_name, char *record_sym_name */);
void *kihook_intercept_func_addr(void *func_addr, kihook_interceptor_t pre, void *data,
                                     uint32_t flags, ... /* char *record_lib_name, char *record_sym_name */);
void *kihook_intercept_sym_addr(void *sym_addr, kihook_interceptor_t pre, void *data, uint32_t flags,
                                    ... /* char *record_lib_name, char *record_sym_name */);
void *kihook_intercept_sym_name(const char *lib_name, const char *sym_name, kihook_interceptor_t pre,
                                    void *data, uint32_t flags);
void *kihook_intercept_sym_name_callback(const char *lib_name, const char *sym_name,
                                             kihook_interceptor_t pre, void *data, uint32_t flags,
                                             kihook_intercepted_t intercepted, void *intercepted_arg);
int kihook_unintercept(void *stub);

// get operation records
#define KIHOOK_RECORD_ITEM_ALL             0xFFFFFFFF
#define KIHOOK_RECORD_ITEM_TIMESTAMP       (1 << 0)
#define KIHOOK_RECORD_ITEM_CALLER_LIB_NAME (1 << 1)
#define KIHOOK_RECORD_ITEM_OP              (1 << 2)
#define KIHOOK_RECORD_ITEM_LIB_NAME        (1 << 3)
#define KIHOOK_RECORD_ITEM_SYM_NAME        (1 << 4)
#define KIHOOK_RECORD_ITEM_SYM_ADDR        (1 << 5)
#define KIHOOK_RECORD_ITEM_NEW_ADDR        (1 << 6)
#define KIHOOK_RECORD_ITEM_BACKUP_LEN      (1 << 7)
#define KIHOOK_RECORD_ITEM_ERRNO           (1 << 8)
#define KIHOOK_RECORD_ITEM_STUB            (1 << 9)
#define KIHOOK_RECORD_ITEM_FLAGS           (1 << 10)
#define KIHOOK_RECORD_ITEM_TRACE           (1 << 11)
char *kihook_get_records(uint32_t item_flags);
void kihook_dump_records(int fd, uint32_t item_flags);

// helper functions for "get symbol-address from library-name and symbol-name"
void *kihook_dlopen(const char *lib_name);
void kihook_dlclose(void *handle);
void *kihook_dlsym(void *handle, const char *sym_name);
void *kihook_dlsym_dynsym(void *handle, const char *sym_name);
void *kihook_dlsym_symtab(void *handle, const char *sym_name);

// register and unregister callbacks for executing dynamic library's .init .init_array / .fini .fini_array
typedef void (*kihook_dl_info_t)(struct dl_phdr_info *info, size_t size, void *data);
int kihook_register_dl_init_callback(kihook_dl_info_t pre, kihook_dl_info_t post, void *data);
int kihook_unregister_dl_init_callback(kihook_dl_info_t pre, kihook_dl_info_t post, void *data);
int kihook_register_dl_fini_callback(kihook_dl_info_t pre, kihook_dl_info_t post, void *data);
int kihook_unregister_dl_fini_callback(kihook_dl_info_t pre, kihook_dl_info_t post, void *data);

// for internal use
void *kihook_get_prev_func(void *func);
void kihook_pop_stack(void *return_address);
void kihook_allow_reentrant(void *return_address);
void kihook_disallow_reentrant(void *return_address);
void *kihook_get_return_address(void);

#ifdef __cplusplus
}
#endif

// call previous function in proxy-function
#ifdef __cplusplus
#define KIHOOK_CALL_PREV(func, ...) \
  ((decltype(&(func)))kihook_get_prev_func((void *)(func)))(__VA_ARGS__)
#else
#define KIHOOK_CALL_PREV(func, func_sig, ...) \
  ((func_sig)kihook_get_prev_func((void *)(func)))(__VA_ARGS__)
#endif

// pop stack in proxy-function (for C/C++)
#define KIHOOK_POP_STACK() kihook_pop_stack(__builtin_return_address(0))

// pop stack in proxy-function (for C++ only)
#ifdef __cplusplus
class KihookStackScope {
 public:
  KihookStackScope(void *return_address) : return_address_(return_address) {}
  ~KihookStackScope() {
    kihook_pop_stack(return_address_);
  }

 private:
  void *return_address_;
};
#define KIHOOK_STACK_SCOPE() KihookStackScope kihook_stack_scope_obj(__builtin_return_address(0))
#endif

// allow reentrant of the current proxy-function
#define KIHOOK_ALLOW_REENTRANT() kihook_allow_reentrant(__builtin_return_address(0))

// disallow reentrant of the current proxy-function
#define KIHOOK_DISALLOW_REENTRANT() kihook_disallow_reentrant(__builtin_return_address(0))

// get return address in proxy-function
#define KIHOOK_RETURN_ADDRESS() kihook_get_return_address()

#endif
