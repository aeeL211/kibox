# CLAUDE_UI_UX_BRIEF.md

Handover brief for a full UI/UX overhaul of Kibox (`aeeL.kibox`) to Jetpack
Compose and Material 3 Expressive. This document is a fact sheet plus working
brief for the next Claude session; the audit session that produced it did not
redesign the UI, did not migrate Views to Compose, and did not add Compose or
Material 3 dependencies.

Scope of this handover: the host launcher UI in `app/src/main/java/aeeL/kibox/ui/`
and the resources it uses. Downloadable mods (`mods/boku`, `mods/swl`,
`mods/bbr2`) own their in-game UI; the host only renders generic mod settings
from the manifest schema in `ModPanel`.

## A. Existing UI inventory

### Entry point and shell

- `app/src/main/AndroidManifest.xml` declares one exported launcher activity,
  `aeeL.kibox.ui.LauncherActivity`, with `MAIN`/`LAUNCHER`, `singleTop`,
  `configChanges="orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden|uiMode"`,
  and manifest `screenOrientation="portrait"`. At runtime
  `LauncherActivity.onCreate()` sets `requestedOrientation =
  ActivityInfo.SCREEN_ORIENTATION_FULL_USER`, so rotation follows the user
  setting. The application class is `.App` (`aeeL.kibox.App`).
- `android:enableOnBackInvokedCallback="true"`. Back is handled through
  `OnBackPressedDispatcher`/`OnBackPressedCallback` in `LauncherActivity`: from
  Home it calls `moveTaskToBack(true)`; from any other mode it calls
  `KiboxActions.back()`.
- Fullscreen: `LauncherActivity.enterFullscreen()` uses `WindowCompat`,
  `WindowInsetsControllerCompat`, hides `systemBars`, uses
  `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`, and configures display-cutout mode
  (`LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS` on API 30+, `SHORT_EDGES` on API 28+).
  The window is edge-to-edge; insets from `systemBars()` and `displayCutout()`
  are captured in `ViewCompat.setOnApplyWindowInsetsListener` and applied in
  `LauncherActivity.applyInsets(immersive)`.
- `app/src/main/res/layout/activity_launcher.xml` (portrait) contains the shell:
  header (`view_header.xml`), content slot, status row (`view_status.xml`),
  `ScanBar`, and a pinned primary `Button`. Landscape uses
  `layout-land/activity_launcher.xml`: header, hero slot, status row and
  primary action in a left column, content in a right column.
- `LauncherActivity.buildShell()` finds all shell views, adds `LoadingView` as
  a full-screen overlay, installs the inset listener, and wires
  `GlyphSpinner` to the status marker. `render(state)` selects a `Screen` for
  `Mode.Home`, `Mode.Game(gameId)` or `Mode.Components`, calls its `bind(state)`
  to obtain `Chrome` (title, idle status, idle tone, optional primary action),
  updates header visibility, primary action, `ScanBar`, status line and loader.
- The header shows the app icon, prompt, title, a refresh/check-updates
  `ImageButton` and a back `ImageButton` (hidden on Home). The status row shows
  a marker glyph, status text with a dimmed second line, and a dismiss action
  when a note is present. Notes are keyed by object identity (`Note`), tracked
  in `KiboxViewModel.dismissedNote`, and re-shown when a new `Note` arrives.
- Loading: `LoadingView` blocks the UI (`body` becomes
  `IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS`) after a 300 ms delay
  (`showLoader` Runnable) for short work. `blocksScreen(state)` in `UiLogic.kt`
  prevents the blocking loader while a package download/install is active so
  progress stays on its page. `LauncherActivity` has `shownStatus` caching and
  status animations (`GlyphSpinner`, `BlinkingCursor`); `onStop` stops
  animations and hides the loader.
- Rotation: `onConfigurationChanged` rebuilds the shell when orientation
  changes (portrait <-> landscape), then re-renders. On portrait wide screens
  (`screenWidthDp > 600`) content is constrained to 560 dp. Landscape moves a
  screen's optional `hero` into the left shell column (`Screen.hero`).

### Screens and flows

- **Home** (`aeeL.kibox.ui.HomeScreen`, `GameCardView` in `HomeScreen.kt`):
  - `KeyedColumn` of game cards for every `GameCatalog` entry (`boku`, `swl`,
    `bbr2`); empty state with `reload` button.
  - Each card (`GameCardView`) uses `BannerView` art (96 dp tall), an
    overlapping 64 dp game icon (`ScreenHost.icon` uses the installed app icon
    or `InitialsDrawable`), `path` label `~/<gameId>`, display name, and mod
    status text with glyph/tone from `Context.modStatus(game)`. If the device
    install is missing, the card adds a warning line. Card click opens the game.
  - Shell idle status reports game count, empty state, or a failed-mod error.
  - Pinned primary action opens Components; its label switches to
    `components_entry_update` when any component has an update.
- **Game** (`aeeL.kibox.ui.GameScreen`, `SpaceChip` in `GameScreen.kt`):
  - Portrait hero (`BannerView` 240 dp, transparent/floating top bar that
    collapses to a solid bar when scrolled past the hero); landscape hero
    (180 dp) is placed in the shell's left column and the top bar is omitted.
  - Hero shows a 104 dp icon, game name and a status summary line (device
    missing, no space, running in selected space, or ready).
  - Space selector: horizontally scrolling `KeyedColumn` of `SpaceChip` buttons
    plus `+` add-space button and `⋯` more button. Selected chip is marked with
    `❯ ` and accent color; running space gets `●`; `contentDescription` includes
    space name, default/running state and mod state. Actions are disabled while
    busy.
  - Details line shows clone status (`clone_installed`, `clone_update`,
    `clone_missing`), per-space mod on/off if a mod is installed, formatted play
    time from `PlayStats` (`playParts`), and "since" date. A retry button appears
    when the game is missing on the device.
  - More menu (`Dialogs.choose`): Copy data (needs at least two spaces; pick
    source, pick target, confirm overwrite with optional empty-source warning),
    Export data ZIP, Import data ZIP (confirm overwrite), Delete space (disabled
    for the default space, danger confirmation). Export uses
    `ActivityResultContracts.CreateDocument("application/zip")`; import uses
    `ActivityResultContracts.OpenDocument()` with `application/zip` and
    `application/x-zip-compressed`.
  - Primary action in the shell: `Buka Play Store` when the device install is
    missing and no clone exists, otherwise `▶ Main · <space>`; the game launch
    path stops other guests, ensures clone/mod/component state through the
    backend.
- **Mod panel** (`aeeL.kibox.ui.ModPanel`, `SwitchRow`, `NumberRow` in
  `ModPanel.kt`):
  - Contained in `GameScreen`; a panel titled `mod · <space>` with optional
    note about mods, installed version/update status, `PackageProgress`,
    download/update buttons, per-space mod enable switch (`SwitchRow` with
    `TermSwitch`), off-hint when disabled, schema-driven settings, and a danger
    "Hapus mod (semua ruang)" button with confirmation.
  - Settings come from `GamePage.modSettings` (`ModSettingValue`):
    `SettingValue.Toggle` renders `SwitchRow` with label, optional description
    and default-difference note; `SettingValue.Number` renders `NumberRow` with
    label/description/default note, minus/plus steppers (step logic in
    `stepDown`/`stepUp`) and tap-to-enter numeric input (`Dialogs.number`), or
    when `options` is non-empty renders a selector button opening
    `Dialogs.choose` with optional per-option descriptions from a dynamic
    `array` resource named `mod_option_desc_<key>` (none currently ship in app
    resources).
  - `PackageProgress` (`KiboxUi.kt`) shows phase/percent, block-bar percent
    text (`█`/`░`), `ScanBar` when indeterminate, bytes read/total via
    `Formatter.formatShortFileSize`, failure message and retry button.
- **Components** (`aeeL.kibox.ui.ComponentsScreen`, `ComponentView`,
  `SpaceInstallRow` in `ComponentsScreen.kt`):
  - Lists `ComponentCard` entries (currently `gms` / microG). Empty state with
    reload button; shell idle status reports component count or failure.
  - Each card shows name, `[UPDATE TERSEDIA]` badge, description, downloaded/
    latest version, `PackageProgress`, download/update button, "already latest"
    label, global enable/disable button with danger confirmation when disabling,
    global enabled status, per-space section header, download-first hint,
    login hint when auth is supported, "no spaces" note, per-space rows, notes
    in warning-tinted panels, and cache note.
  - Per-space `SpaceInstallRow` shows space name, installed/missing status and
    version, and when `authSupported && installed` two buttons: `Login Google`
    and `Akun` (disabled while busy).
- **Dialogs** (`aeeL.kibox.ui.Dialogs`, `Choice` in `Dialogs.kt`):
  - One `AlertDialog` at a time, dismissed on mode change and on activity
    destroy. Methods: `confirm` (positive action, optional danger tint),
    `choose` (custom list of `Choice(label, detail, enabled, selected, danger,
    run)` with single-selection behavior), `pick` (list of string choices), and
    `number` (numeric `EditText`, validated against `minimum..maximum` and step
    grid, error message `mod_setting_range`). All dialogs use a custom title,
    scrolling body, negative cancel button formatted `[ Batal ]`, and monospace
    button typeface.

### Visual system and resources

- Theme: `app/src/main/res/values/themes.xml` defines `Theme.Kibox` (parent
  `@android:style/Theme.Material.NoActionBar`, fullscreen, cutout short edges,
  `forceDarkAllowed=false`, accent, alert dialog theme) and
  `Theme.Kibox.Dialog` (parent `@android:style/Theme.Material.Dialog.Alert`).
  There is no AppCompat/Material Components theme and no `values-night`.
- Colors: `res/values/colors.xml` defines `background` `#0F0D0B`, `surface`
  `#16130F`, `surface_hi` `#1F1A14`, `border` `#2E2820`, `border_hi` `#4A3F2F`,
  `text` `#E8E2D6`, `text_dim` `#9A917F`, `accent` `#D4A86A`, `accent_press`,
  `accent_soft`, `err_press`, `ok` `#7EE787`, `warn` `#E3B341`, `err` `#FF6B6B`.
  It is a dark-only warm near-black/gold terminal palette. Status is always
  paired with a glyph/symbol, never color alone.
- Dimensions/type: `res/values/dimens.xml` has 8/12/16/24 dp spacing, 4 dp
  radius, 1 dp stroke, 52 dp action height, 48 dp minimum touch targets in
  layouts/code, and sp text sizes 20/15/14/12. `res/values/styles.xml` defines
  `Term.Text`, `Term.Text.Title`, `Term.Text.Caption`, `Term.Button`,
  `Term.Button.Danger` (monospace preview/fallback; JetBrains Mono is applied
  in code via `Fonts`). Fonts: `res/font/jetbrains_mono_regular.ttf` and
  `jetbrains_mono_medium.ttf` (fallback `Typeface.MONOSPACE` on load failure).
- Drawables: `bg_button`, `bg_button_danger`, `bg_button_primary`, `bg_dialog`,
  `bg_item`, `bg_logo`, `bg_outline`, `bg_panel`, `bg_row`, `fg_card`,
  `ic_back`, `ic_refresh`; adaptive icon `mipmap-anydpi-v26/app_icon.xml` plus
  PNGs in `mipmap-{ldpi,mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}` (app icon, background,
  foreground). No `banner_<gameId>` drawables currently ship; `BannerView`
  dynamically looks up `banner_<id>` via `resources.getIdentifier` and falls
  back to a blurred enlarged game icon with scanlines and gradient fades.
- Strings: `res/values/strings.xml` and `res/values/strings_ui.xml`; all
  user-facing copy is Indonesian, no localized value folders. `strings_ui.xml`
  was added by the UI rework and is used alongside `strings.xml`.
- Motion and custom views (`Terminal.kt`, `Visuals.kt`):
  - `Glyph` symbols (`●`, `!`, `✗`, `█`, spinner frames), `Fonts`, `Motion`
    (`ValueAnimator.areAnimatorsEnabled` on API 26+, animator duration scale
    fallback), `GlyphSpinner`, `BlinkSpan`, `BlinkingCursor`, `ScanBar`
    (indeterminate 2 dp sliding accent bar).
  - `BannerView` (art/gradient/scrim/scanlines), `TermSwitch` (square block
    switch with animated thumb and `1`/`0` label; row carries semantics),
    private `LogoView` (animated block K logo), `LoadingView` (full-screen
    overlay with logo, prompt text, blinking cursor, `ScanBar`),
    `InitialsDrawable` (dashed box with game initials when icon unavailable).
  - View helpers in `KiboxUi.kt`: `ScreenHost`, `PrimaryAction`, `Chrome`,
    `Screen`, `Holder`, `KeyedColumn` (keyed view reuse to keep focus/scroll),
    `dp`, `color`, `spaced`, `column`, `scrolling`, `label`, `caption`,
    `section`, `button`, `relabel`, `onTap` (haptic feedback), `enable`, `show`,
    `lines`, `panel`, `iconView`, `square`, `progressLine`, `modStatus`,
    `PackageProgress`.
- Current UI limitations observed in code (not a design prescription):
  dark-only theme; no Compose, Navigation, Material Components, or UI test
  dependencies; accessibility semantics currently cover content descriptions,
  headings (`ViewCompat.setAccessibilityHeading`), live regions, switch
  semantics via `AccessibilityDelegate`, and minimum 48 dp targets, but there
  is no instrumented/screenshot UI test; status/translations only Indonesian;
  no light theme or dynamic color; many visuals are custom-drawn Views.

### State contract (`KiboxContract.kt`)

`KiboxUiState` (`mode`, `busy`, `note`, `games`, `game`,
`components`, `updateCheckRunning`); `Mode.Home`, `Mode.Game(gameId)`,
`Mode.Components`; `Note(tone, text)`; `Tone.OK/WARN/ERR`;
`GameCard`; `GamePage` (`game`, `spaces`, `selectedSpaceId`, `playStats`,
`modSettings`, `modEnabled`); `SpaceCard`; `PlayStats`; `PackageState`
(`NotInstalled`, `Idle`, `Downloading(phase, bytesRead, totalBytes)`,
`Installing(label)`, `Failed(message, retryable)`); `Phase`
(`DOWNLOADING`, `VERIFYING`, `EXTRACTING`, `INSTALLING`); `ModSettingValue`;
`SettingValue.Toggle` / `SettingValue.Number(value, default, min, max, step,
unit, options)`; `ComponentCard`; `ComponentSpace`.

`KiboxActions` is the complete UI action surface:

- navigation/refresh: `refresh`, `checkUpdates`, `openGame`, `openComponents`,
  `back`
- spaces: `selectSpace`, `play`, `createSpace`, `deleteSpace`,
  `copySpaceData`, `exportSpaceData(gameId, spaceId, uri)`,
  `importSpaceData(gameId, spaceId, uri)`
- mods: `downloadMod`, `updateMod`, `removeMod`, `setModEnabled`,
  `setModSetting(key, value)`
- components: `downloadComponent(id)`, `updateComponent(id)`,
  `setComponentEnabled(id, enabled)`, `loginComponent(id, spaceId)`,
  `openComponentAccounts(id, spaceId)`

`UiLogic.kt` contains pure helpers covered by `UiLogicTest.kt`: `playParts`,
`initials`, `resourceName`, `stepDown`, `stepUp`, `blocksScreen`, and
`PackageState.working`.

## B. Existing architecture

### Modules and build

- Repo root `/storage/emulated/0/.kibox/kibox` (repo `aeeL211/kibox`, public).
  Modules in `settings.gradle`: `:app`, `:engine:Bcore`,
  `:engine:black-reflection`, `:engine:compiler` (vendored under
  `third_party/blackbox/`), `:mods:api`, `:mods:boku`, `:mods:swl`,
  `:mods:bbr2`.
- `app/build.gradle`: `applicationId`/`namespace` `aeeL.kibox`, `versionCode
  1000`, `versionName "1.0"`, `compileSdk 37` (`compileSdkMinor 2`),
  `minSdk 24`, `targetSdk 28`, `ndkVersion "30.0.16248370"`, only
  `arm64-v8a` ABI filter, Java 21, release `minifyEnabled true` with
  `app/proguard-rules.pro`, `useLegacyPackaging = true`, packaging excludes for
  `libandroidx.graphics.path.so`, `kotlin/**`, `DebugProbesKt.bin`, etc.
  Release signing uses `BOKU_*` environment values when present; CI validates
  and restores them. Lint disables `ExpiredTargetSdkVersion` because targetSdk
  28 is pinned for container behavior.
- App dependencies in `gradle/libs.versions.toml`: `androidx.core:core-ktx`
  1.20.0, `androidx.activity:activity-ktx` 1.13.1,
  `androidx.lifecycle:lifecycle-runtime-ktx` 2.11.1,
  `org.jetbrains.kotlinx:kotlinx-coroutines-android` 1.11.0; test:
  `junit:junit` 4.13.2 and `org.json:json` 20261213. Engine Bcore uses
  `libs.core` (not `core-ktx`) as well. Toolchain: Gradle 9.9.4 wrapper, AGP
  9.5.3, Kotlin Gradle plugin 2.4.21 (AGP 9 built-in Kotlin; no separate Kotlin
  Android plugin), Java 21. No Compose, Material, Navigation, Fragment,
  AppCompat, or Glide/Coil dependencies currently exist.
- `App` (`app/src/main/java/aeeL/kibox/App.kt`) implements `KiboxHost` with a
  lazy process-wide `RealKiboxBackend`, initializes `BlackBoxCore` in
  `attachBaseContext`/`onCreate`, and calls `GameHooks.install()`. Failures
  attaching the container are intentionally not swallowed.

### Packages and ownership

- `aeeL.kibox.ui`: presentation only. `LauncherActivity`, `KiboxViewModel`
  (AndroidViewModel holding `KiboxBackend` via `App as KiboxHost`, with
  `UnwiredBackend` fallback), `KiboxContract`, `KiboxUi`, `HomeScreen`,
  `GameScreen`, `ModPanel`, `ComponentsScreen`, `Dialogs`, `Terminal`,
  `Visuals`, `UiLogic`. Holds no backend reference outside the ViewModel/
  `KiboxActions`.
- `aeeL.kibox.backend.RealKiboxBackend`: implements `KiboxBackend`
  (`KiboxActions` + `StateFlow<KiboxUiState>`). Owns the `BoxEngine`
  (`BlackBoxEngine`), `ModStore`, `ModIndexStore`, `ModPackageManager`,
  `ComponentStore`, `ComponentPackageManager`, `SharedPreferences`, coroutine
  scope on `Dispatchers.Main.immediate`, and package/index caches. Public
  actions mirror `KiboxActions`; long work runs via `runBusy`/IO dispatcher;
  state is published on the main thread via `_state`. Notable flows: refresh
  snapshots spaces/clone/mod/component data; `play` reconciles clone, mod and
  optional component, stops other guests, and launches; `installMod` handles
  index refresh/retry and cache restore; `setModSetting`/`setModEnabled`
  persist per-space mod state; component actions reconcile all spaces and
  update/remove guest installs; `loginComponent`/`openComponentAccounts`
  launch the component's guest activity; offline restore uses cached packages
  and index; notes are published as `Note` objects.
- `aeeL.kibox.container`: `BoxEngine` interface (game install/launch/stop,
  space list/create/delete, copy/export/import, component APK install/version/
  uninstall/activity start), `BlackBoxEngine` implementation using
  `BlackBoxCore`/`BlackBoxCore.getBPackageManager()`, `BoxClientConfiguration`,
  `PlaySession`, `PlayTimeTracker`, `PlayStatsStore`, `Space*` result types,
  `SpaceCopier`, `SpaceArchive` (ZIP export/import with validation and
  rollback).
- `aeeL.kibox.mods`: `ModStore` (per-space activation/settings/state),
  `ModPackageManager` (index/download/verify/cache/extract; reinstall cache
  under `Android/data/aeeL.kibox/files/packages/`), `PackageCleanup`,
  `ModHost` (fail-safe mod load/runtime dispatch), `ModIndex`/`ModIndexStore`,
  `ModFiles`. Host-facing contract in module `:mods:api` under package
  `aeeL.kibox.mods`: `ModEntry`, `ModContext`, `ModManifest`,
  `ModSettingSpec`, `ModManifestParser` (uses `org.json`). Mod modules are
  separate `Android library` projects producing AARs that
  `tools/package_mods.py` packages into `.kmod` archives; `mods/boku` is
  Kotlin UI + native, `mods/swl` and `mods/bbr2` are native-only.
- `aeeL.kibox.components`: `ComponentIndex`/`ComponentManifestParser`/
  `ComponentStore` (`.kzip` manifest/extraction/verification),
  `ComponentPackageManager` (download/cache), `ComponentAccounts` (`gms` maps
  to `com.google.android.gms`, `LoginActivity`, `MainSettingsActivity` with
  `x-gms-settings://accounts`).
- `aeeL.kibox.game`: `GameCatalog` (data entries for Boku Boku
  `com.pixticle.bokuboku`, Stick War: Legacy
  `com.maxgames.stickwarlegacy`, Beach Buggy Racing 2
  `com.vectorunit.cobalt.googleplay`), `GameHooks`.
- Tests under `app/src/test/java/aeeL/kibox/`: `UiLogicTest`,
  `components/{ComponentAccountsTest,ComponentIndexTest,ComponentPackageManagerTest}`,
  `container/{PlayTimeTrackerTest,SpaceArchiveTest,SpaceCopierPathsTest,SpaceSelectionTest}`,
  `game/GameCatalogTest`, `mods/{ModIndexTest,ModPackageManagerTest,ModStoreTest,PackageCleanupTest}`;
  `mods/api/src/test/java/aeeL/kibox/mods/ModManifestParserTest.kt`. No
  instrumentation or screenshot tests exist.

### Runtime/data paths and threading

- Host-owned data is kept outside guest space data. Package caches live under
  `Android/data/aeeL.kibox/files/packages/`; extracted mods under
  `filesDir/mods/<id>/<versionCode>/`; extracted components under
  `filesDir/components/<id>/<versionCode>/`; guest app data is moved to
  external `Android/data/aeeL.kibox/kibox/` (`data/user`, `data/user_de`);
  space OBB under `Android/obb/aeeL.kibox/`; host prefs include selected space
  map, component enable flags and index-check timestamp.
- Coroutines: UI collects `model.state` with `repeatOnLifecycle(STARTED)` in
  `LauncherActivity`; backend uses `SupervisorJob() + Dispatchers.Main.immediate`
  and `withContext(Dispatchers.IO)` for file/container work. `PlaySession`
  runs a daemon scheduler for play-time flushing; play-time files are host
  owned.
- Fail-safe rules: absent/disabled/failed mods do not block vanilla game
  launch; component install failures are logged and do not block launch;
  downloads verify size/sha256 before use; destructive space operations ask
  for confirmation and validate hosts/ZIP paths.

### CI/CD

- `.github/workflows/build.yml` (push `main` + manual): JDK 21, Android SDK
  platform 37.2, build-tools 36.0.0, NDK 30.0.16248370, CMake 4.1.2; validates
  `BOKU_*` secrets, restores the release keystore; runs
  `:mods:api:testDebugUnitTest :app:testDebugUnitTest :mods:api:lintRelease
  :app:lintRelease` with signing env, then `:app:assembleRelease`, uploads an
  artifact (best effort), and publishes `Kibox-<versionName>.apk` to the
  rolling `ci-latest` GitHub release. Release builds require CI secrets.
- `.github/workflows/publish.yml` builds mod AARs and packages `.kmod` files
  with `tools/package_mods.py`, runs `tools/test_package_mods.py` first, and
  publishes packages + `mods.json` to public mirror `aeeL211/kibox-mods`.
- `.github/workflows/component.yml` builds microG from pinned source, packages
  `.kzip`, and publishes the component entry to the same mirror.
  `.github/workflows/kihook-upstream.yml` checks the vendored ShadowHook pin
  weekly.
- Project rule: builds/releases run only in GitHub Actions (no local Gradle,
  NDK, or compiler), push to `main`, watch to green, never commit secrets.
  Docs-only updates (`docs/`, `PLAN.md`, `AGENTS.md`) do not wait for CI.
  `PLAN.md` is the phase checklist and proof log; update it with evidence.
  Chat replies are Indonesian; code, comments, docs, commits, CI are English.

## C. Functional requirements to preserve

- **App identity and constraints**: package/app name `aeeL.kibox` / Kibox,
  `versionCode 1000` / `versionName 1.0` until a release bump; `arm64-v8a`
  only; `minSdk 24`; `targetSdk 28` intentionally pinned for legacy storage and
  container behavior; no Play Store target requirement; no old project/upstream
  branding in user-facing UI; keep engine inside APK and mods/components as
  downloadable packages; APK must not bundle mods or microG.
- **Home**: display the full `GameCatalog`; show installed-on-device state,
  mod state/version/update availability, failed-mod indication, game count;
  allow manual update check; navigate to Game or Components; support empty
  catalog/reload and error notes. Components entry is always reachable and
  signals an available component update.
- **Spaces and game page**: one user/space model shared by all games; space 0
  is Default and cannot be deleted; list/select spaces; create space; copy
  data source -> target with overwrite confirmation and empty-source warning;
  delete non-default space with confirmation; export/import game data ZIP via
  Android file picker with overwrite confirmation and explicit invalid-ZIP
  error; display clone status (`installed`/`needs update`/`missing`), selected
  space mod state, play time (days/hours/minutes) and since date; handle device
  game missing (show Play Store action, still allow previously cloned space to
  play); play stops other guests, ensures clone/mod/component readiness, and
  launches in the selected space; all failures surface as human-readable notes
  and do not corrupt data.
- **Mods**: optional per-game mod package; download/update/remove from public
  index with progress (phase, percent, bytes) and retry on failure; activate
  per selected space; render manifest schema settings (toggle, number with
  min/max/step/unit, option lists) and persist per `(game, space)`; default
  values/descriptions shown; removal affects all spaces and is confirmed as
  destructive; game remains vanilla if mod absent/disabled/fails; engine and
  mod updates must not require reinstall of Kibox.
- **Components (microG)**: optional component download/update with progress;
  global enable/disable across every space (including future spaces); disable
  requires danger confirmation and removes installs plus login data; per-space
  installed/missing status/version; per-space Google login and account screens
  only when supported and installed; component notes/caveats from index are
  visible; download cache survives reinstall over same signature and works
  offline; component failures never block vanilla play; APK remains small.
- **Dialogs and feedback**: confirmation for destructive actions (delete space,
  overwrite copy/import, remove mod, disable component); choose/select dialogs
  including disabled/selected/danger choices; numeric entry validated against
  schema; dismissible status notes with OK/WARN/ERR tone; progress must stay
  visible during package operations; blocking loader only for short non-package
  work; haptic feedback on taps; accessibility semantics/announcements for
  state, progress and headings.
- **Persistence and isolation**: never unexpectedly delete/rewrite space data,
  clone state, settings, play stats or host files; host-owned files stay
  outside guest trees; export/import validate paths and rollback; old package
  archive cleanup after 2 days for active installed version; no silent
  auto-install; package caches and host state survive APK updates/reinstall;
  selected space per game and prefs remain functional.
- **Behavior under edge states**: busy/disabled controls; no overlapping work;
  loading/empty/error/offline/failed package states; rotation/configuration
  change; back behavior; dialog dismissal on mode change/destroy; animations
  respect system animation setting (`Motion.enabled`); no crashes from missing
  device game, absent component/mod, or backend not wired (`UnwiredBackend`).

## D. Migration context

- **Why migrate**: current UI is a single Activity with custom Views, manual
  shell updates, `KeyedColumn` reuse, imperative dialogs, and hand-drawn
  visuals. It has no Compose, Navigation, Material Components, or UI tests.
  The redesign is expected to move to Jetpack Compose + Material 3 Expressive
  while retaining the existing state/action contract and backend.
- **Toolchain snapshot (verify stable versions against official sources before
  editing)**: Gradle 9.9.4, AGP 9.5.3, Kotlin 2.4.21, Java 21, compileSdk 37.2,
  minSdk 24, targetSdk 28. Kotlin 2.4.21 is pinned because build-tools 36.0.0
  d8 only understands Kotlin metadata through 2.4.0 (2.5.0 emits malformed
  metadata warnings and changes mod bytecode); bump it only with build-tools.
  AndroidX: core-ktx 1.20.0, activity-ktx 1.13.1,
  lifecycle-runtime-ktx 2.11.1, coroutines 1.11.0; test junit 4.13.2, org.json
  20261213. No Compose/Material BOM or Compose compiler plugin is declared in
  `gradle/libs.versions.toml` or `app/build.gradle`. Compose requires the
  Kotlin Compose compiler integration for Kotlin 2.x and a `compose = true`
  build feature (check current AGP/Kotlin docs); choose only verified stable
  releases and place versions in the version catalog.
- **Integration points**:
  - `LauncherActivity` already extends `ComponentActivity`, so Compose
    `setContent` can replace the XML shell without changing the Activity base
    class. Existing `ActivityResultContracts` for ZIP create/open must remain
    wired to backend actions. `OnBackPressedDispatcher` behavior
    (`mode == Home -> moveTaskToBack`, else `actions.back()`) and fullscreen/
    insets/cutout handling must be preserved or deliberately redesigned.
  - `KiboxViewModel` exposes `StateFlow<KiboxUiState>` and `KiboxActions`.
    Compose should collect this state (lifecycle-aware) and call actions; do
    not duplicate business logic. `dismissedNote` is currently Activity/UI
    state and should be modeled explicitly in the new UI.
  - Dialog state (`Dialogs`) is imperative and owned by `LauncherActivity`/
    `ScreenHost`. Compose migrations should use Compose dialog/sheet state and
    preserve validation, danger tinting, single-dialog behavior, and dismissal.
  - `ScreenHost` supplies context callbacks (`openStore`, `pickExportZip`,
    `pickImportZip`) and icon loading (`PackageManager` app icon or
    `InitialsDrawable`); reproduce these without moving I/O into composables.
  - Preserve `GameScreen`'s landscape two-pane behavior, portrait collapsible
    hero bar, `screenWidthDp > 600` max-width 560 dp behavior, and shell
    status/loader/primary-action structure (or redesign with equivalent
    behavior and document changes).
  - Dynamic resources to account for: `BannerView` looks up
    `banner_<gameId>` drawable (fallback currently blurred icon; no banner
    assets ship), `NumberRow` looks up optional
    `mod_option_desc_<settingKey>` string-array, and `resourceName` normalizes
    ids/keys. Keep these extension hooks or replace with an equivalent
    mechanism.
  - Resource tokens (`colors.xml`, `dimens.xml`, `styles.xml`, `themes.xml`,
    strings in `strings.xml`/`strings_ui.xml`, fonts, icons, drawables) may be
    reused, mapped to Compose theme tokens, or replaced; remove old XML
    resources only after verifying no remaining references (including dynamic
    lookups and tests). Keep Indonesian user-facing copy unless intentionally
    localized; there are currently no translated value folders.
  - Motion/accessibility: preserve reduced-motion handling
    (`Motion.enabled`), `LoadingView`/`GlyphSpinner`/`BlinkingCursor`/`ScanBar`
    semantics or replace with Compose equivalents that still announce progress
    (`accessibilityLiveRegion`, content descriptions, switch semantics, 48 dp
    targets). Compose adds dependencies/APK size; verify release size and
    R8/proguard interactions. Existing `-keep class aeeL.kibox.** { *; }`,
    `kotlin.**` keeps (needed for downloadable Kotlin mods), PairIP, BlackBox
    keeps must not be broken. `packaging` excludes and
    `useLegacyPackaging = true` are size/behavior sensitive.
- **Validation and delivery constraints**: only GitHub Actions builds/tests/
  lint; no local Gradle/NDK/compiler; push to `main` and watch workflows;
  only claim done on green CI; update `PLAN.md` checkboxes and Progress Log
  with CI IDs/evidence; keep `AGENTS.md` rules (load skills, compact code,
  minimal changes, no `---`/`===` comment dividers, English code/docs, no old
  branding, no secrets). Existing manual device checks in `PLAN.md` (phases
  1.10, 2.9, 3.5, 6.6) remain pending operator hardware validation; UI
  migrations need their own device checks for TalkBack, font scaling, reduced
  motion, portrait/landscape, tablets/notches, rotation during download/loader,
  and dark/light appearance.
- **Known current debt relevant to UI work**: no automated UI tests; no light
  theme; accessibility coverage is partial; many visuals are custom-drawn
  Views; dialogs are imperative; app has `targetSdk 28` so some modern platform
  behaviors are intentionally old; uncommitted local BBR2 `skip_tutorial`
  changes (if present in a workspace) are user work and must not be discarded;
  microG Play Games behavior still needs real-device verification; demo/sample
  no banners currently exist.

## E. Official references and Claude responsibilities

### Verified official references

Use these official pages as starting points and re-check exact current stable
artifact versions and APIs before implementing (do not copy version numbers
from this brief without verification):

- Android Developers: <https://developer.android.com/>
- Jetpack Compose overview: <https://developer.android.com/develop/ui/compose>
- Material 3 in Compose: <https://developer.android.com/develop/ui/compose/designsystems/material3>
  (the page covers Material 3 Expressive guidance and links to current
  component/design resources)
- Compose Material 3 releases: <https://developer.android.com/jetpack/androidx/releases/compose-material3>
- Compose BOM mapping: <https://developer.android.com/develop/ui/compose/bom/bom-mapping>
- Migrating XML Views to Compose: <https://developer.android.com/develop/ui/compose/migrate/migrate-xml-views-to-jetpack-compose>
- Compose state: <https://developer.android.com/develop/ui/compose/state>
- Compose accessibility: <https://developer.android.com/develop/ui/compose/accessibility>
- Compose testing: <https://developer.android.com/develop/ui/compose/testing>
- Compose adaptive layouts: <https://developer.android.com/develop/ui/compose/layouts/adaptive>
- Compose window insets: <https://developer.android.com/develop/ui/compose/layouts/insets>
- Compose performance: <https://developer.android.com/develop/ui/compose/performance>

Do not assume unverified deep links; the former
`.../designsystems/material3-expressive` URL is not an official page. Verify
Compose compiler/Kotlin plugin setup from the current official Compose/Kotlin
documentation before changing Gradle.

### Claude responsibilities

1. **Independent UI/UX analysis**: read this brief, `AGENTS.md`, `PLAN.md`,
   `KiboxContract.kt`, all `aeeL.kibox.ui` sources, `RealKiboxBackend.kt`, and
   relevant resources yourself. Produce your own audit of user journeys,
   information architecture, visual hierarchy, interaction defects, copy,
   accessibility, responsiveness, and motion; challenge this brief where
   evidence warrants. Do not skip analysis or treat this brief as a finished
   visual design.
2. **Visual direction and design system**: define a modern Material 3
   Expressive direction for Kibox (color roles/dark and light schemes,
   typography, shape, elevation/surfaces, motion, iconography, spacing,
   component styles, and an explicit theme/token map) while keeping Kibox's
   identity and all functional semantics. Document the design system and
   principles in the repo before/with implementation.
3. **Screen and flow redesign**: redesign Home, Game (hero, space selector,
   more menu, stats, mod panel), Components (global download/enable and
   per-space login/account), dialogs/sheets, loading/status/primary action
   shell, and all empty/loading/busy/error/offline/success states. Preserve
   every action/state in `KiboxContract.kt`, every confirmation rule, and all
   strings/semantics needed for Indonesian users. Include responsive layouts
   for portrait, landscape, tablets/foldables, cutouts, and system bars.
4. **Compose + Material 3 Expressive implementation**: implement the redesign
   with Jetpack Compose and Material 3 Expressive using verified stable
   versions. Add only dependencies/plugins actually required, update
   `gradle/libs.versions.toml`/`app/build.gradle`/ProGuard/packaging as needed,
   and keep the Activity entry, SAF result contracts, fullscreen/insets, back
   handling, rotation/config changes, and process-wide `KiboxHost` wiring
   working. Preserve existing backend/API behavior; adapters are allowed, logic
   moves are not.
5. **Migration strategy and reusable components**: choose an incremental,
   build-green migration plan (for example vertical slices or staged screen
   replacement), define reusable Compose components/design tokens, decide what
   custom Views/resources to keep temporarily versus remove, and avoid a
   risky big-bang rewrite. Keep diffs reviewable and remove dead code/resources
   only after reference checks. Add focused tests for new non-trivial logic.
6. **Preserve business logic and safety**: do not change `RealKiboxBackend`
   semantics, package verification/caching, mod fail-safe behavior, space
   isolation/export/import validation/rollback, component global enable
   semantics, destructive confirmations, or download/progress state machines
   unless fixing a separately identified bug. UI must remain a pure projection
   of `KiboxUiState` plus explicit UI-only state (dialogs, dismissed notes,
   transient inputs).
7. **Accessibility, responsiveness, dark/light, and state handling**:
   implement TalkBack labels/roles/headings/live regions, focus order and
   visibility across overlays/dialogs, 48 dp touch targets, color contrast,
   font scaling (sp), reduced-motion support, switch/button semantics,
   destructive action clarity, orientation/tablet layouts, window insets/
   cutouts/IME handling, and complete dark/light theme behavior (or document
   any intentionally unsupported mode). Verify all loading, empty, error,
   offline, busy, retry, and progress states; preserve state across rotation
   and configuration changes.
8. **CI validation and project discipline**: follow `AGENTS.md` and `PLAN.md`
   announcements and rules. Run builds/tests/lint only through GitHub Actions:
   push `main`, watch workflows, fix failures until green; do not report
   success without green CI evidence. Keep `:mods:api:testDebugUnitTest`,
   `:app:testDebugUnitTest`, `:mods:api:lintRelease`, `:app:lintRelease`, and
   `:app:assembleRelease` passing; add Compose UI/instrumentation or JVM tests
   where they can run in the project's CI budget and document what cannot run.
   Verify the release APK remains `arm64-v8a` only, carries no mods/microG,
   and stays within size expectations. Update `PLAN.md` checklists and
   Progress Log with commit/CI/APK evidence, update docs that changed, and keep
   chat replies in Indonesian while code/comments/docs/commits/CI remain
   English.
9. **Deliverable discipline**: keep Claude-generated deliverable zips in
   `/storage/emulated/0/Download/`; validate there; copy only integrated source
   files into the repo when implementing. Do not put deliverables into
   `.kibox/` workspace folders. Do not commit secrets or generated build
   outputs.
