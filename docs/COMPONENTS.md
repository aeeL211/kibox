# Components (`.kzip`) and microG

Components are optional downloads that are not bundled in the Kibox APK. The
first component is microG (`id: gms`), used for Google account login and Play
Games inside a space. The host downloads, verifies, caches and extracts the
`.kzip`, then installs its APK into a chosen space through the container.

## Pinned upstream

The pin lives in `components/gms/pin.json` and is the single source of truth
for the build workflow and packaging script:

- Upstream: `https://github.com/microg/GmsCore.git`
- Tag: `v0.3.19.252432`
- Commit: `998388eba3cc2e09deae4a5387c962e3fc6770e4`
- Version: `0.3.19.252432` (`versionCode` `252432038`)
- Package: `com.google.android.gms`
- License: Apache-2.0, with `LICENSE` and `LICENSES/{Apache-2.0,CC-BY-4.0,CC0-1.0}.txt`

microG computes its version from git tags. CI applies
`components/gms/build.patch` on top of the pinned tag, commits the patch and
re-points the tag at that commit so the version stays `0.3.19.252432` without
a dirty or post-tag suffix.

The patch keeps the build small enough for the component budget:

- Only the `arm64-v8a` ABI is built and packaged.
- The ML Kit barcode/document scanner modules (OpenCV, CameraX) are removed,
  including their activities in the manifest and the core scanner screen.
- Mapbox/vtm map rendering runtimes are not packaged.
- `modules.nearby=false` disables the Nearby module.

The workflow builds `:play-services-core:assembleMapboxDefaultRelease` with
JDK 17, Android SDK 35 and build-tools 35.0.0, strips non-arm64 native
libraries and old signature files, runs `zipalign`, signs with the Kibox
release key (`BOKU_*` secrets), verifies with `apksigner`, and fails if the
resulting `.kzip` exceeds 30 MB. The APK inside the component is signed with
the Kibox key, not the upstream microG key.

## Archive layout

```
component.json
apks/gmscore.apk      # microG, arm64-v8a only, zipaligned and signed for Kibox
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
  "versionCode": 252432038,
  "versionName": "0.3.19.252432",
  "minKiboxVersion": 1000,
  "apks": [
    {
      "package": "com.google.android.gms",
      "file": "apks/gmscore.apk",
      "sha256": "<apk sha256>"
    }
  ],
  "files": {
    "apks/gmscore.apk": "<apk sha256>",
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
  "versionCode": 252432038,
  "versionName": "0.3.19.252432",
  "url": "https://raw.githubusercontent.com/aeeL211/kibox-mods/main/packages/gms-252432038.kzip",
  "size": 23456789,
  "sha256": "<kzip sha256>",
  "minKiboxVersion": 1000,
  "notes": [
    "Login Google dan Play Games lewat microG. Dukungan Play Games microG masih parsial.",
    "Game yang belum punya data Play Games bisa gagal login (microg/GmsCore#3493); inisialisasi sekali dengan Play Games asli.",
    "ID dukungan (Support ID) belum tersinkron (microg/GmsCore#3492)."
  ]
}
```

Publishing uses `tools/package_component.py` and
`tools/update_mods_index.py --component-dist dist --mirror mirror`. The
workflow keeps existing mod entries untouched; the mods publish workflow keeps
existing component entries untouched.

## Host behavior

- `ComponentIndex` parses the `components` array; `ComponentPackageManager`
  downloads `.kzip` archives to a temporary file, checks size and sha256, then
  moves them atomically into `Android/data/aeeL.kibox/files/packages/` and
  optionally mirrors them to `/storage/emulated/0/Kibox/packages/`.
- `ComponentStore` reads the extracted `filesDir/components/<id>/<versionCode>/`
  directory. Extraction rejects unsafe paths, files not listed in
  `component.json`, checksum mismatches and APK hash mismatches, and removes
  older extracted versions after a successful update.
- `RealKiboxBackend` restores cached `.kzip` archives offline on startup and
  after host updates, so reinstall/update reuses the verified cache.
- The Components screen lists each component, its per-space state, and the
  caveat notes from the index. Installing into a space calls
  `BlackBoxCore.installPackageAsUser(File, spaceId)`; uninstalling calls
  `uninstallPackageAsUser(packageName, spaceId)` so other spaces keep their
  copy.
- Installing a component records a per-space, per-component flag in host
  preferences. Before launching a game, the host checks each downloaded
  component whose flag is set or that is already present in that space, and
  reinstalls or updates it from the verified extracted APK if needed. Failures
  are logged and never block a vanilla launch.
- A space that has never had microG installed (and has no flag) is left alone;
  no component is installed silently.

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
  account can fail or loop at login. Workaround: initialize game data once
  with the real Play Games app, then sign in with microG.
- `microg/GmsCore#3492`: Support ID is not synchronized.

Manual checks still required on a device (Phase 3.5): install microG into a
space, log in to a Google account inside the space, log in to Play Games in
Boku Boku and Stick War: Legacy, and verify saves/achievements sync. The APK
must stay small (microG is not bundled) and a reinstall must reuse the cached
component without redownloading.
