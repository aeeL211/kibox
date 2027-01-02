# BBR2 native hooks

How the Beach Buggy Racing 2 mod hooks `libmain.so`, where every address comes
from, and what to re-check when the game updates. Read this before editing
`mods/bbr2/src/main/jni/bbr2/hooks.cpp`.

## Game and binary

| Field | Value |
|---|---|
| Package | `com.vectorunit.cobalt.googleplay` |
| Analyzed build | versionCode `506`, versionName `2026.12.11` |
| Target library | `libmain.so` (`arm64-v8a` only) |
| Engine | Vector Unit in-house engine (`Java_com_vectorunit_Vu*` JNI exports) |
| Mod native library | `libbbr2mod.so`, sources in `mods/bbr2/src/main/jni/` |
| Mod settings | Host settings panel, written to the `kibox.mod.settings` file polled by the native library |

The game is not Unity or Unreal: look for plain C++ functions, libc++ strings
and `ScriptValue` wrappers. `libmain.so` is stripped; its exported symbols are
only `Java_com_vectorunit_*` stubs, so every address below is found by pattern
and cross-reference, not by name.

Split asset packs (`split_asset_pack.apk`, `assets/Assets.apf` and `HW.apf`)
hold the game scripts. The compression/encryption of `.apf` (`FPUV` header) is
not documented here. Native code is enough for most hooks; script-side stat
keys can be confirmed at runtime from the profile stats dictionary.

## Address model

All constants in the mod are virtual addresses inside `libmain.so` (== file
layout vaddr). At runtime the mod finds the load bias in `/proc/self/maps`:

1. Find the mapping whose path ends with `/libmain.so`.
2. Use the mapping with file offset `0` (or the lowest start address) as the
   ELF header address.
3. Read the program headers, take the smallest `PT_LOAD` `p_vaddr`, align it
   down to the page size, and compute `bias = headerAddress - alignedMinVaddr`.
4. Every hook site is `bias + constant`.

Before calling `installAddrHook`, `matchesPrologue` compares the first two
instruction words at the site. If a game update changes code layout, the
prologue check fails, the mod logs `signature mismatch` and leaves that feature
vanilla instead of crashing.

For build 506 the useful layout anchors are: `.text` at `0x485000` (size
`0x9076a8`), `.rodata` starting at `0x193aa0` with `vaddr == file offset`,
`.bss` at `0xe7f280`, and `.rela.dyn` with 67,108 relocations (almost all
`R_AARCH64_RELATIVE` / type 1027) that map GOT slots to `.bss` globals.

## Current hooks

`hooks.cpp` installs these sites today.

| Constant | Vaddr | Prologue words (LE `u32`) | Shape | Purpose |
|---|---|---|---|---|
| `kProfileStat` | `0x6c95a0` | `0xa9be7bfd`, `0xf9000bf3` | `sret` via `x8`, args `(self, boxArg)` | Profile stat getter (`profile+0xff0` dict) |
| `kGlobalStat` | `0x6c94ac` | `0xa9be7bfd`, `0xa9014ff4` | `sret` via `x8`, args `(self, boxArg)` | Global stat getter (`Stats` dict, dotted path) |
| `kStartPurchase` | `0x7be88c` | `0xa9be7bfd`, `0xa9014ff4` | void, args `(self, record)` | Billing item start-purchase bridge (Java `startPurchase`) |
| `kVerifyPurchase` | `0x7c0514` | `0xd10243ff`, `0xa9067bfd` | void, arg `event` | Store purchase verification fallback |
| `kIsDriverUnlocked` | `0x6c99a4` | `0xa9be7bfd`, `0xf9000bf3` | `sret` via `x8`, args `(self, boxArg)` | Driver unlock query |
| `kIsVehicleUnlocked` | `0x6c9e64` | `0xa9be7bfd`, `0xf9000bf3` | `sret` via `x8`, args `(self, boxArg)` | Vehicle unlock query |
| `kDriverSkinUnlocked` | `0x6dbd74` | `0xb4000301`, `0xa9bf7bfd` | plain `bool` in `w0`, args `(self, ?, key)` | Driver skin unlock query |
| `kVehicleSkinUnlocked` | `0x6dbcd0` | `0xb40002a1`, `0xa9be7bfd` | plain `bool` in `w0`, args `(self, ?, key)` | Vehicle skin unlock query |
| `kAdsPossible` | `0x7c50c0` | `0xa9be7bfd`, `0xa9014ff4` | plain `bool` in `w0` | Native bridge for Java `VuAdHelper.areAdsPossible()` |
| `kAdsPreload` | `0x7c5278` | `0xd10183ff`, `0xa9027bfd` | void, args `(self, kind, id)` | Native bridge for Java `preloadInterstitialAd` (kind 0) / `preloadRewardedAd` (kind 1) |
| `kAdsShow` | `0x7c5460` | `0xd101c3ff`, `0xa9037bfd` | void, args `(self, kind, id)` | Native bridge for Java `showInterstitialAd` (kind 0) / `showRewardedAd` (kind 1) |
| `kPublishStats` | `0x7c623c` | `0xfc1b0fe8`, `0xa9017bfd` | void, args `(x0, x1, x2)` | Publishes profile stats to the HUD/script layer |
| `kOnboardingIsFinished` | `0x4f7f48` | `0x900049c8`, `0x52800060` | 16-byte `RawScriptValue` in `x0/x1`, arg `(self)` | Onboarding script `"IsFinished"` callback |
| `kOnboardingTrigger` | `0x4f835c` | `0xa9be7bfd`, `0xf9000bf3` | returns `x0=0`, args `(self, arg)` | Onboarding step `"Trigger"` callback |
| `kGamePathTrigger` | `0x4f79c0` | `0xa9bf7bfd`, `0x910003fd` | void, arg `(self)` | `"Game Path"` property callback (`mode+8`); redirects Tutorial to Simple when skipping |
| `kGameTypeTrigger` | `0x4f7cac` | `0xa9bf7bfd`, `0x910003fd` | void, arg `(self)` | `"Game Type"` property callback (`mode+12`); redirects Tutorial to Race when skipping |
| `kToolboxRefreshA` | `0x5a245c` | `0xa9bd7bfd`, `0xf9000bf5` | void, arg `(self)` | Toolbox property refresh (`OnboardingFinished`) |
| `kToolboxRefreshB` | `0x5a291c` | `0xa9be7bfd`, `0xa9014ff4` | void, arg `(self)` | Second toolbox property refresh path |
| `kStartTutorialAction` | `0x5b6cec` | `0xd10503ff`, `0xa9117bfd` | returns `x0=0`, arg `(self)` | `VuStartTutorialUIAction` execute |
| `kCompleteOnboarding` | `0x6ceb68` | `0xd104c3ff`, `0xa9117bfd` | plain `bool` in `w0`, arg `(profile)` | Real onboarding completion writer |
| `kOnboardingStepComplete` | `0x6d0468` | `0xd10743ff`, `0xfd00b3e8` | void, arg `(profile)` | Advances onboarding step and fires finish |
| `kOnboardingConfigFilter` | `0x6d30a8` | `0xd10303ff`, `0xa9067bfd` | void, arg `(config)` | Removes or injects onboarding config entries |
| `kOnboardingGameConfig` | `0x76a2a4` | `0xfc190fe8`, `0xa9017bfd` | void, arg `(config)` | Selects config for `"Onboarding"` mode |
| `kTutorialGameConfig` | `0x76a8e0` | `0xa9ba7bfd`, `0xf9000bfc` | void, arg `(config)` | Selects tutorial-specific config for `"Tutorial"` mode |
| `kAbilityUse` | `0x67e834` | `0xd10203ff`, `0xa9027bfd` | void, arg `(self)` | Ability use gate and uses decrement |
| `kAbilityDecrement` | `0x661234` | `0xb9418c08`, `0x51000508` | void, arg `(state)` | Decrements `AbilityState+0x18c` uses |
| `kPowerupUse` | `0x67e424` | `0xd102c3ff`, `0xa9057bfd` | void, args `(self, slot)` | Power-up use gate for slot `0`/`1` |

The mod is native-only: there is no menu dex, floating icon or in-game overlay.
The host settings panel writes the schema declared in `tools/package_mods.py`
to the settings file; `JNI_OnLoad` discovers its path through the Java system
property `kibox.mod.settings` and a worker thread polls the file every 500 ms.
The settings keys are `unlock_drivers`, `unlock_cars`, `unlock_driver_skins`,
`unlock_car_skins`, `free_iap`, `disable_ads` (default on), `custom_design`,
`set_xp`, `set_level`, `set_powerup`, `max_powerup_level`, `skip_tutorial`,
`unlimited_ability`, `ability_no_cooldown`, and `powerup_no_cooldown` (all
toggles default off except `disable_ads`). A value of `0` for a numeric setting
stores `-1` (override off).

Feature behavior:

- All hooked getters, queries and the publish hook call `flushPending()` or
  apply directly on the game thread. The active profile pointer is the
  canonical `*[bias + 0xe84ff0]`, with `*[0xe84fe8] + 1032` only as a fallback.
  Other save slots in the profile list are never modified.
- Profile and global stat getters call the real getter, then override the
  returned `ScriptValue` only for `"Decals"` (from `custom_design`).
- Numeric features stay active while their stored value is greater than zero.
  The publish hook re-applies unlock ownership and active numeric stats on
  every publish tick before running the original publisher. Entering `0`
  disables the override without rewriting the game's remaining value.
- `startPurchase` grants the purchase locally and skips the Java Play Billing
  call when `freeIap` is on and the record has a non-empty item name and
  product id; otherwise it forwards to the original. `verifyPurchase` remains
  installed as a fallback for billing results that still reach verification.
- Unlock toggles patch the real ownership flags of driver/vehicle/skin records
  on the game thread. The game's `UnlockAll` byte (`ctx + 264`) is no longer
  written. The mask restores the previous patch before applying a changed
  toggle mask. Vehicle unlock sets `item[57]` on every vehicle, including
  gated Hot Wheels cars; the other unlocks still respect their gate/default
  flags. The driver/vehicle query hooks and skin hooks remain as visual
  fallbacks when their toggle is on.
- `custom_design` tops up every vehicle modification item in the eight item
  lists of `*[0xe85548]` (`0x2b0` colors, `0x310` decals, `0x340` wheels,
  `0x370` wheel parts, `0x3a0`, `0x3d0` attachments, `0x400` horns, `0x430`)
  to the entered quantity through `0x6c1428`/`0x6c120c` on the main context,
  adding only a positive delta so existing quantities are never reduced or
  erased. While enabled it also inserts eligible decals (`item[98] == 1` in
  `0x310`) into the owned-items map `deco+0x558` via `0x6db9b0`; turning it
  off erases the inserted names.
- `max_powerup_level` raises each power-up level (`node+0x58`) to that
  power-up's own maximum level when the current level is lower, leaving higher
  levels alone.
- Ad blocking is on by default. While enabled, `areAdsPossible` returns false
  and the preload/show bridges skip Java `VuAdHelper` calls: preload reports
  failure through `0x6b23c8(self, false)`, interstitial show completes
  immediately through `0x6b2450(self, 3)`, and rewarded show reports
  unavailable through `0x6b2450(self, 2)`. When disabled, each proxy forwards
  to the original pointer.
- The removed features (coins, gems, richest chest, decals menu) have no
  native code, hook, or settings key anymore; while a toggle is off its proxy
  forwards to the original pointer.
- `skip_tutorial` persists completion through the game's real
  `CompleteOnboarding` path (`0x6ceb68`), setting `profile[+1136] = 1`
  permanently and firing `"OnOnboardingFinished"` once on the game thread.
  Turning the toggle off leaves the profile completed. Config builders still
  use a transient `profile[+1140] = -1` that is restored before returning,
  then trim the config vector to its base entry. While the toggle is on, the
  `"Game Path"`/`"Game Type"` callbacks remap Tutorial path/type to
  Simple/Race so the tutorial front-end screen and layout are not selected.
- `unlimited_ability` hooks the ability use gate `0x67e834`; only for the
  local player racer (`0x6a47e8()` returns the local player racer, compared
  with the manager's racer at `self+8`) it restores the
  encoded manager uses field (`self+0xc8`, XOR key `*[bias+0xe85528]`) after
  the original decrement, supplying two uses first when the count is zero.
  Its `0x661234` hook restores `AbilityState+0x18c` only when the owner racer
  (`AbilityState+0`) is the local player racer, so NPC/AI uses are untouched.
  `ability_no_cooldown` (also local-player-only) sets charge elapsed `self+0xb8` to
  threshold `self+0xb4` and cooldown `self+0xbc` to zero both before and after
  the gate, because the original resets elapsed to `0.0` and cooldown to `0.1`
  after a successful use. All hooks forward directly to the original when
  their toggle is off.
- `powerup_no_cooldown` hooks `0x67e424` and, only for the local player racer
  (`racer == 0x6a47e8()`), sets the slot's elapsed charge `B+0x28` to threshold
  `B+0x24` and clears the post-use lockout `B+0x2c` before and after the
  original (the original overwrites lockout to `0.1` when uses remain); slot
  base is `mgr+0x10+(slot<<6)`. It never changes remaining uses or NPC/AI
  slots and forwards to the original when off.

## Skip tutorial hooks

The active profile is `*[bias + 0xe84ff0]`. Its onboarding fields are
`+1136 u8 OnboardingFinished` and `+1140 i32 OnboardingStep` (constructor
`0x6d3854`, serializer `0x6d5628`, deserializer `0x6d4764`). While
`skip_tutorial` is on, the hooks make the game observe a finished tutorial
and persist `profile[+1136] = 1` through `0x6ceb68`, which also fires
`"OnOnboardingFinished"` once:

- `0x4f7f48` returns `{type=3, value=1}` directly. `0x4f835c` persists
  completion then runs the original `"Trigger"`, selecting the existing
  `"Complete"` callback branch.
- `0x5a245c` and `0x5a291c` run their refresh, persist completion, then force
  the entity property `"OnboardingFinished"` to `true` via
  `0xb78674(self+0x110, key, true)`.
- `0x5b6cec` persists completion and returns null without firing
  `"OnStartTutorial"`.
- `0x4f79c0` (`"Game Path"` callback) and `0x4f7cac` (`"Game Type"` callback)
  run the original lookup then remap `mode+8` from Game Path `2` (Tutorial) to
  `8` (Simple) and `mode+12` from Game Type `1` (Tutorial) to `0` (Race). The
  mode object is `*[bias + 0xe85538]`. The screen factory (`0x72f480`) picks
  the tutorial screen class from `mode+12`, and the screen open path
  (`0x72e534`) chooses the `"Tutorial"` layout name when `mode+8 == 2`, so the
  remap makes the game build the normal `"Game"` layout/race screen and Play
  enters the standard race flow instead of a dead tutorial screen.
- `0x6ceb68` calls the real completion path and returns `true`; `0x6d0468`
  also persists completion and returns without advancing the step.
- `0x6d30a8` persists completion and runs the sanitize branch that removes
  onboarding config entries.
- `0x76a2a4` and `0x76a8e0` first run with a transient `profile[+1140] = -1`
  and the onboarding builder; the config vector at `config+0x400`
  (`begin`/`end`/`capacity`, elements `0x210` bytes) is then cut back to its
  base entry after destroying the extra step entries through `0x681aa0`.
  The vanilla onboarding builder appends one entry per Onboarding step (three
  in this build), which was the source of the three forced early tutorial
  races; the Tutorial hook uses the same trimmed wrapper instead of calling
  the raw onboarding builder. When the toggle is off, both builders run
  unmodified.
- `flushPending` and `publishStats` also persist the active profile when
  `skip_tutorial` is on, so completion lands even if no onboarding callback
  runs before settings/stat sync.

`0x4f8044` (`"Skip"` action) needs no hook because its only profile mutation is
inside `0x6ceb68`. `0x75de88` is intentionally untouched so achievement
`F2P_ACH_11` is not granted without real onboarding completion. All sites check
their two-word prologue and fail closed to vanilla; the transient writes assume
the hooks run on the game thread.

## Unlock and skin query hooks

| Function | Vaddr | Shape | Observed semantics |
|---|---|---|---|
| `IsDriverUnlocked` | `0x6c99a4` | `sret` via `x8`; args `(self, boxArg)`; prologue `0xa9be7bfd`, `0xf9000bf3` | Driver item = `0x4d3c84(*[self+8], *[boxArg]+0xc)`. Null item returns true (`type=1,int=1,float=1.0`). Otherwise `item[57]==1 && item[60]==0`, encoded as type `1`, int at `+4`, float bits at `+8`, byte `+12 = 0`. Does **not** check the `UnlockAll` byte. |
| `IsVehicleUnlocked` | `0x6c9e64` | `sret` via `x8`; args `(self, boxArg)`; prologue `0xa9be7bfd`, `0xf9000bf3` | Same as above with `0x4f9ab8` vehicle lookup. |
| Driver skin check | `0x6dbd74` | plain `bool` in `w0`; args `(self, ?, key)`; first word is `cbz x1, ...` | Returns false when `x1==0` or the driver is missing. Iterates skin vector at `item+72..80` with stride `0x58`; true when `skin[78]&1` or `skin[79]&1` or `UnlockAll` byte is 1. |
| Vehicle skin check | `0x6dbcd0` | plain `bool` in `w0`; args `(self, ?, key)`; first word is `cbz x1, ...` | Uses vehicle lookup `0x4f9ab8`; accepts `item[57]`, `item[60]` or `UnlockAll`; also reads `[self+1408]`; scans `item+72` vector with stride `0x40`, flags `[52]`, `[53]`, `[55]`. |

### Real ownership patch

The collection counters read the entity flags and the owned-items map, not the
`UnlockAll` byte, so the mod patches real ownership in place from the game
thread. Toggle mask bits: `1` drivers, `2` vehicles, `4` driver skins, `8`
vehicle skins.

- Drivers from the pointer vector `ctx+0x238..0x240`: set `item[57]` only when
  `item[59] == 0` (not gated) and `item[60] == 0` (not default/excluded).
  Vehicles from `ctx+0x180..0x188`: set `item[57]` unconditionally for every
  vehicle, including gated Hot Wheels entries. Never change `+59` or `+60`.
- Driver skins (`driver+72..80`, stride `0x58`): skip hidden parents
  (`item[59] == 1 && item[57] != 1`), set `skin[78]` only when `skin[77] == 0`
  and `skin[79] == 0`. Vehicle skins (stride `0x40`): set `skin[52]` only when
  `skin[53] == 0` and `skin[55] == 0`.
- Custom design owns decals from `G = *[0xe85548]` (`G+0x310..0x318`): require
  `item[98] == 1` (decal), then insert `std::string(item+0)` into the
  decoration object's map `deco+0x558` (`deco = *[0xe85000]`) through
  `0x6db9b0`. The helper returns true only for a fresh insert, so only
  mod-inserted names are recorded.
- The patched flag pointers and inserted names are kept in mod vectors
  (deduplicated). When the toggle mask changes, all recorded flags are cleared
  and all recorded names erased through
  `0x6df030(deco+0x558, std::string*)` (temporary libc++ string built with
  `0x487b30`, long form released through `0xd8c700`), then the new mask is
  applied. Map writes are skipped when the decoration object is null.
- The driver/vehicle query hooks (`0x6c99a4`, `0x6c9e64`) and skin hooks
  (`0x6dbd74`, `0x6dbcd0`) still force a true result while their toggle is on,
  as a visual fallback; when off they return the original result.

### ScriptValue and sret calling convention

Functions returning a script value take the destination in `x8` (a 16-byte
buffer) and return void in the normal ABI. The wrapper is:

| Offset | Type | Meaning |
|---|---|---|
| `+0` | `u32` | Type: `1` int, `2` float, `3` bool, `4` string, `5` array, `6` dict, `7` int64, `8` buffer |
| `+4` | `i32` | Integer value (for type 2 this is the truncated int) |
| `+8` | `f32` / `i64` | Float bits or int64 / pointer data |
| `+12` | `u8` | Always `0` in observed getters |

Dictionary entries (`ScriptValue` slots inside a dict) store type at `+0` and
value at `+8` (int at `+8`, float bits at `+8`).

To hook an `x8`-returning function, use the asm trampoline pattern already in
`hooks.cpp`:

```asm
mov x2, x8      // third C argument = sret pointer
b   myHook      // C: void myHook(void* self, void* arg, void* sret)
```

The C proxy calls the original with `callSret2(orig, self, arg, sret)`, which
places `sret` back in `x8` before branching to `orig`:

```asm
callSret2:      // x0=fn, x1=a0, x2=a1, x3=sret
  mov x8, x3
  mov x4, x0
  mov x0, x1
  mov x1, x2
  br  x4
```

Mark the asm symbols `.global`/`.type`/`.size` and `__attribute__((used))` so
the linker keeps them.

### Profile and global stat getters

`0x6c95a0` (`self, boxArg`, `sret` in `x8`):

1. `profile = *(void**)(*(void**)(self + 8) + 1032)` (null -> zero wrapper,
   type `1`).
2. `dict = profile + 0xff0` (a `ScriptValue` whose type must be `6`).
3. Key C-string = `*(char**)(boxArg) + 0xc` (the game's output-argument box
   stores the key at `+0xc`).
4. `slot = 0x8cfa50(dict, keyC)` (dictionary lookup, returns the slot pointer
   or a shared default slot).
5. Type `2` reads float via `0x8d062c`; anything else reads int via `0x8d05f4`.
   The getter writes both `+4` (int) and `+8` (float) in the wrapper.

`0x6c94ac` (`self, boxArg`, `sret` in `x8`):

1. `VM = *[0xe88c00]` (the `0xe2c240` GOT slot resolves to that variable).
2. `stats = 0x8cfa50(VM + 0x38, "Stats")` (`"Stats"` at `0x1dc2c7`).
3. `slot = 0xb77488(stats, keyC, '.')` for dotted keys.
4. Return the same wrapper shape.

To override a stat, the proxy copies the real result through `callSret2`, then
rewrites the returned wrapper (`writeIntResult` in `hooks.cpp`). It does not
write the profile dict from the getter.

Canonical profile fields written by `applyProfile` on the game thread:

- XP/level fields at `profile+0x468` and `profile+0x46c` (see below).
- Power-up item counts at `node+0x5c` and power-up levels at `node+0x58` for
  each node in the profile power-up map list `profile+0x4c8` (see below).
- Profile dictionary `profile+0xff0`: `"XP"` and `"Level"` use the get-or-create
  slot (`0x8cff94`) then `0x8d0834`. `"Decals"` is written only when the
  profile already has that key with numeric type `1`, `2` or `7` (`0x8cfa50`
  lookup, no insert). Global `VM+0x38["Stats"]` keys are updated under the same
  numeric-only rule (`setGlobalStatIfPresent`). These dictionary keys are
  runtime-only; profile serialization `0x6d5628` saves the canonical fields
  above instead.
- Coin and gem ledgers (`profile+0x488` SC and `profile+0x4a0` PC) are never
  written by the mod; the removed coin/gem features left the game balances
  untouched.

Observed stat keys in prebuilt binaries: `"Coins"` (`0x1e4987`, also nested
`Total`/`Collected` in `0x4c8564` and `0x4ca1c8`), `"Decals"` (`0x1c71de`),
`"XP"` (`0x1a1640`), `"Level"` (`0x1e76db`), `"SC"` (`0x1b2d0e`), `"PC"`
(`0x1cd031`), `"StandardCurrency"` (`0x1a45ae`), `"PremiumCurrency"`
(`0x1eaf66`). `"ITEM_AMOUNT"` (`0x1afde2`) is only a generic UI text
placeholder in `0x4e153c` (`0x4e19c4`), not power-up storage. There is no plain
`"Gems"` string anywhere in `libmain.so`; the getter override only matches
`"Decals"`.

### XP and level fields

- Profile `+1128` (`i32`): XP inside the current level.
- Profile `+1132` (`i32`): level index, 0-based (UI shows `index + 1`).
- Level thresholds: global object `*[0xe85548]` (GOT slot `0xe2c338`), vector
  begin at `+1096`, end at `+1104`; each element is 8 bytes with an `i32`
  threshold at `+0`.
- `0x6ce8f8` returns max level index `(end - begin) / 8 - 1`.
- `0x6ce91c(profile)` returns `profile[1128] + threshold[profile[1132]]`.
- `0x6ce534(profile, deltaXP, keyString, ?)` adds XP, stops at max level,
  promotes when a threshold is crossed, updates the `"XP"` stat through
  `0x6b3914` and fires `"PlayerLevel"` / `"Experience"` events.
- `0x6b3914(globalScript, w1, keyC, w3, w4, w5)` builds `Stats` through
  `0x8cf6a8(global + 8)`, gets/creates the key with `0x8cff94`, and writes a
  string or value using the global level at `+1132`.

The threshold vector `0x783ce0` is built by cumulatively summing
`Levels["Player XP Required"]`, so `threshold[i]` is total XP from level 1.
The `set_level` setting clamps level to `20`. `set_xp` treats its input as
total XP from level 1: it finds the largest `threshold[index] <= xp`, stores
`current = xp - threshold[index]` in profile `+1128`, and stores `index` in
profile `+1132`. `set_level` converts the one-based visible level to a
zero-based index with `current = 0`. The last changed progress input wins when
both are set. Both update the profile dict `"XP"`/`"Level"` using `current`
(vanilla `"XP"` is current-level XP, not cumulative), and `0x7c623c` publishes
`PlayerXP`/`PlayerLevel` from the canonical fields. Writes happen before the
original publish body each tick and never from the settings thread.

### Power-up items

Power-ups live in the profile map at `profile+0x4b8`: list head at
`profile+0x4c8`, node count at `profile+0x4d0`. Each node has next pointer at
`+0`, name `std::string` at `+0x28`, cost key at `+0x40`, level `i32` at
`+0x58`, upgrade item count `i32` at `+0x5c`, and flag byte at `+0x60`. All
nodes are inserted when the profile is created (`0x6d3e5c`–`0x6d3ebc` via
`0x6d93c4`). `IsOwned` (`0x5e7740`) checks `(level | count) != 0`; `CanUpgrade`
(`0x5e868c`) and the upgrade handler (`0x5e7948`) consume `+0x5c`; adding
items (`0x6d7674`) increments it. Serializer `0x6d8b20` writes level as
`"Level"` and count as `"Points"`; profile serializer `0x6d4764` traverses the
list. `set_powerup` writes the entered value to `node+0x5c` for every node
(capped at 4096) on the game thread and does not change levels.
`max_powerup_level` raises `node+0x58` (level) to each power-up's own maximum
level only when the current level is lower; no setter exists in the game, so
the field is written directly. The per-power-up maximum is derived at runtime
from the upgrade cost table: `0x5a4eb8(db, name, index)` returns null once
`index` reaches the table length, where `db = *[0xe85548]` and `name` is the
libc++ string at `node+0x40`. The mod probes `index` upward from
`current_level + 1` (bounded to 4096) and writes the largest valid index, never
lowering a level. Node traversal follows the next pointer at `node+0` and never
indexes nodes by stride.

### Free IAP flow

`0x7be88c(self, record)` is the JNI bridge that forwards a store purchase to
Java `startPurchase(String productId)`. `self` is the store object and
`record` is the billing item (`+0` item name `std::string`, `+24` product id
`std::string`). With `freeIap` on, the mod skips the Java call, grants the
item with `0x6b5aa8(self, item, "", 0, 1)`, then fires
`0x6b655c(self, "IAP_SUCCESS")`; when the record lacks a non-empty item or
product id it calls the original bridge unchanged. `0x7be900` is the
`showReviewPrompt()` wrapper.

`0x7c0514(event)` is the script callback for a purchase verification result
and stays hooked as a fallback when a purchase still reaches verification.
`event` holds:

| Offset | Field |
|---|---|
| `+8` | store pointer (`null` -> bail out) |
| `+16` | `std::string` productId (libc++ layout: flag byte `+16`, inline data `+17`, heap pointer `+32`, size `+24`; bit 0 set means long/heap form) |

Original flow: `0x6b56ac(store, productId)` looks up the item, copies three
`std::string` fields (`+40`, `+64`, `+88`), and posts to the Vector Unit
verify endpoint through `0x7becb0` (headers include a literal `Api-Key`; the
URL is `https://api.vectorunit.com/cloud/api/v1/verify-receipt`). Success
callback `0x7c0ef0` accepts HTTP 200/502, reads `TestPurchase` from the JSON
reply, calls `0x6b5aa8(store, productIdC, tokenC, testPurchaseBool, 1)` and
then `0x6b655c(store, "IAP_SUCCESS")`. Failure callback is `0x7c0ffc`
(`"IAP_INVALID_RECEIPT"`). JSON keys sent are `Game`, `Item`,
`CurrencyCode`, `PurchasePrice`, `PackageName`, `GooglePlayProductId`,
`GooglePlayPurchaseToken`.

The record lookup at `0x6b56ac` matches `record+24` against the Google Play
product id (`event+16`); `record+0` is the in-game item id (`Item`), and
`event+88` is the purchase token. The real success callback passes `Item`
(not the Google Play id) to `0x6b5aa8(store, item, token, isTestPurchase, 1)`,
which looks up the store item by `Item` and dispatches the real reward event
`"player_purchased_item"` only when `w4 != 0`. `0x6b5aa8` returns silently
without a reward when the record lookup fails, and only takes the direct grant
path when `vm[88] == 1`. `0x6b655c(store, "IAP_SUCCESS")` is only the
billing/UI completion event, not the reward.

The mod shortcut when `freeIap` is on:

1. `store = *(void**)(event + 8)`.
2. Require `store != null` and a non-empty Google Play product id at
   `event+16`.
3. Look up the store record with `0x6b56ac(store, productId)`. If no record
   exists, fall through to the original handler.
4. Read `item = record+0` and `token = event+88` (libc++ `std::string`).
   Require non-empty `item` and a non-null `token`.
5. Call `0x6b5aa8(store, item, token, 0, 1)` (`w3` = test purchase flag,
   `w4` = 1 to dispatch the reward) and then
   `0x6b655c(store, "IAP_SUCCESS")` (`"IAP_SUCCESS"` at `0x1b5e11`).
   `0x6b5aa8` itself chooses the direct grant path when `vm[88]` bit 0 is set
   and queues a purchase record otherwise.
6. Return without running the real verify handler. On any precondition
   failure fall through to the original handler so the game stays vanilla.

## Helper addresses (build 506)

| Address | Role |
|---|---|
| `0x487b30` | libc++ `std::string` ctor from C-string (sret, args `(string*, const char*)`) |
| `0x497378` | `std::string` copy |
| `0x4a42e4` | script event/function lookup |
| `0x4d3c84` | driver map lookup by key |
| `0x4f9ab8` | vehicle map lookup by key |
| `0x5a4eb8` | power-up upgrade cost lookup `(db, name, index)`; null past table end |
| `0x6b23c8` | native ad preload finished (`(self, bool)`) |
| `0x6b2450` | native ad event (`(self, event)`, 3 interstitial done, 2 rewarded unavailable) |
| `0x6b3914` | write stat / level helper |
| `0x6b4f34`, `0x6b56ac`, `0x6b587c`, `0x6b4fcc` | billing item lookup and checks |
| `0x6b5aa8` | purchase success notify |
| `0x6b655c` | fire script event |
| `0x6c120c`, `0x6c1428` | add delta / read vehicle mod item quantity in main `ctx+0x338` map (node `+56`) |
| `0x6db9b0` | add owned decal name to `deco+0x558` (true only for new insert) |
| `0x6df030` | erase key from owned-items map `deco+0x558` |
| `0x77ad10` | entity/stat registration |
| `0x7be7f0` | `CallVoidMethod` helper |
| `0x7be88c` | Java `startPurchase(productId)` bridge (`self`, item record) |
| `0x7be900` | Java `showReviewPrompt()` wrapper |
| `0x7becb0` | verify receipt POST |
| `0x7c623c` | publish profile stats to HUD/script layer |
| `0x8cfa50` | dict get slot (no insert, returns default slot on miss) |
| `0x8cff94` | dict get-or-create slot (`operator[]`) |
| `0x8cfe48` | dict get by `std::string` |
| `0x8cf6a8` | get/add script `Stats` table |
| `0x8cf3a8` | reset/release `ScriptValue` slot |
| `0x8d05f4`, `0x8d062c` | read int / float from slot |
| `0x8d0834`, `0x8d0864` | set slot int / float |
| `0x8d08b0`, `0x8d08e0`, `0x8d093c` | other `ScriptValue` setters |
| `0x8d3658` | JSON serialize |
| `0xb77488` | dotted-path lookup (delimiter `'.'`) |
| `0xb78674` | set bool entity property `(properties, const char* key, bool value)` |
| `0xb92048` | split dotted path |
| `0xb77c7c` | integer delta helper |
| `0x9be7c0` | invoke script VM event |
| `0xd8c700`, `0xd8c710` | `operator delete` / `operator new` PLT |
| `0xd8cdf0` | `SDL_GetAndroidJNIEnv` PLT |

## Globals and data layouts

| Global | Meaning |
|---|---|
| `0xe84fe8` | game context pointer holder. `ctx + 264` (`u8`) = `UnlockAll` flag (not written by the mod). `ctx + 1032` = fallback current profile pointer. `ctx + 384..392` vehicles vector, `ctx + 568..576` drivers vector, `ctx + 0x128` vehicle map, `ctx + 0x1e0` driver map, `ctx + 0x338` decal quantity map. |
| `0xe84ff0` | canonical active profile pointer holder (`0xe2f188` GOT slot). |
| `0xe85000` | decoration object pointer holder; owned decals (and colors) map at `deco + 0x558`. |
| `0xe85528` | currency XOR mask (`u32`). |
| `0xe88c00` | `ScriptVM` pointer holder (`0xe2c240` GOT slot). `vm + 88` bit 0 = productId C-string flag. `vm + 0x38` = global dict containing `Stats` (`+0x38` must be type `6`). |
| `0xe85548` | global items object (`0xe2c338` GOT slot). Threshold vector at `+1096..+1104`; power-up upgrade cost map at `+0x558`; vehicle modification item vectors at `0x2b0` colors, `0x310` decals, `0x340` wheels, `0x370` wheel parts, `0x3a0`, `0x3d0` attachments, `0x400` horns, `0x430`. |
| `0xe85288` | profile array object holder (`0xe2c288` GOT slot). Profile pointers vector at `+32..+40`. Each profile's stats dict is `profile + 0xff0`. |
| `0xe85688` | store pointer holder (`0xe2c2f0` GOT slot). |
| `0xe2c000 + 456` | event manager pointer. |
| `0xe2c000 + 888` | global script function table. |
| `0xe2c000 + 1064` | used by `0x6cea04`. |

Billing item struct (from `0x6b56ac` / store code), stride `0x90`:
`+0x00` name `std::string`, `+0x18` productId `std::string`, `+0x48`
currencyCode, `+0x60` float, `+0x68` double price, `+112` consumable byte.
Lookup by name `0x6b56ac`, by productId/name `0x6b4f34`, validation
`0x6b4fcc`.

Unlock item struct:

- Driver/vehicle item: `+57` unlocked flag, `+59` availability, `+60`
  default-owned/locked flag; skin vector at `+72..80` (element pointer).
- Driver skin element stride `0x58`, flags at `+77`, `+78`, `+79`.
- Vehicle skin element stride `0x40`, flags at `+52`, `+53`, `+55`.
- Decal flags `+97` (hidden/not directly purchasable), `+98` (eligible for owned-map insert); color flags `+99`, `+100`.
- Driver/vehicle maps: bucket array `+0`, bucket count `+8`, hasher `+0x18`;
  node `+0` next, `+8` hash, `+0x10` key `std::string`, `+0x28` value pointer.
- Official cheat handler `0x6e5f80` handles `"UnlockAll"` and writes the
  `UnlockAll` byte; `0x6e6044` is the other writer. `0x4e9908` reads it.

Other useful code references: `0x6f481c` event dispatch, `0x8887c8`/`0x88864c`
event queue, `0x4e153c` renders the generic UI placeholder built around
`"ITEM_AMOUNT"`, `0x6c99a4`/`0x6c9e64` unlock queries, `0x6dbd74`
driver skin, `0x6dbcd0` vehicle skin, `0x6dbee0` skin list filter,
`0x5ee184`/`0x5ee944` list builders that check `UnlockAll`.

## Tooling on device

Available in `/data/data/com.termux/files/usr/bin/`: `gobjdump`, `greadelf`,
`gnm`, `gstrings`, `radare2`, `rabin2`, `aapt2`, `apktool`, `d2j-dex2jar`,
`java`, `javap`, `python3` with `pyelftools`. There is no `jadx`, `xxd`, or
`strings`; use Python for byte dumps and string scans. `/tmp` is not writable;
use `/data/data/com.termux/files/usr/tmp/opencode`.

The previous analysis artifacts for build 506 live in
`/data/data/com.termux/files/usr/tmp/opencode/bbr2/` (`libmain.so`,
`main.disasm.txt`, `fns.txt`). Re-create them for a new build rather than
trusting old addresses.

Both `libmain.so` and the game data directory are under the installed app; a
non-root shell cannot read `/data/data/com.vectorunit.cobalt.googleplay`. Get
the library from the installed split APK path printed by
`pm path com.vectorunit.cobalt.googleplay`, or from the APK set the user has.

Useful shell recipe:

```sh
pm path com.vectorunit.cobalt.googleplay
# pull each split (base.apk + split_config.arm64_v8a.apk) from the printed path
unzip -o split_config.arm64_v8a.apk 'lib/arm64-v8a/libmain.so' -d work/
/data/data/com.termux/files/usr/bin/gobjdump -d work/lib/arm64-v8a/libmain.so > work/main.disasm.txt
```

`gobjdump -d` prints the raw instruction words, which is what the prologue
signature check needs. `radare2 -c aa` on `libmain.so` is slow and can hit the
90-second timeout; prefer `gobjdump` plus Python xref scans over ELF sections
and `.rela.dyn`.

## How to re-derive a function after an update

1. Confirm the new versionCode/versionName from the APK manifest
   (`aapt2 dump badging base.apk` or `apktool`) and update the table above.
2. Extract `libmain.so`, disassemble it with raw encodings, and dump string
   literals from `.rodata` (find `.rodata` by section headers, read
   NUL-terminated printable strings).
3. Find a string anchor for the feature (for example `"ITEM_AMOUNT"`,
   `"Coins"`, `"Decals"`, `"IAP_SUCCESS"`, `"Stats"`, `"UnlockAll"`), then scan
   the disassembly for `adrp` + `add` pairs that resolve to that string address
   and the `bl` that consumes it. Walk backwards to the function prologue
   (`stp x29, x30, [sp, #-...]!` or `sub sp, sp, #...`) and note `x0`/`x1`/`x8`
   use to recover the calling convention.
4. For functions reached through globals, use `greadelf -r libmain.so` (or
   pyelftools `iter_relocations`) to map GOT slots (`adrp xN, 0xe2c000; ldr
   xN, [xN, #off]`) to the `.bss` variable they point to. Offsets in the table
   above are the results of that mapping for build 506.
5. Check whether a function returns a script value (`x8` used as destination
   shortly after entry) or a plain `bool` in `w0`. Only the former needs the
   `sret` trampoline.
6. Update the address constants and the two-word prologue signatures at the
   top of `hooks.cpp`. Expand `matchesPrologue` or add a new check when adding
   a site; never install a hook without a signature check.
7. Confirm data offsets by reading the new disassembly around the relevant
   field (`ldrb`/`ldr` offsets from the item/profile/context base), not by
   trusting old offsets blindly.
8. Build only through GitHub Actions (no local Gradle/NDK/compiler). Install
   the resulting `.kmod`, launch the game, turn on one feature at a time, and
   check the settings panel and game UI for missing unlocks, hook failures, or
   free-purchase errors.
9. Record evidence in `PLAN.md` (checklist + Progress Log) and update this
   file's build number, address table, and prologue words.

### Address finder helper

BBR2 is an in-house stripped C++ engine, not Unity IL2CPP, so its hook sites
move on every game update. `tools/find_bbr2_addresses.py` compares the new
`libmain.so` against fingerprints recorded from build 506 in
`tools/bbr2_targets.json` (Python stdlib only):

```sh
python3 tools/find_bbr2_addresses.py /path/to/libmain.so
python3 tools/find_bbr2_addresses.py /path/to/libmain.so --json
```

It resolves hook functions by normalized AArch64 signature (PC-relative
fields masked), disambiguates identical signatures with call hints, recovers
data globals from `ADRP`+`ADD` sites, finds the `_ZdlPvm` PLT stub, and prints
`old -> new` plus the first two instruction words (prologue). Unresolved
entries fall back to anchor-string candidates and print the strings. Exit
codes: `0` all targets resolved, `1` unresolved/ambiguous targets, `2` input
error. The script only reports; it never edits `hooks.cpp`. Check its output
against the new disassembly (step 7 above), then update constants and
prologues manually. If `libmain.so` layout changed too much, re-derive by
hand from string anchors following the steps above and refresh the manifest
from the new build.

## Adding or changing a hook safely

- Keep hook installation one-time in `installBbr2Hooks()` after `libmain.so`
  is mapped; never install/uninstall on a setting change. Settings only write
  atomics (`feature_flags.h`) and set the pending flag.
- Read toggles with `std::memory_order_relaxed` in the hook body; writes come
  from the settings poller thread.
- Keep the original pointer in a global set by `installAddrHook`; when the
  feature is off, call the original unchanged. If any pointer or precondition
  is null, fall through to the original (game stays vanilla).
- Do not call game functions that touch profile/data from the JNI thread.
  Queue work with `gPending` and apply it from a hooked function that already
  runs on the game thread (the stat getters do this via `flushPending()`).
- Use `8cf3a8`/`8d0834` to overwrite existing `ScriptValue` slots, not raw
  writes over pointer/string types, so old allocations are released.
- Keep logs short and tagged through `LOGI`/`LOGE`. Never log user tokens or
  receipt data.

## Open questions to verify on a device

- Confirm canonical `PlayerXP`/`PlayerLevel` values and the profile dictionary
  aliases update on the HUD, store and save after the publish hook runs.
- Confirm collection counters (`x/sekian`) and purchase flows reflect the real
  ownership patch for drivers, vehicles, skins and decals, and that turning an
  unlock or custom-design setting off restores the prior state.
- Confirm free IAP grants through `"player_purchased_item"` for consumable and
  non-consumable products on the Google Play build (`vm[88]` direct path).
- Confirm ads are absent for interstitial and rewarded placements with
  `disable_ads` on by default.
- `Assets.apf` (`FPUV` container) contents are not decoded; `"Decals"` stat
  meaning is only partly mapped (getter override, existing-key writes, vehicle
  mod item quantity top-up through the `ctx+0x338` map).
- Confirm on device that all eight vehicle modification vectors receive
  quantities and that `max_powerup_level` stops at each power-up's own cap.
- Confirm `skip_tutorial` with statically derived sites on device: a fresh
  profile enters the normal front end without onboarding/tutorial HUD or races,
  the profile file keeps `OnboardingFinished`/`OnboardingStep` unchanged while
  skipping, and toggling it off restores the saved onboarding step. Also check
  that redirecting `0x76a8e0` to `0x76a2a4` with step `-1` uses the default game
  config and that the `"Complete"` callback from `0x4f835c` leaves no pending UI
  state waiting for `"OnOnboardingFinished"`.
- `skip_tutorial` does not grant achievement `F2P_ACH_11` (`0x75de88` is
  untouched); confirm this matches the operator's expectation.
