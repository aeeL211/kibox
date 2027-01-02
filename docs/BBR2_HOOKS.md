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
| `kGenerateToolboxRewards` | `0x79f7d8` | `0xd10503ff`, `0x6d0d23e9` | void, args `(name, level, outArray)` | Rolls toolbox/chest contents |

Feature behavior:

- All hooked getters, queries and the publish hook call `flushPending()` or
  apply directly on the game thread. The active profile pointer is the
  canonical `*[bias + 0xe84ff0]`, with `*[0xe84fe8] + 1032` only as a fallback.
  Other save slots in the profile list are never modified.
- Profile and global stat getters call the real getter, then override the
  returned `ScriptValue` only for `"Decals"`. Coin and gem getters read the
  native ledger directly; canonical fields and existing numeric alias keys are
  written only from the game-thread hooks (`applyProfile`).
- Numeric features stay active while their stored value is greater than zero.
  The publish hook re-applies unlock ownership and active numeric stats on
  every publish tick before running the original publisher. Coin and gem
  ledgers are the exception: they are rewritten once per changed target on a
  queued menu change, so later purchases or earnings are never overwritten.
  Entering `0` stores `-1` (override off) without rewriting the game's
  remaining value.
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
- Feature `107` tops up every vehicle modification item in the eight item
  lists of `*[0xe85548]` (`0x2b0` colors, `0x310` decals, `0x340` wheels,
  `0x370` wheel parts, `0x3a0`, `0x3d0` attachments, `0x400` horns, `0x430`)
  to the entered quantity through `0x6c1428`/`0x6c120c` on the main context,
  adding only a positive delta so existing quantities are never reduced or
  erased. While the feature is on it also inserts eligible decals
  (`item[98] == 1` in `0x310`) into the owned-items map `deco+0x558` via
  `0x6db9b0`; turning it off erases the inserted names.
- Feature `112` raises each power-up level (`node+0x58`) to the entered value
  (one to 9999) when the current level is lower, leaving higher levels alone.
- Feature `113` forces `0x79f7d8` to generate `"Star"` toolbox contents at
  `0x7fffffff` level, which the game clamps to the Star Toolbox maximum level.
  It only affects contents rolled while the feature is on.
- Ad blocking (`111`) is on by default. While enabled, `areAdsPossible`
  returns false and the preload/show bridges skip Java `VuAdHelper` calls:
  preload reports failure through `0x6b23c8(self, false)`, interstitial show
  completes immediately through `0x6b2450(self, 3)`, and rewarded show reports
  unavailable through `0x6b2450(self, 2)`. When disabled, each proxy forwards
  to the original pointer.
- Features `100`–`110`, `112` and `113` are off by default; while a hook's
  feature is off the proxy simply forwards to the original pointer.

### Feature numbers

`mods/bbr2/src/main/jni/bbr2/feature_registry.h` maps menu numbers to atomics
in `feature_flags.h`: `100` unlock drivers, `101` unlock cars, `102` unlock
driver skins, `103` unlock car skins, `104` free IAP, `105` coins, `106` gems,
`107` decals, `108` XP, `109` level, `110` power-up item count, `111` disable
ads (default on), `112` max power-up level, `113` richest chest (all toolboxes
roll Star Toolbox contents). A value of `-1` in the numeric fields means "not
set by the user".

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
vehicle skins plus colors/decals.

- Drivers from the pointer vector `ctx+0x238..0x240`: set `item[57]` only when
  `item[59] == 0` (not gated) and `item[60] == 0` (not default/excluded).
  Vehicles from `ctx+0x180..0x188`: set `item[57]` unconditionally for every
  vehicle, including gated Hot Wheels entries. Never change `+59` or `+60`.
- Driver skins (`driver+72..80`, stride `0x58`): skip hidden parents
  (`item[59] == 1 && item[57] != 1`), set `skin[78]` only when `skin[77] == 0`
  and `skin[79] == 0`. Vehicle skins (stride `0x40`): set `skin[52]` only when
  `skin[53] == 0` and `skin[55] == 0`.
- Colors/decals from `G = *[0xe85548]` (`G+0x2b0..0x2b8`, `G+0x310..0x318`):
  require `item[100] == 1` (color) or `item[98] == 1` (decal), then insert
  `std::string(item+0)` into the decoration object's map `deco+0x558`
  (`deco = *[0xe85000]`) through `0x6db82c` / `0x6db9b0`. The helpers return
  true only for a fresh insert, so only mod-inserted names are recorded.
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

- SC struct at `profile+0x488`: fields `Initial/Earned/Purchased/Spent` at
  `+0x490..0x49c`. PC struct at `profile+0x4a0`: same fields at
  `+0x4a8..0x4b4`. Each `u32` is stored as `decoded ^ mask`, where
  `mask = *(u32*)(bias + 0xe85528)`. The mod writes `Initial = value` and
  zeroes `Earned/Purchased/Spent` (`fields[0] = value ^ mask`, the rest
  `mask`), then clears the global `Game.StandardCurrency` /
  `Game.PremiumCurrency` `Earned/Purchased/Spent` counters that the HUD sync
  `0x6f81fc` adds to profile `Initial`. Both layers then equal the entered
  value, and a later purchase (`0x6ce094` AddPurchased) or earn
  (`0x6cdfe8`) is added on top instead of producing a negative delta. The
  rewrite is skipped when the target and active profile are unchanged, so
  publish ticks never overwrite new balances.
- XP/level fields at `profile+0x468` and `profile+0x46c` (see below).
- Power-up item counts at `node+0x5c` for each node in the profile power-up map
  list `profile+0x4c8` (see below).
- Profile dictionary `profile+0xff0`: `"XP"` and `"Level"` use the get-or-create
  slot (`0x8cff94`) then `0x8d0834`. Currency and other aliases
  (`"SC"`, `"StandardCurrency"`, `"Coins"`, `"PC"`, `"PremiumCurrency"`,
  `"Gems"`, `"Decals"`) are written only when the profile already has that key
  with numeric type `1`, `2` or `7` (`0x8cfa50` lookup, no insert). Global
  `VM+0x38["Stats"]` keys are updated under the same numeric-only rule
  (`setGlobalStatIfPresent`). These dictionary keys are runtime-only; profile
  serialization `0x6d5628` saves the canonical fields above instead.
- Never write a scalar `"Coins"`/`"Gems"`/`"StandardCurrency"`/
  `"PremiumCurrency"` key that does not already exist in the profile dict:
  `"Coins"` is a map per coin id (`Total`/`Collected`), `"Gems"` does not exist
  in `libmain.so`, and save/cloud sync use nested dicts separately.

Observed stat keys in prebuilt binaries: `"Coins"` (`0x1e4987`, also nested
`Total`/`Collected` in `0x4c8564` and `0x4ca1c8`), `"Decals"` (`0x1c71de`),
`"XP"` (`0x1a1640`), `"Level"` (`0x1e76db`), `"SC"` (`0x1b2d0e`), `"PC"`
(`0x1cd031`), `"StandardCurrency"` (`0x1a45ae`), `"PremiumCurrency"`
(`0x1eaf66`). `"ITEM_AMOUNT"` (`0x1afde2`) is only a generic UI text
placeholder in `0x4e153c` (`0x4e19c4`), not power-up storage. There is no plain
`"Gems"` string anywhere in `libmain.so`; the getter override only matches
`"Decals"`, while currency reads the native ledger and profile/global writes
only update existing numeric keys.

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
The menu clamps level to `20`. Feature `108` treats its input as total XP from
level 1: it finds the largest `threshold[index] <= xp`, stores `current = xp -
threshold[index]` in profile `+1128`, and stores `index` in profile `+1132`.
Feature `109` converts the one-based visible level to a zero-based index with
`current = 0`. Both update the profile dict `"XP"`/`"Level"` using `current`
(vanilla `"XP"` is current-level XP, not cumulative), and `0x7c623c` publishes
`PlayerXP`/`PlayerLevel` (plus `PlayerSC`/`PlayerPC`) from the canonical
fields. Writes happen before the original publish body each tick and never
from the UI thread.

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
list. Feature `110` writes the entered value to `node+0x5c` for every node
(capped at 4096) on the game thread and does not change levels. Feature `112`
raises `node+0x58` (level) to the entered value (capped at 9999) only when the
current level is lower; no setter exists in the game, so the field is written
directly. Node traversal follows the next pointer at `node+0` and never indexes
nodes by stride.

### Toolboxes (chests)

The game's chests are toolboxes. `0x79f7d8(name, level, outArray)` generates
contents for every toolbox type (Star, Free, Slot, Store, LevelPack) and clamps
`level` through `0x5a0618`. `"Star"` at `0x1cda80` is the luxury type. The
`kGenerateToolboxRewards` hook replaces `name` with `"Star"` and `level` with
`0x7fffffff` only while feature `113` is on; turning the feature off restores
the original arguments. Slot toolboxes cache contents rolled earlier, so only
newly generated contents change.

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
| `0x6b23c8` | native ad preload finished (`(self, bool)`) |
| `0x6b2450` | native ad event (`(self, event)`, 3 interstitial done, 2 rewarded unavailable) |
| `0x6b3914` | write stat / level helper |
| `0x6b4f34`, `0x6b56ac`, `0x6b587c`, `0x6b4fcc` | billing item lookup and checks |
| `0x6b5aa8` | purchase success notify |
| `0x6b655c` | fire script event |
| `0x6c120c`, `0x6c1428` | add delta / read vehicle mod item quantity in main `ctx+0x338` map (node `+56`) |
| `0x6db9b0` | add owned decal name to `deco+0x558` (true only for new insert) |
| `0x6df030` | erase key from owned-items map `deco+0x558` |
| `0x79f7d8` | generate toolbox contents `(name, level, outArray)`; `0x5a0618` returns the type max level |
| `0x1cda80` | `"Star"` toolbox type string |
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
| `0xe85548` | global items object (`0xe2c338` GOT slot). Threshold vector at `+1096..+1104`; vehicle modification item vectors at `0x2b0` colors, `0x310` decals, `0x340` wheels, `0x370` wheel parts, `0x3a0`, `0x3d0` attachments, `0x400` horns, `0x430`. |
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
   read `bbr2.log` / logcat tag `BB_Native` for `signature mismatch`, hook
   failures, or free-purchase lines.
9. Record evidence in `PLAN.md` (checklist + Progress Log) and update this
   file's build number, address table, and prologue words.

## Adding or changing a hook safely

- Keep hook installation one-time in `installBbr2Hooks()` after `libmain.so`
  is mapped; never install/uninstall on a feature toggle. Feature toggles only
  write atomics (`feature_flags.h`) and set the pending flag.
- Read toggles with `std::memory_order_relaxed` in the hook body; writes come
  from the JNI/UI thread.
- Keep the original pointer in a global set by `installAddrHook`; when the
  feature is off, call the original unchanged. If any pointer or precondition
  is null, fall through to the original (game stays vanilla).
- Do not call game functions that touch profile/data from the JNI thread.
  Queue work with `gPending` and apply it from a hooked function that already
  runs on the game thread (the stat getters do this via `flushPending()`).
- Use `8cf3a8`/`8d0834` to overwrite existing `ScriptValue` slots, not raw
  writes over pointer/string types, so old allocations are released.
- Keep logs short and tagged through `LOGI`/`LOGE` (`bbr2.log`). Never log
  user tokens or receipt data.

## Open questions to verify on a device

- Confirm canonical `PlayerSC`/`PlayerPC`/`PlayerXP`/`PlayerLevel` values and
  the profile dictionary aliases update on the HUD, store and save after the
  publish hook runs.
- Confirm collection counters (`x/sekian`) and purchase flows reflect the real
  ownership patch for drivers, vehicles, skins and decals, and that turning an
  unlock or decal feature off restores the prior state.
- Confirm free IAP grants through `"player_purchased_item"` for consumable and
  non-consumable products on the Google Play build (`vm[88]` direct path).
- Confirm ads are absent for interstitial and rewarded placements with `111`
  on by default.
- `Assets.apf` (`FPUV` container) contents are not decoded; `"Decals"` stat
  meaning is only partly mapped (getter override, existing-key writes, vehicle
  mod item quantity top-up through the `ctx+0x338` map).
- Confirm on device that all eight vehicle modification vectors receive
  quantities and that the Star Toolbox override rolls max-level rewards.
