cmake_minimum_required(VERSION 3.20)
project(boku C CXX)
enable_language(ASM)

find_package(Python3 COMPONENTS Interpreter REQUIRED)

set(BOKU_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/boku")
set(BOKU_BUILD_COMMIT "dev" CACHE STRING "Build commit shown in the log")
string(LENGTH "${BOKU_BUILD_COMMIT}" BOKU_BUILD_COMMIT_LEN)
if(BOKU_BUILD_COMMIT_LEN GREATER 7)
  string(SUBSTRING "${BOKU_BUILD_COMMIT}" 0 7 BOKU_BUILD_COMMIT_SHORT)
else()
  set(BOKU_BUILD_COMMIT_SHORT "${BOKU_BUILD_COMMIT}")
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

# ShadowHook is vendored as source (v2.0.1) and built into libboku.so as a
# static archive. Upstream only publishes a shared library through Prefab, but
# this mod is injected as one .so; the static build keeps that contract and
# avoids a second libshadowhook.so in the game process.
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
# only JNI_OnLoad in libboku.so.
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

# The container engine (Bcore) used to be a second library, libblackbox.so. It
# is linked into libboku.so instead: one JNI_OnLoad for the engine, one menu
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
  -DBOKU_RELEASE)
target_include_directories(blackbox PRIVATE
  "${BLACKBOX_DIR}"
  # The engine calls xdl_open for libandroid_runtime and reads loaded ELFs
  # through the one xdl copy ShadowHook already vendors.
  "${SHADOWHOOK_DIR}/third_party/xdl")

# File logging is on by default; -DBOKU_LOG=OFF drops it for the smallest .so.
option(BOKU_LOG "Enable file logging" ON)

# ShadowHook debug logs go to logcat with tag "shadowhook_tag". They are
# expensive, so keep them off unless a build is being diagnosed.
option(BOKU_HOOK_DEBUG "Enable ShadowHook debug logs" OFF)

# The target names are shipped as plain string constants in the table.
set(TARGETS_DIR "${CMAKE_BINARY_DIR}/generated")
file(MAKE_DIRECTORY "${TARGETS_DIR}")
set(TARGETS_HEADER "${TARGETS_DIR}/targets_generated.h")
set(TARGETS_SOURCE "${TARGETS_DIR}/targets_generated.cpp")
add_custom_command(
  OUTPUT "${TARGETS_HEADER}" "${TARGETS_SOURCE}"
  COMMAND ${Python3_EXECUTABLE} "${BOKU_ROOT}/tools/gen_targets.py"
          "${BOKU_ROOT}/targets.def"
          "${TARGETS_HEADER}" "${TARGETS_SOURCE}"
  DEPENDS "${BOKU_ROOT}/targets.def" "${BOKU_ROOT}/tools/gen_targets.py"
  COMMENT "Generating target table"
  VERBATIM)
add_custom_target(targets_generated DEPENDS "${TARGETS_HEADER}" "${TARGETS_SOURCE}")
set_source_files_properties("${TARGETS_SOURCE}" PROPERTIES GENERATED TRUE)

# menu side of the template: Java bridge, feature list and the single JNI_OnLoad.
set(MENU_SOURCES
  menu/feature_list.cpp
  menu/menu.cpp
  menu/jni.cpp
  menu/setup.cpp
  includes/utils.cpp
)

# Ported mod. Entry point, platform bridge, shared services, then one file per
# hook group.
set(MOD_SOURCES
  "${BOKU_ROOT}/main.cpp"
  "${BOKU_ROOT}/feature_flags.cpp"
  "${BOKU_ROOT}/feature_registry.cpp"
  "${BOKU_ROOT}/jni_bridge.cpp"
  "${BOKU_ROOT}/jni_cache.cpp"
  "${BOKU_ROOT}/jni_util.cpp"
  "${BOKU_ROOT}/log.cpp"
  "${BOKU_ROOT}/player_service.cpp"
  "${BOKU_ROOT}/toast.cpp"
  "${BOKU_ROOT}/hook_manager.cpp"
  "${BOKU_ROOT}/il2cpp_api.cpp"
  "${BOKU_ROOT}/targets.cpp"
  "${BOKU_ROOT}/info.cpp"
  "${BOKU_ROOT}/hooks/action_input.cpp"
  "${BOKU_ROOT}/hooks/iap.cpp"
  "${BOKU_ROOT}/hooks/multiplayer.cpp"
  "${BOKU_ROOT}/hooks/chat.cpp"
  "${BOKU_ROOT}/hooks/text_format.cpp"
  "${BOKU_ROOT}/hooks/sensitive.cpp"
  "${BOKU_ROOT}/hooks/text_input.cpp"
  "${BOKU_ROOT}/hooks/profile.cpp"
  "${BOKU_ROOT}/hooks/password_room.cpp"
  "${BOKU_ROOT}/hooks/skin_range.cpp"
  "${BOKU_ROOT}/hooks/about.cpp"
  "${BOKU_ROOT}/hooks/food.cpp"
  "${BOKU_ROOT}/hooks/hand.cpp"
  "${BOKU_ROOT}/hooks/privacy.cpp"
  "${BOKU_ROOT}/hooks/weapon.cpp"
  "${BOKU_ROOT}/hooks/effects.cpp"
  "${BOKU_ROOT}/hooks/knockback.cpp"
  "${BOKU_ROOT}/hooks/feces.cpp"
  "${BOKU_ROOT}/hooks/skin.cpp"
  "${BOKU_ROOT}/hooks/skin_cache.cpp"
  "${BOKU_ROOT}/hooks/skin_model.cpp"
  "${BOKU_ROOT}/hooks/skin_portrait.cpp"
  "${BOKU_ROOT}/hooks/slots.cpp"
  "${BOKU_ROOT}/hooks/spoof.cpp"
  "${BOKU_ROOT}/hooks/room.cpp"
  "${BOKU_ROOT}/hooks/room_action.cpp"
  "${BOKU_ROOT}/hooks/room_aura.cpp"
  "${BOKU_ROOT}/hooks/room_ban.cpp"
  "${BOKU_ROOT}/hooks/room_interaction.cpp"
  "${BOKU_ROOT}/hooks/room_list.cpp"
  "${BOKU_ROOT}/hooks/room_visit.cpp"
  "${BOKU_ROOT}/hooks/world.cpp"
  "${BOKU_ROOT}/hooks/player.cpp"
  "${BOKU_ROOT}/hooks/player_camera.cpp"
  "${BOKU_ROOT}/hooks/player_motion.cpp"
)

add_library(boku SHARED
  ${MENU_SOURCES}
  ${MOD_SOURCES}
  "${TARGETS_SOURCE}"
)

target_include_directories(boku PRIVATE
  "${CMAKE_CURRENT_SOURCE_DIR}"
  "${CMAKE_CURRENT_SOURCE_DIR}/includes"
  "${BOKU_ROOT}"
  "${TARGETS_DIR}"
  "${SHADOWHOOK_DIR}/include"
)
add_dependencies(boku targets_generated)

# Every hook signature has to keep parameters it does not read, so unused
# parameters are exempt; every other warning is fatal. Only the ported mod is
# held to this: the template sources are upstream code.
set_source_files_properties(${MOD_SOURCES} "${TARGETS_SOURCE}" PROPERTIES
  COMPILE_OPTIONS "-Wall;-Wextra;-Wshadow;-Wno-unused-parameter;-Werror")
set_source_files_properties(${MENU_SOURCES} PROPERTIES COMPILE_OPTIONS "-w")

# Size and codegen: no exceptions or RTTI, one section per function and data
# item so the linker can drop what no hook reaches. Unwind tables stay on: a
# managed exception the game itself catches has to be able to pass through a
# hook frame, and a frame without CFI would abort the process instead.
target_compile_options(boku PRIVATE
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

target_link_options(boku PRIVATE
  -flto
  -Wl,--gc-sections
  # Inline hook engines identify proxies by address. Safe ICF only folds
  # functions whose address is never taken, so two hook proxies stay distinct.
  -Wl,--icf=safe
  # Exactly two symbols leave this library: the engine's JNI_OnLoad, which the
  # runtime calls on load, and the menu entry point Java calls afterwards. The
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
# dlsym, dladdr. log: Android logging used by the template, ShadowHook and the
# crash handler. blackbox: the container engine sources above; android and z
# are what the engine itself links against. Whole-archive is required for the
# engine: nothing in the menu references its entry points, so the linker would
# otherwise drop the object that exports JNI_OnLoad. unwind: the engine compiles
# with exceptions on, so its try/catch blocks need the unwinder the NDK ships
# as a static archive.
target_link_libraries(boku PRIVATE
  shadowhook
  -Wl,--whole-archive
  blackbox
  -Wl,--no-whole-archive
  dl log android z unwind)

if(BOKU_HOOK_DEBUG)
  target_compile_definitions(boku PRIVATE BOKU_HOOK_DEBUG)
endif()

if(BOKU_LOG)
  target_compile_definitions(boku PRIVATE BOKU_LOG)
endif()

target_compile_definitions(boku PRIVATE BOKU_BUILD_COMMIT="${BOKU_BUILD_COMMIT_SHORT}")

# Hidden by default. exports.map opens exactly the two JNI entry points.
set_target_properties(boku PROPERTIES
  CXX_VISIBILITY_PRESET hidden
  VISIBILITY_INLINES_HIDDEN ON
  OUTPUT_NAME "boku"
)
