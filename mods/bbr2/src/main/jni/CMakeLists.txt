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

# Every mod source is C++20.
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

# kihook is compiled into the host libkibox.so, which the container loads in
# every guest process before the mod. The mod only includes its headers and
# resolves the symbols from that already-loaded library.
set(KIHOOK_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../third_party/kihook")
if(NOT EXISTS "${KIHOOK_DIR}/include/kihook.h")
  message(FATAL_ERROR "kihook headers not found in ${KIHOOK_DIR}")
endif()

# An empty same-soname stub adds DT_NEEDED libkibox.so to the mod; the runtime
# linker binds it to the host library and resolves kihook from there.
file(WRITE "${CMAKE_CURRENT_BINARY_DIR}/kibox_host_stub.c" "int kibox_host_stub = 0;\n")
add_library(kibox_host_stub SHARED "${CMAKE_CURRENT_BINARY_DIR}/kibox_host_stub.c")
set_target_properties(kibox_host_stub PROPERTIES OUTPUT_NAME "kibox")

# File logging is on by default; -DBBR2_LOG=OFF drops it for the smallest .so.
option(BBR2_LOG "Enable file logging" ON)

# kihook debug logs go to logcat with tag "kihook_tag". They are expensive, so
# keep them off unless a build is being diagnosed.
option(BBR2_HOOK_DEBUG "Enable kihook debug logs" OFF)

# Native-only mod. JNI_OnLoad reads the host settings path and starts the hooks.
set(MOD_SOURCES
  "${BBR2_ROOT}/main.cpp"
  "${BBR2_ROOT}/feature_flags.cpp"
  "${BBR2_ROOT}/log.cpp"
  "${BBR2_ROOT}/hook_manager.cpp"
  "${BBR2_ROOT}/info.cpp"
  "${BBR2_ROOT}/hooks.cpp"
)

add_library(bbr2 SHARED ${MOD_SOURCES})

target_include_directories(bbr2 PRIVATE
  "${CMAKE_CURRENT_SOURCE_DIR}"
  "${BBR2_ROOT}"
  "${KIHOOK_DIR}/include"
)

# Every hook signature has to keep parameters it does not read, so unused
# parameters are exempt; every other warning is fatal.
set_source_files_properties(${MOD_SOURCES} PROPERTIES
  COMPILE_OPTIONS "-Wall;-Wextra;-Wshadow;-Wno-unused-parameter;-Werror")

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
  # kihook symbols stay undefined here and resolve from libkibox.so.
  -Wl,-z,undefs
  -Wl,--no-as-needed
  # Inline hook engines identify proxies by address. Safe ICF only folds
  # functions whose address is never taken, so two hook proxies stay distinct.
  -Wl,--icf=safe
  # Exactly one symbol leaves this library: JNI_OnLoad, called by System.load.
  # The version script hides everything else.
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

# kibox_host_stub records DT_NEEDED libkibox.so; kihook resolves from the host.
# dl: dlopen, dlsym, dladdr. log: Android logging used by the template and the
# crash handler.
target_link_libraries(bbr2 PRIVATE kibox_host_stub dl log android z unwind)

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
