# Components (`.kzip`) and microG

Components are optional downloads that are not bundled in the Kibox APK. The
first component is microG (`id: gms`), used for Google account login and Play
Games. One downloaded microG is shared by every space: enabling it installs its
APK into all existing and future spaces, while each space keeps its own
isolated account data. The host downloads, verifies, caches and extracts the
`.kzip`, then installs its APK through the container.

## Pinned upstream

The pin lives in `components/gms/pin.json` and is the single source of truth
for the build workflow and packaging script:

- Upstream: `https://github.com/microg/GmsCore.git`
- Upstream tag: `v0.3.19.252432`
- Commit: `998388eba3cc2e09deae4a5387c962e3fc6770e4`
- Build tag: `v0.3.22.252432`
- Version: `0.3.22.252432` (`versionCode` `252432044`)
- Packages: `com.google.android.gms` and `com.android.vending` (FakeStore from
  upstream `vending-app`)
- License: Apache-2.0, with `LICENSE` and `LICENSES/{Apache-2.0,CC-BY-4.0,CC0-1.0}.txt`

microG computes its version from the nearest `v*` git tag
(`ourVersionMinor` comes from the tag and a tagged HEAD gets no post-tag
suffix). CI therefore clones `upstreamTag`, verifies `commit`, applies
`components/gms/build.patch`, `components/gms/playgames.patch` and
`components/gms/billing.patch`, commits the result and creates the build tag
`tag` on that commit. The build log must report the `versionName`/`versionCode`
from `pin.json`.

`build.patch` keeps the build small enough for the component budget:

- Only the `arm64-v8a` ABI is built and packaged.
- The ML Kit barcode/document scanner modules (OpenCV, CameraX) are removed,
  including their activities in the manifest and the core scanner screen.
- Mapbox/vtm map rendering runtimes are not packaged.
- `modules.nearby=false` disables the Nearby module.

`playgames.patch` is the Kibox backport of open upstream microG Play Games
fixes, applied on top of the same commit:

- Create-profile flow when sign-in finds no Play Games profile (#4063),
  instead of reporting success and looping in the game.
- Re-check after a deleted profile: retry once with a fresh token after a 401,
  and clear cached profile state when Google answers 404 (#4064).
- Forget the account's cached player and per-game choices when a profile is
  deleted (#4065).
- Snapshots/cloud save: list snapshots, resolve the newest conflicting head,
  commit with base and conflicting revision ids, and return snapshot metadata
  (#3898).
- Leaderboards: submit scores, load top/player-centered pages, load more
  scores, and return score submission results (#4008), with a 10 s request
  timeout for Games API calls.

`billing.patch` enables `vending_billing` by default in the microG settings
provider so FakeStore (`com.android.vending`) reports real Play Store SKU
prices in the account's region; the microG UI switch can still turn it off.

The workflow builds `:play-services-core:assembleMapboxDefaultRelease` and
`:vending-app:assembleDefaultRelease` with JDK 17, Android SDK 35 and
build-tools 35.0.0, strips non-arm64 native libraries and old signature files
from both APKs, runs `zipalign`, signs with the Kibox release key (`BOKU_*`
secrets), verifies with `apksigner`, and fails if the resulting `.kzip`
exceeds 30 MB. The APKs inside the component are signed with the Kibox key,
not the upstream microG key.

## Archive layout

```
component.json
apks/gmscore.apk      # microG, arm64-v8a only, zipaligned and signed for Kibox
apks/vending.apk      # microG FakeStore, arm64-v8a only, signed for Kibox
LICENSE               # Apache-2.0
LICENSES/*.txt        # third-party license texts from upstream
NOTICE                # upstream source, pin and modification summary
```

`component.json`:

```json
{
  "schema": 1,
  "id": "gms",
  "name": "microG (Play Games)",
  "versionCode": 252432044,
  "versionName": "0.3.22.252432",
  "minKiboxVersion": 1000,
  "apks": [
    {
      "package": "com.google.android.gms",
      "file": "apks/gmscore.apk",
      "sha256": "<apk sha256>",
      "versionName": "0.3.22.252432"
    },
    {
      "package": "com.android.vending",
      "file": "apks/vending.apk",
      "sha256": "<apk sha256>",
      "versionName": "0.3.22.52225"
    }
  ],
  "files": {
    "apks/gmscore.apk": "<apk sha256>",
    "apks/vending.apk": "<apk sha256>",
    "LICENSE": "<sha256>",
    "LICENSES/Apache-2.0.txt": "<sha256>",
    "LICENSES/CC-BY-4.0.txt": "<sha256>",
    "LICENSES/CC0-1.0.txt": "<sha256>",
    "NOTICE": "<sha256>"
  }
}
```

The public index (`mods.json`) carries one entry per component:

```json
{
  "id": "gms",
  "name": "microG (Play Games)",
  "description": "Layanan Google Play pengganti untuk login akun dan Play Games di dalam ruang.",
  "versionCode": 252432044,
  "versionName": "0.3.22.252432",
  "url": "https://raw.githubusercontent.com/aeeL211/kibox-mods/main/packages/gms-252432044.kzip",
  "size": 23456789,
  "sha256": "<kzip sha256>",
  "minKiboxVersion": 1000,
  "notes": [
    "Login Google lewat microG. Dukungan Play Games microG masih parsial.",
    "Build ini memuat patch Play Games Kibox: profil baru, cloud save (snapshot), leaderboard, dan pemulihan akun.",
    "Harga item IAP mengikuti region akun Google lewat FakeStore microG; fallback $0.00 bila harga tidak tersedia.",
    "ID dukungan (Support ID) belum tersinkron (microg/GmsCore#3492)."
  ]
}
```

Publishing uses `tools/package_component.py` and
`tools/update_mods_index.py --component-dist dist --mirror mirror`. The
workflow keeps existing mod entries untouched; the mods publish workflow keeps
existing component entries untouched.

## Host behavior

- Each component APK carries its own optional `versionName`; the host skips
  reinstalling an APK already present in a space with that version.
- `ComponentIndex` parses the `components` array; `ComponentPackageManager`
  downloads `.kzip` archives to a temporary file, checks size and sha256, then
  moves them atomically into `Android/data/aeeL.kibox/files/packages/`. The old
  root-sdcard mirror is no longer used; leftover Kibox archives there are
  removed at startup.
- Manual component updates: copy `<id>-<versionCode>.kzip` (for example
  `gms-252432046.kzip`) into
  `Android/data/aeeL.kibox/files/packages/`. When that filename version is
  newer than the active component and newer than the index version known to
  the app, the Components screen shows the update badge and its update button
  extracts the local archive without downloading it or contacting the index.
  The filename id and version must match `component.json`; archive paths, file
  checksums, APK hashes and `minKiboxVersion` are validated like a downloaded
  package. Older or equal versions are ignored, and an invalid local archive
  leaves the active component untouched.
- `ComponentStore` reads the extracted `filesDir/components/<id>/<versionCode>/`
  directory. Extraction rejects unsafe paths, files not listed in
  `component.json`, checksum mismatches and APK hash mismatches, and removes
  older extracted versions after a successful update.
- `RealKiboxBackend` restores cached `.kzip` archives offline on startup and
  after host updates, so reinstall/update reuses the verified cache. Cached
  archives for older versions are pruned once the active version has been
  installed for more than two days; the active archive stays cached.
- The Components screen lists each component, its global status and per-space
  login state, and the caveat notes from the index. A single enable/disable
  button controls `component_<id>_enabled` in host preferences. Enabling
  installs the APK into every space via
  `BlackBoxCore.installPackageAsUser(File, spaceId)`, creates future spaces
  with it, and reconciles missing or outdated installs on startup and before
  game launch. Disabling uninstalls it from every space via
  `uninstallPackageAsUser(packageName, spaceId)` and removes that package's
  login data in each space; the enabled flag is cleared only after every space
  succeeds. Legacy per-space flags are migrated (enabled if any space was).
- When microG is installed in a space, that space's row shows `Login Google`
  and `Akun`. `ComponentAccounts` maps component `gms` to the
  `com.google.android.gms` APK and the host starts
  `org.microg.gms.auth.login.LoginActivity` (for login) or
  `org.microg.gms.ui.MainSettingsActivity` with `x-gms-settings://accounts`
  through `BoxEngine.startComponentActivity` (`BlackBoxCore.startActivity` in
  the space). The container has one guest process slot, so other guests are
  stopped first, like when launching a game.
- Component install failures are logged and never block a vanilla launch;
  disabled or absent microG leaves the game running vanilla.

## Engine notes (Bcore)

The merged Bcore no longer registers the bokuBOX GMS/account mock proxies
(`GmsProxy`, `GoogleAccountManagerProxy`, `AuthenticationProxy`). They were
inert or returned fake accounts/tokens when triggered. Real per-space accounts
use `IAccountManagerProxy` and `BAccountManager`; microG itself runs as a guest
package inside the space and talks to the binder services exposed by the
container.

## Known risks and manual verification

microG Play Games support is partial. Known upstream issues:

- `microg/GmsCore#3493`: a game without existing Play Games data on the
  account could fail or loop at login. `playgames.patch` includes the
  create-profile dialog (#4063) and cached-profile reset (#4064); verify on a
  device with a fresh account.
- `microg/GmsCore#3492`: Support ID is not synchronized.
- `playgames.patch` is a Kibox backport of open upstream PRs (#4063, #4064,
  #4065, #3898, #4008) plus small compile-safety adjustments; if upstream
  changes those files, rebase the patch on `upstreamTag` and bump `tag`.

Manual checks still required on a device (Phase 3.5): enable microG globally,
verify it is installed in every space, log in to a Google account inside a
space, log in to Play Games in Boku Boku and Stick War: Legacy, and verify
saves/achievements sync. The APK must stay small (microG is not bundled) and a
reinstall must reuse the cached component without redownloading.
