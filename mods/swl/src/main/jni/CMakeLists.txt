cmake_minimum_required(VERSION 3.20)
project(swl C CXX)
enable_language(ASM)

set(SWL_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/swl")

# The mod is C++20; the vendored ShadowHook archive keeps the C11 dialect it
# pins on its own target.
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

# ShadowHook is vendored as source (v2.0.1) and built into libswl.so as a
# static archive. Upstream only publishes a shared library through Prefab, but
# this mod ships as one .so; the static build avoids a second libshadowhook.so
# in the game process.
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
# sh_jni.c defines a second JNI_OnLoad and the Java API; the engine keeps the
# only JNI_OnLoad in libswl.so.
list(FILTER SHADOWHOOK_SOURCES EXCLUDE REGEX "/sh_jni\\.c$")
add_library(shadowhook STATIC ${SHADOWHOOK_SOURCES})
set_target_properties(shadowhook PROPERTIES
  POSITION_INDEPENDENT_CODE ON
  C_VISIBILITY_PRESET hidden)
target_compile_features(shadowhook PRIVATE c_std_11)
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

# The container engine (Bcore) used to be a second library, libblackbox.so. It
# is linked into libswl.so instead: one JNI_OnLoad for the engine, one mod
# entry point called from Java, and one copy of xdl and the C++ runtime.
set(BLACKBOX_DIR
  "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../third_party/blackbox/Bcore/src/main/cpp")
if(NOT EXISTS "${BLACKBOX_DIR}/BoxCore.cpp")
  message(FATAL_ERROR "Bcore sources not found in ${BLACKBOX_DIR}")
endif()
set(BLACKBOX_SOURCES
  "${BLACKBOX_DIR}/BoxCore.cpp"
  "${BLACKBOX_DIR}/hidden_api.cpp"
  "${BLACKBOX_DIR}/IO.cpp"
  "${BLACKBOX_DIR}/Utils/elf_util.cpp"
  "${BLACKBOX_DIR}/Utils/HexDump.cpp"
  "${BLACKBOX_DIR}/Hook/DexFileHook.cpp"
  "${BLACKBOX_DIR}/Hook/FileSystemHook.cpp"
  "${BLACKBOX_DIR}/Hook/VMClassLoaderHook.cpp"
  "${BLACKBOX_DIR}/Hook/UnixFileSystemHook.cpp"
  "${BLACKBOX_DIR}/Hook/BinderHook.cpp"
  "${BLACKBOX_DIR}/Hook/BaseHook.cpp"
  "${BLACKBOX_DIR}/Hook/AssetManagerHook.cpp"
  "${BLACKBOX_DIR}/Hook/NativeLibraryHook.cpp"
  "${BLACKBOX_DIR}/JniHook/JniHook.cpp")
add_library(blackbox STATIC ${BLACKBOX_SOURCES})
target_compile_options(blackbox PRIVATE
  -Oz
  -flto
  # The engine keeps upstream's exception and RTTI support: its try/catch blocks
  # guard calls into game and libc++ code.
  -fexceptions
  -frtti
  -fms-extensions
  -fvisibility=hidden
  -fno-stack-protector
  -fno-ident
  -ffunction-sections
  -fdata-sections
  # Log.h compiles the verbose logging out in release builds.
  -DSWL_RELEASE)
target_include_directories(blackbox PRIVATE
  "${BLACKBOX_DIR}"
  # The engine calls xdl_open for libandroid_runtime and reads loaded ELFs
  # through the one xdl copy ShadowHook already vendors.
  "${SHADOWHOOK_DIR}/third_party/xdl")

# SWL mod sources: entry point and the hook worker.
set(SWL_SOURCES "${SWL_ROOT}/main.cpp")

add_library(swl SHARED ${SWL_SOURCES})

target_include_directories(swl PRIVATE
  "${SWL_ROOT}"
  "${SHADOWHOOK_DIR}/include"
  # The mod reads the guest's libil2cpp.so ELF image through the vendored xdl.
  "${SHADOWHOOK_DIR}/third_party/xdl"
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
  # Inline hook engines identify proxies by address. Safe ICF only folds
  # functions whose address is never taken, so two hook proxies stay distinct.
  -Wl,--icf=safe
  # Exactly two symbols leave this library: the engine's JNI_OnLoad, which the
  # runtime calls on load, and the mod entry point Java calls afterwards. The
  # version script also hides ShadowHook and the engine internals, so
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
# dlsym, dladdr. log: Android logging used by the mod, ShadowHook and the crash
# handler. blackbox: the container engine sources above; android and z are what
# the engine itself links against. Whole-archive is required for the engine:
# nothing in the mod references its entry points, so the linker would
# otherwise drop the object that exports JNI_OnLoad. unwind: the engine compiles
# with exceptions on, so its try/catch blocks need the unwinder the NDK ships
# as a static archive.
target_link_libraries(swl PRIVATE
  shadowhook
  -Wl,--whole-archive
  blackbox
  -Wl,--no-whole-archive
  dl log android z unwind)

# Hidden by default. exports.map opens exactly the two JNI entry points.
set_target_properties(swl PROPERTIES
  CXX_VISIBILITY_PRESET hidden
  VISIBILITY_INLINES_HIDDEN ON
  OUTPUT_NAME "swl"
)
