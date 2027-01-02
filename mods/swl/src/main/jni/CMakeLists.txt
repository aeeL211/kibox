cmake_minimum_required(VERSION 3.20)
project(swl C CXX)
enable_language(ASM)

set(SWL_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/swl")

# The mod is C++20.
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

# kihook and xdl are compiled into the host libkibox.so, which the container
# loads in every guest process before the mod. The mod only includes their
# headers and resolves the symbols from that already-loaded library.
set(KIHOOK_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../third_party/kihook")
if(NOT EXISTS "${KIHOOK_DIR}/include/kihook.h")
  message(FATAL_ERROR "kihook headers not found in ${KIHOOK_DIR}")
endif()

# An empty same-soname stub adds DT_NEEDED libkibox.so to the mod; the runtime
# linker binds it to the host library and resolves kihook and xdl from there.
file(WRITE "${CMAKE_CURRENT_BINARY_DIR}/kibox_host_stub.c" "int kibox_host_stub = 0;\n")
add_library(kibox_host_stub SHARED "${CMAKE_CURRENT_BINARY_DIR}/kibox_host_stub.c")
set_target_properties(kibox_host_stub PROPERTIES OUTPUT_NAME "kibox")

# SWL mod sources: JNI entry point and the hook worker.
set(SWL_SOURCES "${SWL_ROOT}/main.cpp")

add_library(swl SHARED ${SWL_SOURCES})

target_include_directories(swl PRIVATE
  "${SWL_ROOT}"
  "${KIHOOK_DIR}/include"
  # The mod reads the guest's libil2cpp.so ELF image through the host xdl.
  "${KIHOOK_DIR}/third_party/xdl"
)

target_compile_options(swl PRIVATE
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
  -Wall
  -Wextra
  -Wshadow
  -Wno-unused-parameter
  -Werror)

target_link_options(swl PRIVATE
  -flto
  -Wl,--gc-sections
  # kihook and xdl symbols stay undefined here and resolve from libkibox.so.
  -Wl,-z,undefs
  -Wl,--no-as-needed
  # Inline hook engines identify proxies by address. Safe ICF only folds
  # functions whose address is never taken, so two hook proxies stay distinct.
  -Wl,--icf=safe
  # Exactly one symbol leaves this library: JNI_OnLoad, called when the host
  # loads the library. The version script hides everything else.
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

# kibox_host_stub records DT_NEEDED libkibox.so; kihook and xdl resolve from
# the host. dl: dlopen, dlsym, dladdr. log: Android logging used by the mod.
target_link_libraries(swl PRIVATE kibox_host_stub dl log android z unwind)

# Hidden by default. exports.map opens only JNI_OnLoad.
set_target_properties(swl PROPERTIES
  CXX_VISIBILITY_PRESET hidden
  VISIBILITY_INLINES_HIDDEN ON
  OUTPUT_NAME "swlmod"
)
