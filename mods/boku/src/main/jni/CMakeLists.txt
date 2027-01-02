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

# Every source in the menu target is C++20.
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
# linker binds it to the host library and resolves kihook from there.
file(WRITE "${CMAKE_CURRENT_BINARY_DIR}/kibox_host_stub.c" "int kibox_host_stub = 0;\n")
add_library(kibox_host_stub SHARED "${CMAKE_CURRENT_BINARY_DIR}/kibox_host_stub.c")
set_target_properties(kibox_host_stub PROPERTIES OUTPUT_NAME "kibox")

# File logging is on by default; -DBOKU_LOG=OFF drops it for the smallest .so.
option(BOKU_LOG "Enable file logging" ON)

# kihook debug logs go to logcat with tag "kihook_tag". They are expensive, so
# keep them off unless a build is being diagnosed.
option(BOKU_HOOK_DEBUG "Enable kihook debug logs" OFF)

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

# menu side of the template: Java bridge, feature list and the native start entry.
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
  "${KIHOOK_DIR}/include"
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
  # kihook symbols stay undefined here and resolve from libkibox.so.
  -Wl,-z,undefs
  -Wl,--no-as-needed
  # Inline hook engines identify proxies by address. Safe ICF only folds
  # functions whose address is never taken, so two hook proxies stay distinct.
  -Wl,--icf=safe
  # Exactly one symbol leaves this library: the native start entry called from
  # the mod entry class. The version script hides everything else.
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
# dl: dlopen, dlsym, dladdr. log: Android logging used by the template, kihook
# and the crash handler.
target_link_libraries(boku PRIVATE kibox_host_stub dl log android z unwind)

if(BOKU_HOOK_DEBUG)
  target_compile_definitions(boku PRIVATE BOKU_HOOK_DEBUG)
endif()

if(BOKU_LOG)
  target_compile_definitions(boku PRIVATE BOKU_LOG)
endif()

target_compile_definitions(boku PRIVATE BOKU_BUILD_COMMIT="${BOKU_BUILD_COMMIT_SHORT}")

# Hidden by default. exports.map opens exactly the JNI entry point.
set_target_properties(boku PROPERTIES
  CXX_VISIBILITY_PRESET hidden
  VISIBILITY_INLINES_HIDDEN ON
  OUTPUT_NAME "bokumod"
)
