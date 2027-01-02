# Mod package format (`.kmod`) and download index

Kibox ships no mods inside the APK. A mod is a `.kmod` archive downloaded from
the configured public channel (mirror repository `aeeL211/kibox-mods`), verified
before use, cached, and loaded at game launch. If a mod is absent, disabled, or
fails to load, the game must still run vanilla and the error is logged.

## Archive layout

```
mod.json                          required, UTF-8 JSON
classes.dex                       optional (boku menu UI; swl has none)
lib/arm64-v8a/lib<id>mod.so       required, arm64-v8a only, resolves kihook/xdl from host libkibox.so
assets/...                        optional (fonts, icons, data files)
```

Only `arm64-v8a` native libraries are allowed. Mods do not bundle Bcore or a
hook engine. They include `third_party/kihook/include/kihook.h` (and `xdl.h`
when needed), link an empty same-soname `libkibox.so` stub with
`-Wl,-z,undefs -Wl,--no-as-needed` so `DT_NEEDED` records the host library, and
call only the exported `kihook_*`/`xdl_*` API. See `docs/KIHOOK.md`.

## `mod.json`

Example:

```json
{
  "schema": 1,
  "id": "swl",
  "name": "SWL Mod",
  "game": "com.maxgames.stickwarlegacy",
  "versionCode": 1200,
  "versionName": "1.2",
  "minKiboxVersion": 1000,
  "abi": "arm64-v8a",
  "native": "lib/arm64-v8a/libswlmod.so",
  "dex": null,
  "settings": [
    {"type": "toggle", "key": "free_iap", "label": "Pembelian gratis", "default": true},
    {"type": "toggle", "key": "infinity_pack", "label": "Paket infinity", "default": true},
    {"type": "toggle", "key": "no_ads", "label": "Tanpa iklan", "default": true},
    {"type": "toggle", "key": "unlock_skins", "label": "Buka semua skin", "default": false},
    {"type": "toggle", "key": "unlock_achievements", "label": "Buka achievement", "default": false},
    {"type": "toggle", "key": "hold_spell_buy", "label": "Tahan tombol beli spell", "default": false},
    {"type": "toggle", "key": "control_all_units", "label": "Kontrol semua unit", "default": false},
    {"type": "number", "key": "control_all_mode", "label": "Mode kontrol semua unit",
     "min": 0, "max": 1, "step": 1, "default": 0,
     "options": ["Pemain saja", "Semua unit"]}
  ],
  "files": {
    "lib/arm64-v8a/libswlmod.so": "<sha256>"
  }
}
```

| Field | Required | Meaning |
|---|---|---|
| `schema` | yes | Must be `1` for this document. |
| `id` | yes | Stable mod id, matches the catalog `GameInfo.modId` (for example `boku`, `swl`). |
| `name` | yes | Display name shown on the mod panel. |
| `game` | yes | Package name of the game this mod targets. |
| `versionCode` | yes | Integer version; must increase on every published release. |
| `versionName` | yes | Display version shown to the user. |
| `minKiboxVersion` | yes | Minimum host `versionCode` (1000 for 1.0). |
| `abi` | yes | Always `arm64-v8a`. |
| `native` | yes | Relative path of the mod's native library inside the archive. |
| `dex` | no | Relative path of `classes.dex` when the mod has a Java/Kotlin entry class, otherwise `null`. |
| `entry` | when `dex` is set | Fully qualified class implementing `aeeL.kibox.mods.ModEntry` with `fun start(ctx: ModContext)`. |
| `settings` | no | Schema for settings rendered by the host UI (see below). |
| `files` | yes | Map of archive-relative path to lowercase hex sha256 for every executable or loaded file (native library, dex, assets as applicable). |

Validation rules:

- Unknown `schema` versions, wrong `abi`, missing files, or files whose sha256
  does not match `files` reject the package.
- `id` must be unique per installed mod; only one version per `id` is active at
  a time globally, and activation plus settings are tracked per space.
- `build.gradle` of each mod may `compileOnly` the host API module; it must not
  bundle the Kotlin stdlib or AndroidX (they come from the host classloader).
  The release ProGuard keep rules retain the Kotlin runtime in the host APK so
  Kotlin mods can resolve it through the parent classloader.

## Loading contract

1. The host extracts the verified archive into its internal storage at
   `filesDir/mods/<id>/<versionCode>/`.
2. When a game starts in a space with the mod enabled, the host loads
   `classes.dex` through `DexClassLoader` with the host classloader as parent,
   then instantiates `entry` and calls `start(ctx)`.
3. `ctx` provides the host application context and the guest `Application`,
   space id, package/cache directories, the loaded native library path, and the
   effective settings snapshot and its flat file. The mod loads its own `.so`
   with `System.load(path)`, so its JNI methods bind to the mod classloader.
   Native-only mods (no dex) are loaded directly by the host after sha256
   verification.
4. Any exception, missing file, or load failure is caught and logged; launch
   continues vanilla.

## Settings schema

`settings` is an optional array of entries rendered generically by the host mod
panel for the selected space:

- `{"type": "toggle", "key": "...", "label": "...", "default": true}`
- `{"type": "number", "key": "...", "label": "...", "min": 0, "max": 1, "step": 1, "default": 0, "unit": null, "options": []}`

`options` may list choice labels; option index `i` maps to value
`min + i * step`. The host stores values atomically per `(modId, spaceId)` in
host-owned storage outside every space data tree and passes the snapshot to the
mod at launch. For compatibility with the existing swl native side, the host
also writes the flat `key=value` form (toggles as `0`/`1`) to the per-space
settings file consumed by the mod. Boku keeps its settings in its in-game menu
and guest SharedPreferences, so it does not use this schema.

## Public index (`mods.json`)

The public channel has a top-level `mods.json`, generated by CI when packages
are published:

```json
{
  "schema": 1,
  "mods": [
    {
      "id": "boku",
      "game": "com.pixticle.bokuboku",
      "versionCode": 1600,
      "versionName": "1.6",
      "url": "https://raw.githubusercontent.com/aeeL211/kibox-mods/main/packages/boku-1600.kmod",
      "size": 123456,
      "sha256": "<hex>",
      "minKiboxVersion": 1000,
      "notes": ""
    }
  ],
  "components": [
    {
      "id": "gms",
      "name": "microG (Play Games)",
      "description": "...",
      "versionCode": 252432042,
      "versionName": "0.3.21.252432",
      "url": "https://raw.githubusercontent.com/aeeL211/kibox-mods/main/packages/gms-252432042.kzip",
      "size": 23456789,
      "sha256": "<hex>",
      "minKiboxVersion": 1000,
      "notes": ["..."]
    }
  ]
}
```

- `url` points at the public mirror; sources stay in the private `kibox` repo.
- The host compares `versionCode` against the locally cached index and active
  package to show update badges. Downloads and installs are always explicit
  user actions; there is no silent auto-install.
- Components (`kzip`, microG) are documented in `docs/COMPONENTS.md`.

## Download, cache, and reinstall behavior

1. The host downloads to a temporary file, verifies `size` and `sha256` from
   the index, and renames it atomically into the package cache.
2. The archive cache is kept outside the extracted files at
   `Android/data/aeeL.kibox/files/packages/` (survives APK update and reinstall
   over the existing install with the same signature). The old root-sdcard
   mirror `/storage/emulated/0/Kibox/packages/` is no longer used; leftover
   Kibox archives there are removed at startup.
3. On startup the host reads its internal cached index, scans the package cache
   and verifies cached packages against the index sha256 without a network
   request. The index itself is refreshed at most once every six hours
   automatically, or on demand with the update check button; after a full
   uninstall the freshly fetched index is used to verify the internal cache.
4. Reinstalling or updating Kibox reuses cached packages and host-owned state
   (enabled flags, settings, play stats); it must not download a package that is
   already present and valid.
5. A failed verification discards the temporary file and reports a retryable
   failure; a corrupt cache entry is ignored rather than loaded.
6. When a mod is updated, the old extracted version is removed after the new
   version is active, except while a guest process is still running it.
7. Cached `.kmod` archives for older versions in the package cache are pruned
   automatically once the active version has been installed for more than two
   days. The active version's archive stays cached for reinstall reuse.
