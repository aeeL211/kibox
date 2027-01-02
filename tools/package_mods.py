#!/usr/bin/env python3
"""Packages built mod AARs into .kmod archives and index metadata."""

import argparse
import hashlib
import json
import pathlib
import subprocess
import sys
import tempfile
import zipfile

ABI = "arm64-v8a"
MIN_KIBOX_VERSION = 1000
ZIP_TIME = (2020, 1, 1, 0, 0, 0)
MODS = [
    {
        "id": "boku",
        "name": "Boku Boku Mod",
        "game": "com.pixticle.bokuboku",
        "versionCode": 1601,
        "versionName": "1.7",
        "native": "lib/arm64-v8a/libbokumod.so",
        "dex": "classes.dex",
        "entry": "aeeL.mods.Bootstrap",
        "settings": [],
        "notes": "",
    },
    {
        "id": "swl",
        "name": "SWL Mod",
        "game": "com.maxgames.stickwarlegacy",
        "versionCode": 1201,
        "versionName": "1.3",
        "native": "lib/arm64-v8a/libswlmod.so",
        "dex": None,
        "settings": [
            {"type": "toggle", "key": "free_iap", "label": "Pembelian gratis", "default": True},
            {"type": "toggle", "key": "infinity_pack", "label": "Paket infinity", "default": True},
            {"type": "toggle", "key": "no_ads", "label": "Tanpa iklan", "default": True},
            {"type": "toggle", "key": "unlock_skins", "label": "Buka semua skin", "default": False},
            {"type": "toggle", "key": "unlock_achievements", "label": "Buka achievement", "default": False},
            {"type": "toggle", "key": "hold_spell_buy", "label": "Tahan tombol beli spell", "default": False},
            {"type": "toggle", "key": "control_all_units", "label": "Kontrol semua unit", "default": False},
            {
                "type": "number",
                "key": "control_all_mode",
                "label": "Mode kontrol semua unit",
                "min": 0,
                "max": 1,
                "step": 1,
                "default": 0,
                "options": ["Pemain saja", "Semua unit"],
            },
        ],
        "notes": "",
    },
    {
        "id": "bbr2",
        "name": "Beach Buggy Racing 2 Mod",
        "game": "com.vectorunit.cobalt.googleplay",
        "versionCode": 106,
        "versionName": "1.6",
        "native": "lib/arm64-v8a/libbbr2mod.so",
        "dex": None,
        "settings": [
            {"type": "toggle", "key": "unlock_drivers", "label": "Buka semua driver", "default": False},
            {"type": "toggle", "key": "unlock_cars", "label": "Buka semua mobil", "default": False},
            {"type": "toggle", "key": "unlock_driver_skins", "label": "Buka semua skin driver", "default": False},
            {"type": "toggle", "key": "unlock_car_skins", "label": "Buka semua skin mobil", "default": False},
            {"type": "toggle", "key": "free_iap", "label": "Pembelian gratis", "default": False},
            {"type": "toggle", "key": "disable_ads", "label": "Matikan iklan", "default": True},
            {
                "type": "number",
                "key": "custom_design",
                "label": "Set custom design",
                "min": 0,
                "max": 2147483647,
                "step": 1,
                "default": 0,
            },
            {
                "type": "number",
                "key": "set_xp",
                "label": "Set XP",
                "min": 0,
                "max": 2147483647,
                "step": 1,
                "default": 0,
            },
            {
                "type": "number",
                "key": "set_level",
                "label": "Set level",
                "min": 0,
                "max": 20,
                "step": 1,
                "default": 0,
            },
            {
                "type": "number",
                "key": "set_powerup",
                "label": "Set powerup",
                "min": 0,
                "max": 2147483647,
                "step": 1,
                "default": 0,
            },
            {"type": "toggle", "key": "max_powerup_level", "label": "Max level powerup", "default": False},
            {"type": "toggle", "key": "skip_tutorial", "label": "Skip tutorial 100%", "default": False},
            {"type": "toggle", "key": "unlimited_ability", "label": "Unlimited ability (skill karakter)", "default": False},
            {"type": "toggle", "key": "ability_no_cooldown", "label": "Ability tanpa cooldown", "default": False},
            {"type": "toggle", "key": "powerup_no_cooldown", "label": "Powerup tanpa cooldown", "default": False},
        ],
        "notes": "",
    },
]


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def find_sdk_tool(sdk: pathlib.Path, folder: str, name: str) -> pathlib.Path:
    matches = sorted((sdk / folder).glob(f"*/{name}"))
    if not matches:
        sys.exit(f"missing {folder}/*/{name} under {sdk}")
    return matches[-1]


def extract_zip(archive: pathlib.Path, destination: pathlib.Path) -> None:
    with zipfile.ZipFile(archive) as source:
        for member in source.namelist():
            parts = pathlib.PurePosixPath(member).parts
            if member.startswith("/") or ".." in parts:
                sys.exit(f"unsafe archive path {member!r} in {archive}")
        source.extractall(destination)


def build_dex(sdk: pathlib.Path, api_jar: pathlib.Path, classes_jar: pathlib.Path, out_dir: pathlib.Path) -> bytes:
    platforms = sorted((sdk / "platforms").glob("android-*/android.jar"))
    if not platforms:
        sys.exit(f"missing platforms/android-*/android.jar under {sdk}")
    d8 = find_sdk_tool(sdk, "build-tools", "d8")
    out_dir.mkdir(parents=True, exist_ok=True)
    subprocess.run(
        [
            str(d8),
            "--release",
            "--min-api",
            "24",
            "--lib",
            str(platforms[-1]),
            "--classpath",
            str(api_jar),
            "--output",
            str(out_dir),
            str(classes_jar),
        ],
        check=True,
    )
    dex = out_dir / "classes.dex"
    if not dex.is_file():
        sys.exit(f"d8 did not produce {dex}")
    return dex.read_bytes()


def stage_mod(sdk: pathlib.Path, api_jar: pathlib.Path, meta: dict, aar: pathlib.Path, work: pathlib.Path) -> tuple[dict, dict[str, bytes]]:
    aar_dir = work / f"{meta['id']}-aar"
    extract_zip(aar, aar_dir)
    files: dict[str, bytes] = {}
    native_name = pathlib.PurePosixPath(meta["native"]).name
    native = aar_dir / "jni" / ABI / native_name
    if not native.is_file():
        sys.exit(f"{aar} is missing jni/{ABI}/{native_name}")
    files[meta["native"]] = native.read_bytes()
    if meta["dex"]:
        classes_jar = aar_dir / "classes.jar"
        if not classes_jar.is_file():
            sys.exit(f"{aar} is missing classes.jar")
        files[meta["dex"]] = build_dex(sdk, api_jar, classes_jar, work / f"{meta['id']}-dex")
    assets = aar_dir / "assets"
    if assets.is_dir():
        for asset in sorted(p for p in assets.rglob("*") if p.is_file()):
            rel = "assets/" + asset.relative_to(assets).as_posix()
            files[rel] = asset.read_bytes()
    manifest = {
        "schema": 1,
        "id": meta["id"],
        "name": meta["name"],
        "game": meta["game"],
        "versionCode": meta["versionCode"],
        "versionName": meta["versionName"],
        "minKiboxVersion": MIN_KIBOX_VERSION,
        "abi": ABI,
        "native": meta["native"],
        "dex": meta["dex"],
    }
    if meta.get("entry"):
        manifest["entry"] = meta["entry"]
    manifest["settings"] = meta["settings"]
    manifest["files"] = {path: sha256_bytes(data) for path, data in sorted(files.items())}
    return manifest, files


def write_zip_entry(archive: zipfile.ZipFile, name: str, data: bytes) -> None:
    info = zipfile.ZipInfo(name, ZIP_TIME)
    info.external_attr = 0o644 << 16
    info.compress_type = zipfile.ZIP_DEFLATED
    archive.writestr(info, data, compresslevel=9)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--sdk", required=True, type=pathlib.Path)
    parser.add_argument("--api-aar", required=True, type=pathlib.Path)
    parser.add_argument("--boku-aar", required=True, type=pathlib.Path)
    parser.add_argument("--swl-aar", required=True, type=pathlib.Path)
    parser.add_argument("--bbr2-aar", required=True, type=pathlib.Path)
    parser.add_argument("--out", required=True, type=pathlib.Path)
    args = parser.parse_args()

    args.out.mkdir(parents=True, exist_ok=True)
    meta_dir = args.out / "meta"
    meta_dir.mkdir(parents=True, exist_ok=True)
    aars = {"boku": args.boku_aar, "swl": args.swl_aar, "bbr2": args.bbr2_aar}
    with tempfile.TemporaryDirectory() as temp_dir:
        work = pathlib.Path(temp_dir)
        api_dir = work / "api-aar"
        extract_zip(args.api_aar, api_dir)
        api_jar = api_dir / "classes.jar"
        if not api_jar.is_file():
            sys.exit(f"{args.api_aar} is missing classes.jar")
        for meta in MODS:
            aar = aars[meta["id"]]
            if not aar.is_file():
                sys.exit(f"missing built mod archive {aar}")
            manifest, files = stage_mod(args.sdk, api_jar, meta, aar, work)
            manifest_bytes = (json.dumps(manifest, indent=2, ensure_ascii=False) + "\n").encode()
            package = args.out / f"{meta['id']}-{meta['versionCode']}.kmod"
            with zipfile.ZipFile(package, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
                write_zip_entry(archive, "mod.json", manifest_bytes)
                for path in sorted(files):
                    write_zip_entry(archive, path, files[path])
            index_meta = {
                "id": meta["id"],
                "game": meta["game"],
                "versionCode": meta["versionCode"],
                "versionName": meta["versionName"],
                "minKiboxVersion": MIN_KIBOX_VERSION,
                "notes": meta["notes"],
            }
            (meta_dir / f"{meta['id']}.json").write_text(
                json.dumps(index_meta, indent=2, ensure_ascii=False) + "\n",
                encoding="utf-8",
            )
            print(f"built {package} ({package.stat().st_size} bytes, sha256 {sha256_bytes(package.read_bytes())})")


if __name__ == "__main__":
    main()
