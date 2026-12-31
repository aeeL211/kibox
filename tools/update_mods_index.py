#!/usr/bin/env python3
"""Updates mods.json in the public mirror checkout from packaged outputs."""

import argparse
import hashlib
import json
import pathlib

RAW_BASE = "https://raw.githubusercontent.com/aeeL211/kibox-mods/main/packages"


def load_index(index_path: pathlib.Path) -> dict:
    if index_path.is_file():
        index = json.loads(index_path.read_text(encoding="utf-8"))
        if index.get("schema") != 1:
            raise SystemExit(f"unsupported index schema in {index_path}")
        return index
    return {"schema": 1, "mods": [], "components": []}


def read_entries(meta_dir: pathlib.Path, pattern: str) -> list[dict]:
    if not meta_dir.is_dir():
        return []
    entries = []
    for meta_file in sorted(meta_dir.glob("*.json")):
        meta = json.loads(meta_file.read_text(encoding="utf-8"))
        package = meta_dir.parent / pattern.format(**meta)
        if not package.is_file():
            raise SystemExit(f"missing package {package} for {meta_file}")
        entries.append((meta, package))
    return entries


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dist", type=pathlib.Path)
    parser.add_argument("--component-dist", type=pathlib.Path)
    parser.add_argument("--mirror", required=True, type=pathlib.Path)
    args = parser.parse_args()
    if args.dist is None and args.component_dist is None:
        parser.error("at least one of --dist or --component-dist is required")

    index_path = args.mirror / "mods.json"
    index = load_index(index_path)

    if args.dist is not None:
        mods = []
        for meta, package in read_entries(args.dist / "meta", "{id}-{versionCode}.kmod"):
            data = package.read_bytes()
            mods.append(
                {
                    "id": meta["id"],
                    "game": meta["game"],
                    "versionCode": meta["versionCode"],
                    "versionName": meta["versionName"],
                    "url": f"{RAW_BASE}/{package.name}",
                    "size": len(data),
                    "sha256": hashlib.sha256(data).hexdigest(),
                    "minKiboxVersion": meta["minKiboxVersion"],
                    "notes": meta["notes"],
                }
            )
        if not mods:
            raise SystemExit(f"no package metadata found under {args.dist / 'meta'}")
        index["mods"] = mods

    if args.component_dist is not None:
        components = {
            entry.get("id"): entry for entry in index.get("components", [])
            if isinstance(entry, dict) and entry.get("id")
        }
        updated = 0
        for meta, package in read_entries(
            args.component_dist / "meta", "{id}-{versionCode}.kzip"
        ):
            data = package.read_bytes()
            components[meta["id"]] = {
                "id": meta["id"],
                "name": meta["name"],
                "description": meta.get("description", ""),
                "versionCode": meta["versionCode"],
                "versionName": meta["versionName"],
                "url": f"{RAW_BASE}/{package.name}",
                "size": len(data),
                "sha256": hashlib.sha256(data).hexdigest(),
                "minKiboxVersion": meta["minKiboxVersion"],
                "notes": meta.get("notes", []),
            }
            updated += 1
        if updated == 0:
            raise SystemExit(
                f"no component metadata found under {args.component_dist / 'meta'}"
            )
        index["components"] = [components[key] for key in sorted(components)]

    index.setdefault("mods", [])
    index.setdefault("components", [])
    index_path.write_text(json.dumps(index, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
