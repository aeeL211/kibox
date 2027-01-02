#!/usr/bin/env python3
"""Self-check for tools/check_kihook_upstream.py using a fake git on PATH."""

import os
import pathlib
import stat
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent
SCRIPT = ROOT / "check_kihook_upstream.py"
REPOSITORY = "https://github.com/bytedance/android-inline-hook.git"
BRANCH = "main"
PINNED = "6db881581301733d1a305d21f37b6596a3bf5912"
LATEST = "0123456789abcdef0123456789abcdef01234567"
FAKE_GIT = """#!/bin/sh
printf '%s\\n' "$@" > "$FAKE_GIT_ARGS"
if [ -n "${FAKE_GIT_ERROR:-}" ]; then
  printf '%s\\n' "$FAKE_GIT_ERROR" >&2
  exit 128
fi
printf '%s\\trefs/heads/%s\\n' "$FAKE_GIT_SHA" "$FAKE_GIT_BRANCH"
"""


def write_pin(path: pathlib.Path, commit: str) -> None:
    path.write_text(
        f"repository={REPOSITORY}\nbranch={BRANCH}\ncommit={commit}\nversion=2.0.1\n",
        encoding="utf-8",
    )


def run_checker(upstream: pathlib.Path, env: dict[str, str], *extra: str):
    return subprocess.run(
        [sys.executable, str(SCRIPT), "--upstream", str(upstream), *extra],
        env=env,
        capture_output=True,
        text=True,
    )


def main() -> None:
    with tempfile.TemporaryDirectory() as temp:
        root = pathlib.Path(temp)
        bin_dir = root / "bin"
        bin_dir.mkdir()
        fake_git = bin_dir / "git"
        fake_git.write_text(FAKE_GIT, encoding="utf-8")
        fake_git.chmod(fake_git.stat().st_mode | stat.S_IXUSR)
        args_log = root / "git-args.txt"
        upstream = root / "UPSTREAM"
        write_pin(upstream, PINNED)

        def env_for(**overrides: str) -> dict[str, str]:
            env = os.environ.copy()
            env["PATH"] = f"{bin_dir}{os.pathsep}{env.get('PATH', '')}"
            env["FAKE_GIT_ARGS"] = str(args_log)
            env["FAKE_GIT_BRANCH"] = BRANCH
            env.update(overrides)
            return env

        current = run_checker(upstream, env_for(FAKE_GIT_SHA=PINNED))
        assert current.returncode == 0, (current.returncode, current.stdout, current.stderr)
        assert "is current" in current.stdout, current.stdout
        assert args_log.read_text(encoding="utf-8").splitlines() == [
            "ls-remote",
            REPOSITORY,
            f"refs/heads/{BRANCH}",
        ]

        stale = run_checker(upstream, env_for(FAKE_GIT_SHA=LATEST))
        assert stale.returncode == 1, (stale.returncode, stale.stdout, stale.stderr)
        assert "is stale" in stale.stdout, stale.stdout
        assert f"pinned: {PINNED}" in stale.stdout, stale.stdout
        assert f"latest: {LATEST}" in stale.stdout, stale.stdout

        failed = run_checker(
            upstream, env_for(FAKE_GIT_SHA=LATEST, FAKE_GIT_ERROR="fatal: network down")
        )
        assert failed.returncode == 2, (failed.returncode, failed.stdout, failed.stderr)
        assert "check failed" in failed.stderr, failed.stderr
        assert "fatal: network down" in failed.stderr, failed.stderr

        override = run_checker(
            upstream,
            env_for(FAKE_GIT_ERROR="git must not run"),
            "--remote-commit",
            LATEST,
        )
        assert override.returncode == 1, (override.returncode, override.stdout, override.stderr)
        assert f"latest: {LATEST}" in override.stdout, override.stdout

        print("check_kihook_upstream self-check passed")


if __name__ == "__main__":
    main()
