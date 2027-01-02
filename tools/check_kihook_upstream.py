#!/usr/bin/env python3
"""Checks whether third_party/kihook/UPSTREAM pins the latest upstream commit.

Exit codes: 0 current, 1 stale (update available), 2 check failed.
"""

import argparse
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
DEFAULT_UPSTREAM = ROOT / "third_party" / "kihook" / "UPSTREAM"
SHA_RE = re.compile(r"^[0-9a-f]{40}$")
EXIT_CURRENT = 0
EXIT_STALE = 1
EXIT_ERROR = 2


def read_pin(path: pathlib.Path) -> tuple[str, str, str]:
    values: dict[str, str] = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        key, sep, value = line.partition("=")
        if sep:
            values[key.strip()] = value.strip()
    missing = [key for key in ("repository", "branch", "commit") if not values.get(key)]
    if missing:
        raise ValueError(f"{path}: missing {', '.join(missing)}")
    commit = values["commit"].lower()
    if not SHA_RE.fullmatch(commit):
        raise ValueError(f"{path}: commit must be a 40-character hex SHA")
    return values["repository"], values["branch"], commit


def resolve_latest_commit(
    git: str, repository: str, branch: str, remote_commit: str | None
) -> str:
    if remote_commit is not None:
        sha = remote_commit.strip().lower()
        if not SHA_RE.fullmatch(sha):
            raise RuntimeError(f"invalid --remote-commit {remote_commit!r}")
        return sha

    result = subprocess.run(
        [git, "ls-remote", repository, f"refs/heads/{branch}"],
        capture_output=True,
        text=True,
        timeout=60,
    )
    if result.returncode != 0:
        detail = result.stderr.strip() or f"exit code {result.returncode}"
        raise RuntimeError(f"git ls-remote failed: {detail}")

    ref = f"refs/heads/{branch}"
    for line in result.stdout.splitlines():
        fields = line.split()
        if len(fields) == 2 and fields[1] == ref:
            sha = fields[0].lower()
            if not SHA_RE.fullmatch(sha):
                raise RuntimeError(f"unexpected ls-remote SHA {sha!r}")
            return sha
    raise RuntimeError(f"branch {branch!r} not found in {repository}")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument(
        "--upstream",
        type=pathlib.Path,
        default=DEFAULT_UPSTREAM,
        help="path to the kihook UPSTREAM pin file",
    )
    parser.add_argument("--git", default="git", help="git executable to run")
    parser.add_argument(
        "--remote-commit",
        help="compare against this commit instead of running git ls-remote",
    )
    args = parser.parse_args(argv)

    try:
        repository, branch, pinned = read_pin(args.upstream)
        latest = resolve_latest_commit(args.git, repository, branch, args.remote_commit)
    except (OSError, ValueError, RuntimeError, subprocess.TimeoutExpired) as error:
        print(f"kihook upstream check failed: {error}", file=sys.stderr)
        return EXIT_ERROR

    if pinned == latest:
        print(f"kihook upstream is current: {branch} @ {pinned}")
        return EXIT_CURRENT

    print("kihook upstream is stale")
    print(f"repository: {repository}")
    print(f"branch: {branch}")
    print(f"pinned: {pinned}")
    print(f"latest: {latest}")
    print("Update third_party/kihook from the latest upstream commit; see docs/KIHOOK.md")
    return EXIT_STALE


if __name__ == "__main__":
    sys.exit(main())
