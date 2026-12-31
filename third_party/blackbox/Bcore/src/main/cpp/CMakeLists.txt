cmake_minimum_required(VERSION 3.20)
project(kibox C CXX)
enable_language(ASM)

# libkibox.so is the container engine only (Bcore). Mods are separate .so
# files shipped in downloaded .kmod packages, and each mod links its own copy
# of ShadowHook, so this library does not depend on ShadowHook's hook engine.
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

# Bcore reads loaded ELFs through the xdl copy vendored by ShadowHook. Only
# xdl is compiled here; the hook engine itself stays out of libkibox.so.
set(XDL_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../shadowhook/third_party/xdl")
if(NOT EXISTS "${XDL_DIR}/xdl.c")
  message(FATAL_ERROR "xdl sources not found in ${XDL_DIR}")
endif()
add_library(xdl STATIC
  "${XDL_DIR}/xdl.c"
  "${XDL_DIR}/xdl_iterate.c"
  "${XDL_DIR}/xdl_linker.c"
  "${XDL_DIR}/xdl_lzma.c"
  "${XDL_DIR}/xdl_util.c")
set_target_properties(xdl PROPERTIES
  POSITION_INDEPENDENT_CODE ON
  C_VISIBILITY_PRESET hidden)
target_compile_features(xdl PRIVATE c_std_11)
target_compile_options(xdl PRIVATE
  -Os
  -funwind-tables
  -fno-stack-protector
  -fno-ident
  -ffunction-sections
  -fdata-sections)
target_include_directories(xdl PUBLIC "${XDL_DIR}")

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
  # Exactly one symbol leaves this library: JNI_OnLoad, which the runtime calls
  # when NativeCore loads it. The version script hides the engine and xdl.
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
  -Wl,--no-whole-archive
  xdl dl log android z unwind)
set_target_properties(kibox PROPERTIES
  CXX_VISIBILITY_PRESET hidden
  VISIBILITY_INLINES_HIDDEN ON
  OUTPUT_NAME "kibox")
