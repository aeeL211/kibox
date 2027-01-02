# Kibox

Multi-space Android game container (`aeeL.kibox`) with downloadable per-game
mods and optional downloadable components (microG for Google Play Games).
The installed APK carries only the host app and the container engine.

## Features

- Isolated spaces share the same game catalog; each space has its own clone,
  settings, play stats and game data.
- Guest app data lives in `Android/data/aeeL.kibox/kibox/`; older internal
  data is migrated on boot without overwriting newer files.
- Mods are `.kmod` packages with a Kotlin menu (Boku) or native hooks (SWL,
  BBR2). The inline hook engine `kihook` (renamed ShadowHook) lives in the host
  `libkibox.so`, so mod `.so` files stay small.
- microG (`gms`) is downloaded once, cached under
  `Android/data/aeeL.kibox/files/packages/`, and enabled for every space at
  once. Disabling removes it from all spaces and deletes its login data.
- A game space's data can be exported to and imported from a ZIP archive using
  Android's built-in file picker, with validated paths and rollback on failure.
- No storage permission is needed for the ZIP picker; host-owned files are
  excluded from exports and protected during imports and space copies.

See `PLAN.md` for the architecture and the progress checklist, `docs/` for the
package formats, and `AGENTS.md` for working rules.
