# kihook (vendored ShadowHook)

`kihook` is Kibox's renamed vendored copy of ByteDance's
[ShadowHook](https://github.com/bytedance/android-inline-hook), built into the
host `libkibox.so`. The local changes (rename, build split, and the
`sh_linker.c` KIBOX patch) are listed in
[`third_party/kihook/README.md`](../third_party/kihook/README.md).

## Pin

[`third_party/kihook/UPSTREAM`](../third_party/kihook/UPSTREAM) records the
upstream `repository`, `branch`, full 40-character `commit`, and `version`.
The pin is the source of truth for freshness checks.

## Freshness check

`python3 tools/check_kihook_upstream.py` reads the pin and resolves the latest
commit on the branch with `git ls-remote` (no GitHub API or token). Exit codes:
`0` current, `1` stale (newer upstream commit), `2` check failed. Options:
`--upstream PATH`, `--git PATH`, `--remote-commit SHA` (for offline tests).
The self-check runs with `python3 tools/test_check_kihook_upstream.py`.

[`.github/workflows/kihook-upstream.yml`](../.github/workflows/kihook-upstream.yml)
runs weekly (Monday 03:00 UTC) and on manual dispatch. A current pin is green.
A stale pin opens an issue titled `kihook: sync upstream ShadowHook`, or
comments on the existing open one, so duplicates are avoided; it never pushes
to `main`. A failed check (network or parse error) only emits a warning and
does not fail the run or open an issue.

## Updating the pin

1. Copy `shadowhook/src/main/cpp` from the new upstream commit into
   `third_party/kihook`.
2. Re-apply the rename from `shadowhook` to `kihook` (API, header, library
   base names, include paths).
3. Re-apply the `sh_linker.c` KIBOX patch described in
   `third_party/kihook/README.md`.
4. Update `third_party/kihook/UPSTREAM` and the commit/version in
   `third_party/kihook/README.md`.
5. Rebuild is done in CI only; bump `versionCode`/`versionName` in
   `tools/package_mods.py` and its test for any mod affected by the engine
   update.
6. Run `python3 tools/check_kihook_upstream.py` to confirm the pin is current,
   then close the tracking issue after the sync lands on `main`.
