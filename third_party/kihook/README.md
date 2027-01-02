# kihook

`kihook` is Kibox's renamed vendored copy of ByteDance's
[ShadowHook](https://github.com/bytedance/android-inline-hook), built into the
host `libkibox.so` so downloadable mod `.so` files do not embed a second copy
of the inline hook engine.

- Upstream repository: `https://github.com/bytedance/android-inline-hook.git`
- Upstream commit: `6db881581301733d1a305d21f37b6596a3bf5912`
- Upstream version: `2.0.1`
- License: MIT (see `LICENSE`; `third_party/xdl` and `third_party/lss` keep
  their own LICENSE files)

## Local changes

- Renamed the public API, header, and library base names from `shadowhook` to
  `kihook` (`include/kihook.h`).
- Removed `sh_jni.c` from the build; `libkibox.so` exports the kihook API for
  mods instead of shipping a Java wrapper.
- `sh_linker.c`: the DL-open monitor requires linker private symbols and the
  `libkihook_nothing.so` probe, which Kibox does not ship. When the monitor
  cannot start, initialization keeps going without it because hook targets
  live in already-loaded ELFs.
- `libkibox.so` exports the kihook and xdl public symbols through
  `third_party/blackbox/Bcore/src/main/cpp/exports.map`.

`tools/check_kihook_upstream.py` verifies this pin matches the latest commit on
upstream `main`.
