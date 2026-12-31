#!/usr/bin/env python3
"""Updates mods.json in the public mirror checkout from packaged mod outputs."""

import argparse
import hashlib
import json
import pathlib

RAW_BASE = "https://raw.githubusercontent.com/aeeL211/kibox-mods/main/packages"


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dist", required=True, type=pathlib.Path)
    parser.add_argument("--mirror", required=True, type=pathlib.Path)
    args = parser.parse_args()

    mirror = args.mirror
    index_path = mirror / "mods.json"
    components = []
    if index_path.is_file():
        components = json.loads(index_path.read_text(encoding="utf-8")).get("components", [])
    mods = []
    for meta_file in sorted((args.dist / "meta").glob("*.json")):
        meta = json.loads(meta_file.read_text(encoding="utf-8"))
        package = args.dist / f"{meta['id']}-{meta['versionCode']}.kmod"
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
    index = {"schema": 1, "mods": mods, "components": components}
    index_path.write_text(json.dumps(index, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
