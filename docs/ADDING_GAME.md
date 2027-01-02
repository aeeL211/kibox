# Adding a game

Every supported game needs a catalog entry, a mod module when it ships a mod,
and packaging/CI wiring. Follow `docs/MOD_PACKAGE.md` for the `.kmod` format and
settings contract.

## 1. Catalog entry

Add a `GameInfo` to `GameCatalog.games` in
`app/src/main/java/aeeL/kibox/game/GameCatalog.kt` with:

- `id`: stable lowercase id used by UI state, play time records, and package
  indexes.
- `packageName`: package name of the game installed from the store.
- `displayName`: name shown on the launcher screens.
- `modId`: id of the mod package built for this game; the host requires
  `id == modId`.

## 2. Catalog test

Update `app/src/test/java/aeeL/kibox/game/GameCatalogTest.kt`: expected id,
package, and display name lists, `byId`/`byPackage` lookups for the new game,
and keep the unknown-id/unknown-package test pointing at ids that are not in the
catalog. Run the host unit tests in CI.

## 3. Mod module

Create `mods/<id>/` (copy `mods/swl` for a native-only mod driven by the host
settings panel, or `mods/boku` when the game needs the in-game menu UI):

- `build.gradle`: namespace `aeeL.mods`, `compileOnly project(':mods:api')`,
  `arm64-v8a` only, `minSdk 24`, and the module's CMake build under
  `src/main/jni/CMakeLists.txt`. If the native side embeds a build commit, pass
  `-D<ID>_BUILD_COMMIT=` from a Gradle property defaulting to `dev`.
- `src/main/AndroidManifest.xml`: `<manifest />`.
- Kotlin sources (entry class implementing `aeeL.kibox.mods.ModEntry`, optional
  assets such as fonts) and native sources. Keep the mod self-contained and
  fail-safe: if the package is absent, disabled, or fails to load, the game
  must keep running vanilla.
- Register the module in `settings.gradle`: `include ':mods:<id>'`.

For a worked native-hooking example and the address-update procedure when the
game ships a new build, see `docs/BBR2_HOOKS.md`.

## 4. Packaging

Update `tools/package_mods.py`:

- Add an entry to `MODS` with `id`, `name`, `game` package name,
  `versionCode`/`versionName`, `native` (`lib/arm64-v8a/lib<id>mod.so`), `dex`
  (`classes.dex` when the mod has a Kotlin/Java entry, otherwise `null`),
  `entry` (`aeeL.mods.Bootstrap` for menu mods), `settings` schema, and
  `notes`.
- Add a required `--<id>-aar` CLI argument and map it in `aars`.
- Extend `tools/test_package_mods.py` with a fake AAR, the new argument, and
  archive/manifest assertions; the self-check must pass (`python3
  tools/test_package_mods.py`).

Version codes are integers and must increase on every published release. Keep
the index and archive deterministic; `mods.json` is generated from `meta/` by
`tools/update_mods_index.py`.

## 5. Workflow

Update `.github/workflows/publish.yml`:

- Add `:mods:<id>:assembleRelease` to the `Build mod modules` Gradle command.
- Read `<id>_aar=$(ls mods/<id>/build/outputs/aar/*.aar | head -n 1)` and pass
  `--<id>-aar "$<id>_aar"` to `tools/package_mods.py`.

Builds and releases run in GitHub Actions only; do not run Gradle, NDK, or
compilers locally.

## 6. Play Games via microG

If the game needs Google Play Games sign-in, do not bundle Play Games or GMS
code in the mod. Use the host microG component (`id: gms`, see
`docs/COMPONENTS.md`): the user downloads the `gms` component, it is verified
and installed into the chosen space by the host, and Play Games calls from the
game reach microG. The game itself still runs vanilla without the component.
