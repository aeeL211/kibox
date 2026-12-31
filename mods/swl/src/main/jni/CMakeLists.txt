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

# ShadowHook is vendored as source (v2.0.1) and built into libswlmod.so as a
# static archive. Upstream only publishes a shared library through Prefab, but
# this mod ships as one .so inside its .kmod package; the static build avoids a
# second libshadowhook.so in the game process.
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
# sh_jni.c defines its own JNI_OnLoad and Java API, which this mod does not
# use; swl exports its own JNI_OnLoad.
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

# SWL mod sources: JNI entry point and the hook worker.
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
  # Exactly one symbol leaves this library: JNI_OnLoad, called when the host
  # loads the library. The version script hides ShadowHook internals, so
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
# dlsym, dladdr. log: Android logging used by the mod and ShadowHook.
target_link_libraries(swl PRIVATE shadowhook dl log android z unwind)

# Hidden by default. exports.map opens only JNI_OnLoad.
set_target_properties(swl PROPERTIES
  CXX_VISIBILITY_PRESET hidden
  VISIBILITY_INLINES_HIDDEN ON
  OUTPUT_NAME "swlmod"
)
