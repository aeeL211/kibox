cmake_minimum_required(VERSION 3.20)
project(kibox C CXX)
enable_language(ASM)

# libkibox.so carries the container engine (Bcore), vendored kihook (renamed
# ShadowHook) and xdl. Mods are separate .so files shipped in downloaded .kmod
# packages and resolve kihook/xdl symbols from this library, so they stay
# small instead of embedding their own hook engine.
if(NOT ANDROID_ABI STREQUAL "arm64-v8a")
  message(FATAL_ERROR
    "Unsupported ANDROID_ABI='${ANDROID_ABI}'. Kibox ships arm64-v8a only.")
endif()

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)
endif()

set(KIHOOK_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../kihook")
set(XDL_DIR "${KIHOOK_DIR}/third_party/xdl")
if(NOT EXISTS "${KIHOOK_DIR}/kihook.c" OR NOT EXISTS "${XDL_DIR}/xdl.c")
  message(FATAL_ERROR "kihook sources not found in ${KIHOOK_DIR}")
endif()
add_library(xdl STATIC
  "${XDL_DIR}/xdl.c"
  "${XDL_DIR}/xdl_iterate.c"
  "${XDL_DIR}/xdl_linker.c"
  "${XDL_DIR}/xdl_lzma.c"
  "${XDL_DIR}/xdl_util.c")
# Default visibility so the version script can export the xdl entry points
# that mods resolve from libkibox.so.
set_target_properties(xdl PROPERTIES
  POSITION_INDEPENDENT_CODE ON)
target_compile_features(xdl PRIVATE c_std_11)
target_compile_options(xdl PRIVATE
  -Os
  -funwind-tables
  -fno-stack-protector
  -fno-ident
  -ffunction-sections
  -fdata-sections)
target_include_directories(xdl PUBLIC "${XDL_DIR}")

# kihook is upstream ShadowHook renamed for Kibox. sh_jni.c is skipped because
# the Java wrapper is not shipped; libkibox.so exports the C API directly.
file(GLOB KIHOOK_SOURCES CONFIGURE_DEPENDS
  "${KIHOOK_DIR}/*.c"
  "${KIHOOK_DIR}/arch/arm64/*.c"
  "${KIHOOK_DIR}/arch/arm64/*.S"
  "${KIHOOK_DIR}/common/*.c")
list(FILTER KIHOOK_SOURCES EXCLUDE REGEX "/sh_jni\\.c$")
add_library(kihook STATIC ${KIHOOK_SOURCES})
set_target_properties(kihook PROPERTIES POSITION_INDEPENDENT_CODE ON)
target_compile_features(kihook PRIVATE c_std_11)
target_compile_options(kihook PRIVATE
  -Os
  -funwind-tables
  -fno-stack-protector
  -fno-ident
  -ffunction-sections
  -fdata-sections)
target_include_directories(kihook PRIVATE
  "${KIHOOK_DIR}"
  "${KIHOOK_DIR}/include"
  "${KIHOOK_DIR}/arch/arm64"
  "${KIHOOK_DIR}/common"
  "${XDL_DIR}"
  "${KIHOOK_DIR}/third_party/bsd"
  "${KIHOOK_DIR}/third_party/lss")
target_link_libraries(kihook PRIVATE xdl)

set(BLACKBOX_SOURCES
  "${CMAKE_CURRENT_SOURCE_DIR}/BoxCore.cpp"
  "${CMAKE_CURRENT_SOURCE_DIR}/hidden_api.cpp"
  "${CMAKE_CURRENT_SOURCE_DIR}/IO.cpp"
  "${CMAKE_CURRENT_SOURCE_DIR}/Utils/elf_util.cpp"
  "${CMAKE_CURRENT_SOURCE_DIR}/Utils/HexDump.cpp"
  "${CMAKE_CURRENT_SOURCE_DIR}/Hook/DexFileHook.cpp"
  "${CMAKE_CURRENT_SOURCE_DIR}/Hook/FileSystemHook.cpp"
  "${CMAKE_CURRENT_SOURCE_DIR}/Hook/VMClassLoaderHook.cpp"
  "${CMAKE_CURRENT_SOURCE_DIR}/Hook/UnixFileSystemHook.cpp"
  "${CMAKE_CURRENT_SOURCE_DIR}/Hook/BinderHook.cpp"
  "${CMAKE_CURRENT_SOURCE_DIR}/Hook/BaseHook.cpp"
  "${CMAKE_CURRENT_SOURCE_DIR}/Hook/AssetManagerHook.cpp"
  "${CMAKE_CURRENT_SOURCE_DIR}/Hook/NativeLibraryHook.cpp"
  "${CMAKE_CURRENT_SOURCE_DIR}/JniHook/JniHook.cpp")
add_library(blackbox STATIC ${BLACKBOX_SOURCES})
target_compile_options(blackbox PRIVATE
  -Oz
  -flto
  # The engine keeps upstream's exception and RTTI support: its try/catch
  # blocks guard calls into game and libc++ code.
  -fexceptions
  -frtti
  -fms-extensions
  -fvisibility=hidden
  -fno-stack-protector
  -fno-ident
  -ffunction-sections
  -fdata-sections
  # Log.h compiles the verbose logging out in release builds.
  -DKIBOX_RELEASE)
target_include_directories(blackbox PRIVATE
  "${CMAKE_CURRENT_SOURCE_DIR}"
  "${XDL_DIR}")
target_link_libraries(blackbox PUBLIC xdl)

# One translation unit carries the exported JNI_OnLoad from BoxCore.cpp
# (pulled in through the whole-archive link below). It also keeps CMake from
# treating this as an INTERFACE library target.
add_library(kibox SHARED "${CMAKE_CURRENT_SOURCE_DIR}/kibox_main.cpp")
target_link_options(kibox PRIVATE
  -flto
  -Wl,--gc-sections
  -Wl,--icf=safe
  # JNI_OnLoad plus the kihook/xdl APIs for mods leave this library; the
  # version script hides everything else.
  -Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map
  # CI keeps the CMake output for addr2line and AGP strips the copy inside the
  # APK. The build-id ties a crash offset to the exact library.
  -Wl,--build-id=sha1
  -Wl,--hash-style=gnu
  -Wl,--no-rosegment
  -Wl,-z,norelro
  -Wl,-z,max-page-size=16384
  -Wl,--pack-dyn-relocs=android)
# dl: dlopen/dlsym via xdl; log: Android logging; android/z: what the engine
# itself links against; unwind: the engine compiles with exceptions on.
target_link_libraries(kibox PRIVATE
  -Wl,--whole-archive
  blackbox
  kihook
  xdl
  -Wl,--no-whole-archive
  dl log android z unwind)
set_target_properties(kibox PROPERTIES
  CXX_VISIBILITY_PRESET hidden
  VISIBILITY_INLINES_HIDDEN ON
  OUTPUT_NAME "kibox")
