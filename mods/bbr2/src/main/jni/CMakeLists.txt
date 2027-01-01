cmake_minimum_required(VERSION 3.20)
project(bbr2 C CXX)
enable_language(ASM)

set(BBR2_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/bbr2")
set(BBR2_BUILD_COMMIT "dev" CACHE STRING "Build commit shown in the log")
string(LENGTH "${BBR2_BUILD_COMMIT}" BBR2_BUILD_COMMIT_LEN)
if(BBR2_BUILD_COMMIT_LEN GREATER 7)
  string(SUBSTRING "${BBR2_BUILD_COMMIT}" 0 7 BBR2_BUILD_COMMIT_SHORT)
else()
  set(BBR2_BUILD_COMMIT_SHORT "${BBR2_BUILD_COMMIT}")
endif()

# Every source in the menu target is C++20. The vendored ShadowHook archive
# keeps the C11 dialect it pins on its own target.
set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)
endif()

if(NOT DEFINED ANDROID_ABI OR NOT ANDROID_ABI MATCHES "^arm64-v8a$")
  message(FATAL_ERROR
    "Unsupported or missing ANDROID_ABI='${ANDROID_ABI}'. "
    "Use the NDK toolchain file with arm64-v8a.")
endif()

# ShadowHook is vendored as source (v2.0.1) and built into libbbr2mod.so as a
# static archive. Upstream only publishes a shared library through Prefab, but
# this mod ships as one .so inside its .kmod package; the static build keeps
# that contract and avoids a second libshadowhook.so in the game process.
set(SHADOWHOOK_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../third_party/shadowhook")
if(NOT EXISTS "${SHADOWHOOK_DIR}/shadowhook.c")
  message(FATAL_ERROR "ShadowHook sources not found in ${SHADOWHOOK_DIR}")
endif()
file(GLOB SHADOWHOOK_SOURCES CONFIGURE_DEPENDS
  "${SHADOWHOOK_DIR}/*.c"
  "${SHADOWHOOK_DIR}/arch/arm64/*.c"
  "${SHADOWHOOK_DIR}/arch/arm64/*.S"
  "${SHADOWHOOK_DIR}/common/*.c"
  "${SHADOWHOOK_DIR}/third_party/*/*.c")
# sh_jni.c defines a JNI_OnLoad and a Java API this mod does not use.
list(FILTER SHADOWHOOK_SOURCES EXCLUDE REGEX "/sh_jni\\.c$")
add_library(shadowhook STATIC ${SHADOWHOOK_SOURCES})
set_target_properties(shadowhook PROPERTIES
  POSITION_INDEPENDENT_CODE ON
  C_VISIBILITY_PRESET hidden)
target_compile_features(shadowhook PRIVATE c_std_11)
# The same size-oriented flags as upstream, minus -Weverything -Werror. Stack
# protection is off because the crash probe hooks __stack_chk_fail and the hook
# engine must never call into that proxy from its own frames.
target_compile_options(shadowhook PRIVATE
  -Os
  -funwind-tables
  -fno-stack-protector
  -fno-ident
  -ffunction-sections
  -fdata-sections)
target_include_directories(shadowhook PRIVATE
  "${SHADOWHOOK_DIR}"
  "${SHADOWHOOK_DIR}/include"
  "${SHADOWHOOK_DIR}/arch/arm64"
  "${SHADOWHOOK_DIR}/common"
  "${SHADOWHOOK_DIR}/third_party/xdl"
  "${SHADOWHOOK_DIR}/third_party/bsd"
  "${SHADOWHOOK_DIR}/third_party/lss")

# File logging is on by default; -DBBR2_LOG=OFF drops it for the smallest .so.
option(BBR2_LOG "Enable file logging" ON)

# ShadowHook debug logs go to logcat with tag "shadowhook_tag". They are
# expensive, so keep them off unless a build is being diagnosed.
option(BBR2_HOOK_DEBUG "Enable ShadowHook debug logs" OFF)

# Menu side of the template: Java bridge, feature list and the native start entry.
set(MENU_SOURCES
  menu/feature_list.cpp
  menu/menu.cpp
  menu/jni.cpp
  menu/setup.cpp
  includes/utils.cpp
)

# Ported mod. Entry point, platform bridge, shared services and hooks.
set(MOD_SOURCES
  "${BBR2_ROOT}/main.cpp"
  "${BBR2_ROOT}/feature_flags.cpp"
  "${BBR2_ROOT}/feature_registry.cpp"
  "${BBR2_ROOT}/jni_bridge.cpp"
  "${BBR2_ROOT}/jni_cache.cpp"
  "${BBR2_ROOT}/jni_util.cpp"
  "${BBR2_ROOT}/log.cpp"
  "${BBR2_ROOT}/toast.cpp"
  "${BBR2_ROOT}/hook_manager.cpp"
  "${BBR2_ROOT}/info.cpp"
  "${BBR2_ROOT}/hooks.cpp"
)

add_library(bbr2 SHARED
  ${MENU_SOURCES}
  ${MOD_SOURCES}
)

target_include_directories(bbr2 PRIVATE
  "${CMAKE_CURRENT_SOURCE_DIR}"
  "${CMAKE_CURRENT_SOURCE_DIR}/includes"
  "${BBR2_ROOT}"
  "${SHADOWHOOK_DIR}/include"
)

# Every hook signature has to keep parameters it does not read, so unused
# parameters are exempt; every other warning is fatal. Only the mod sources
# are held to this: the menu template is upstream code.
set_source_files_properties(${MOD_SOURCES} PROPERTIES
  COMPILE_OPTIONS "-Wall;-Wextra;-Wshadow;-Wno-unused-parameter;-Werror")
set_source_files_properties(${MENU_SOURCES} PROPERTIES COMPILE_OPTIONS "-w")

# Size and codegen: no exceptions or RTTI, one section per function and data
# item so the linker can drop what no hook reaches. Unwind tables stay on: a
# managed exception the game itself catches has to be able to pass through a
# hook frame, and a frame without CFI would abort the process instead.
target_compile_options(bbr2 PRIVATE
  -Oz
  -flto
  -fno-exceptions
  -fno-rtti
  -funwind-tables
  -fno-stack-protector
  -fno-ident
  -fomit-frame-pointer
  -ffunction-sections
  -fdata-sections
)

target_link_options(bbr2 PRIVATE
  -flto
  -Wl,--gc-sections
  # Inline hook engines identify proxies by address. Safe ICF only folds
  # functions whose address is never taken, so two hook proxies stay distinct.
  -Wl,--icf=safe
  # Exactly one symbol leaves this library: the native start entry called from
  # the mod entry class. The version script hides ShadowHook internals, so
  # --exclude-libs is not needed here.
  -Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map
  # CI keeps the CMake output for addr2line and AGP strips the copy inside the
  # APK. The build-id ties a crash offset to the exact library.
  -Wl,--build-id=sha1
  -Wl,--hash-style=gnu
  -Wl,--no-rosegment
  -Wl,-z,norelro
  -Wl,-z,max-page-size=16384
  -Wl,--pack-dyn-relocs=android
)

# ShadowHook: static archive built from the vendored source. dl: dlopen,
# dlsym, dladdr. log: Android logging used by the template, ShadowHook and the
# crash handler.
target_link_libraries(bbr2 PRIVATE shadowhook dl log android z unwind)

if(BBR2_HOOK_DEBUG)
  target_compile_definitions(bbr2 PRIVATE BBR2_HOOK_DEBUG)
endif()

if(BBR2_LOG)
  target_compile_definitions(bbr2 PRIVATE BBR2_LOG)
endif()

target_compile_definitions(bbr2 PRIVATE BBR2_BUILD_COMMIT="${BBR2_BUILD_COMMIT_SHORT}")

# Hidden by default. exports.map opens exactly the JNI entry point.
set_target_properties(bbr2 PROPERTIES
  CXX_VISIBILITY_PRESET hidden
  VISIBILITY_INLINES_HIDDEN ON
  OUTPUT_NAME "bbr2mod"
)
