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
| `kVerifyPurchase` | `0x7c0514` | `0xd10243ff`, `0xa9067bfd` | void, arg `event` | Store purchase verification flow |
| `kIsDriverUnlocked` | `0x6c99a4` | `0xa9be7bfd`, `0xf9000bf3` | `sret` via `x8`, args `(self, boxArg)` | Driver unlock query |
| `kIsVehicleUnlocked` | `0x6c9e64` | `0xa9be7bfd`, `0xf9000bf3` | `sret` via `x8`, args `(self, boxArg)` | Vehicle unlock query |
| `kDriverSkinUnlocked` | `0x6dbd74` | `0xb4000301`, `0xa9bf7bfd` | plain `bool` in `w0`, args `(self, ?, key)` | Driver skin unlock query |
| `kVehicleSkinUnlocked` | `0x6dbcd0` | `0xb40002a1`, `0xa9be7bfd` | plain `bool` in `w0`, args `(self, ?, key)` | Vehicle skin unlock query |

Feature behavior:

- All hooked getters and queries call `flushPending()` first. It applies queued
  changes on the game thread: the `UnlockAll` byte, then profile fields and
  stat dictionary entries for the active profile only (`*[0xe84fe8]+1032`).
  Other save slots in the profile list are never modified.
- Profile and global stat getters call the real getter, then override the
  returned `ScriptValue` when a stat feature is on and write the active
  profile dictionary so native readers see the same value. Gems aliases
  (`"Gems"`, `"PC"`, `"PremiumCurrency"`) are only written when the key already
  exists and holds a number.
- `verifyPurchase` grants the purchase locally when `freeIap` is on and the
  precondition below holds; otherwise it forwards to the real handler.
- Unlock toggles keep the game's own `UnlockAll` byte set while any of the
  four unlock toggles is active, saving and restoring the original byte when
  all four are off. The driver/vehicle query hooks force a true result when
  their toggle is on, and the skin hooks force `true` for non-null arguments
  when their toggle is on.
- All features are off by default; while a hook's feature is off the proxy
  simply forwards to the original pointer.

### Feature numbers

`mods/bbr2/src/main/jni/bbr2/feature_registry.h` maps menu numbers to atomics
in `feature_flags.h`: `100` unlock drivers, `101` unlock cars, `102` unlock
driver skins, `103` unlock car skins, `104` free IAP, `105` coins, `106` gems,
`107` decals, `108` XP, `109` level, `110` upgrade item amount. A value of
`-1` in the numeric fields means "not set by the user".

## Unlock and skin query hooks

| Function | Vaddr | Shape | Observed semantics |
|---|---|---|---|
| `IsDriverUnlocked` | `0x6c99a4` | `sret` via `x8`; args `(self, boxArg)`; prologue `0xa9be7bfd`, `0xf9000bf3` | Driver item = `0x4d3c84(*[self+8], *[boxArg]+0xc)`. Null item returns true (`type=1,int=1,float=1.0`). Otherwise `item[57]==1 && item[60]==0`, encoded as type `1`, int at `+4`, float bits at `+8`, byte `+12 = 0`. Does **not** check the `UnlockAll` byte. |
| `IsVehicleUnlocked` | `0x6c9e64` | `sret` via `x8`; args `(self, boxArg)`; prologue `0xa9be7bfd`, `0xf9000bf3` | Same as above with `0x4f9ab8` vehicle lookup. |
| Driver skin check | `0x6dbd74` | plain `bool` in `w0`; args `(self, ?, key)`; first word is `cbz x1, ...` | Returns false when `x1==0` or the driver is missing. Iterates skin vector at `item+72..80` with stride `0x58`; true when `skin[78]&1` or `skin[79]&1` or `UnlockAll` byte is 1. |
| Vehicle skin check | `0x6dbcd0` | plain `bool` in `w0`; args `(self, ?, key)`; first word is `cbz x1, ...` | Uses vehicle lookup `0x4f9ab8`; accepts `item[57]`, `item[60]` or `UnlockAll`; also reads `[self+1408]`; scans `item+72` vector with stride `0x40`, flags `[52]`, `[53]`, `[55]`. |

The `UnlockAll` byte (`*[0xe84fe8]+264`) stays set while any unlock toggle is
active (the official game cheat handler sets the same byte, and list builders
such as `0x6dbee0`, `0x5ee184` and `0x5ee944` read it). The original byte is
saved the first time it is changed and restored when all four unlock toggles
are off. In addition, `0x6c99a4` and `0x6c9e64` are hooked with the `sret`
trampoline and force the boolean result when drivers/cars are enabled, and
`0x6dbd74` / `0x6dbcd0` force `w0=1` for non-null arguments when the matching
skin toggle is on. While a toggle is off the original function result is used.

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

To override a stat, the proxy copies the real result through `callSret2`, then:

- rewrites the returned wrapper (`writeIntResult` in `hooks.cpp`);
- writes the profile dict so native readers that bypass the getter see the
  value: `slot = 0x8cff94(dict, keyC)`, then `0x8d0834(slot, intValue)` (reset
  old value, store type `1` and int at `+8`). Use `0x8d0864(slot, floatBits in
  s0)` for float slots if ever needed.

Observed stat keys in prebuilt binaries: `"Coins"` (`0x1e4987`, also nested
`Total`/`Collected` in `0x4c8564` and `0x4ca1c8`), `"Decals"` (`0x1c71de`),
`"XP"` (`0x1a1640`), `"Level"` (`0x1e76db`), `"ITEM_AMOUNT"` (`0x1afde2`),
`"SC"` (`0x1b2d0e`), `"PC"` (`0x1cd031`), `"StandardCurrency"` (`0x1a45ae`),
`"PremiumCurrency"` (`0x1eaf66`). There is no plain `"Gems"` string anywhere
in `libmain.so`; premium currency is likely `"PC"`/`"PremiumCurrency"` or a
script-only key. Treat the gems key as the main open question: match `"Gems"`
and the `"PC"`/`"PremiumCurrency"` aliases, and confirm on device which key the
HUD and store read.

### XP and level fields

- Profile `+1128` (`i32`): XP inside the current level.
- Profile `+1132` (`i32`): level index, 0-based.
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

Setting XP or level means writing profile `+1128`/`+1132`, updating the
threshold-derived level, and writing the stat dict (`"XP"`, `"Level"`) from the
game thread; never write profile fields from the UI thread.

### Free IAP verify flow

`0x7c0514(event)` is the script callback for a purchase verification result.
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

The mod shortcut when `freeIap` is on:

1. `store = *(void**)(event + 8)`, `vm = *[0xe88c00]`.
2. Require `store != null`, productId non-empty, and `(vm[88] & 1) != 0`
   (`vm[88]` bit 0 selects the C-string productId calling convention for
   `0x6b5aa8`; if zero the function expects a JNI string and converts it
   through `0x487b30`).
3. Call `0x6b5aa8(store, productIdC, "", 0, 1)` (`x2` is the token C-string,
   `w3` = test purchase flag, `w4` = 1). The original callers ignore the
   return value.
4. Call `0x6b655c(store, "IAP_SUCCESS")` (`"IAP_SUCCESS"` at `0x1b5e11`).
5. Return without running the real verify handler. On any precondition
   failure fall through to the original handler so the game stays vanilla.

## Helper addresses (build 506)

| Address | Role |
|---|---|
| `0x487b30` | JNI `jstring` -> `std::string` (sret) |
| `0x497378` | `std::string` copy |
| `0x4a42e4` | script event/function lookup |
| `0x4d3c84` | driver map lookup by key |
| `0x4f9ab8` | vehicle map lookup by key |
| `0x6b3914` | write stat / level helper |
| `0x6b4f34`, `0x6b56ac`, `0x6b587c`, `0x6b4fcc` | billing item lookup and checks |
| `0x6b5aa8` | purchase success notify |
| `0x6b655c` | fire script event |
| `0x77ad10` | entity/stat registration |
| `0x7be7f0` | `CallVoidMethod` helper |
| `0x7be88c` | add consumable id |
| `0x7be900` | start purchase wrapper |
| `0x7becb0` | verify receipt POST |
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
| `0xe84fe8` | game context pointer holder. `ctx + 264` (`u8`) = `UnlockAll` flag. `ctx + 1032` = current profile pointer. `ctx + 384..392` vehicles vector, `ctx + 568..576` drivers vector, `ctx + 0x128` vehicle map, `ctx + 0x1e0` driver map, `ctx + 0x558` decal/color map. |
| `0xe88c00` | `ScriptVM` pointer holder (`0xe2c240` GOT slot). `vm + 88` bit 0 = productId C-string flag. `vm + 0x38` = global `Stats` dict. |
| `0xe85548` | global items object (`0xe2c338` GOT slot). Threshold vector at `+1096..+1104`, colors at `+688`, decals at `+784`. |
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
- Decal flags `+97`, `+98`; color flags `+99`, `+100`.
- Driver/vehicle maps: bucket array `+0`, bucket count `+8`, hasher `+0x18`;
  node `+0` next, `+8` hash, `+0x10` key `std::string`, `+0x28` value pointer.
- Official cheat handler `0x6e5f80` handles `"UnlockAll"` and writes the
  `UnlockAll` byte; `0x6e6044` is the other writer. `0x4e9908` reads it.

Other useful code references: `0x6f481c` event dispatch, `0x8887c8`/`0x88864c`
event queue, `0x4e18e0`/`0x4e19c4` build the `"ITEM_AMOUNT"` string and call
`0x4b622c`/`0x6c120c`, `0x6c99a4`/`0x6c9e64` unlock queries, `0x6dbd74`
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

- Exact profile/global stat key for premium currency (`"Gems"` vs `"PC"` vs
  `"PremiumCurrency"`). The getter override matches all three, while profile
  writes update whichever of those keys already exist as numbers, so the live
  stats dict must be checked to confirm which one the game reads natively.
- Whether the game reads `"SC"`/`"PC"` balances from the profile stats dict or
  from the cloud save fields `"StandardCurrency"`/`"PremiumCurrency"`; the
  hooks currently write both when the toggle is on and the key exists.
- Free IAP requires `vm[88]` bit 0 to be set (C-string productId convention).
  The original verify success caller passes a C-string, so this bit is expected
  to be set on Android; if it is zero the hook currently falls through to the
  vanilla network verification instead of guessing the JNI-string path.
- Unlock and skin hooks force their results while the matching toggle is on;
  the actual unlock lists and store state must be confirmed on device.
- `Assets.apf` (`FPUV` container) contents are not decoded; script-level stat
  keys must be confirmed from runtime behavior or a future `.apf` parser.
