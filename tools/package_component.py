#!/usr/bin/env python3
"""Packages a built microG APK into a Kibox component (.kzip)."""

import argparse
import hashlib
import json
import os
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile

ZIP_TIME = (2020, 1, 1, 0, 0, 0)
ABI = "arm64-v8a"
APK_ENTRY = "apks/gmscore.apk"
VENDING_ENTRY = "apks/vending.apk"
VENDING_PACKAGE = "com.android.vending"
MAX_COMPONENT_BYTES = 30 * 1024 * 1024
SIGNATURE_SUFFIXES = (".SF", ".RSA", ".DSA", ".EC")
SKIP_META = {"META-INF/MANIFEST.MF"}


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def find_tool(build_tools: pathlib.Path, name: str) -> pathlib.Path:
    tool = build_tools / name
    if not tool.is_file():
        sys.exit(f"missing {name} under {build_tools}")
    return tool


def is_signature_entry(name: str) -> bool:
    if name in SKIP_META:
        return True
    if not name.startswith("META-INF/") or "/" in name[len("META-INF/"):]:
        return False
    return name.upper().endswith(SIGNATURE_SUFFIXES)


def strip_apk(source: pathlib.Path, target: pathlib.Path) -> None:
    """Drops non-arm64 native libraries and the old signature files."""
    with zipfile.ZipFile(source) as src, zipfile.ZipFile(target, "w") as dst:
        for info in src.infolist():
            name = info.filename
            if name.startswith("lib/") and not name.startswith(f"lib/{ABI}/"):
                continue
            if is_signature_entry(name):
                continue
            out = zipfile.ZipInfo(name, info.date_time)
            out.compress_type = info.compress_type
            out.external_attr = info.external_attr
            out.internal_attr = info.internal_attr
            out.create_system = info.create_system
            dst.writestr(out, src.read(info))


def sign_apk(
    build_tools: pathlib.Path,
    stripped: pathlib.Path,
    output: pathlib.Path,
    keystore: pathlib.Path,
    ks_pass: str,
    key_alias: str,
    key_pass: str,
) -> None:
    zipalign = find_tool(build_tools, "zipalign")
    apksigner = find_tool(build_tools, "apksigner")
    aligned = output.with_suffix(".aligned.apk")
    subprocess.run(
        [str(zipalign), "-p", "-f", "4", str(stripped), str(aligned)],
        check=True,
    )
    subprocess.run(
        [
            str(apksigner),
            "sign",
            "--ks",
            str(keystore),
            "--ks-key-alias",
            key_alias,
            "--ks-pass",
            f"pass:{ks_pass}",
            "--key-pass",
            f"pass:{key_pass}",
            "--out",
            str(output),
            str(aligned),
        ],
        check=True,
    )
    aligned.unlink(missing_ok=True)
    subprocess.run([str(apksigner), "verify", str(output)], check=True)
    subprocess.run([str(zipalign), "-c", "-p", "4", str(output)], check=True)


def write_zip_entry(archive: zipfile.ZipFile, name: str, data: bytes) -> None:
    info = zipfile.ZipInfo(name, ZIP_TIME)
    info.external_attr = 0o644 << 16
    info.compress_type = zipfile.ZIP_DEFLATED
    archive.writestr(info, data, compresslevel=9)


def load_pin(path: pathlib.Path) -> dict:
    pin = json.loads(path.read_text(encoding="utf-8"))
    for key in (
        "id", "name", "description", "versionCode", "versionName", "package",
        "minKiboxVersion", "licenseFiles", "notes",
    ):
        if key not in pin:
            sys.exit(f"pin file is missing {key!r}")
    return pin


def read_license_files(pin: dict, source_dir: pathlib.Path) -> dict[str, bytes]:
    files: dict[str, bytes] = {}
    for rel in pin["licenseFiles"]:
        path = source_dir / rel
        if not path.is_file():
            sys.exit(f"missing license file {rel} under {source_dir}")
        files[rel] = path.read_bytes()
    return files


def build_notice(pin: dict, version_name: str) -> bytes:
    upstream_tag = pin.get('upstreamTag') or pin.get('tag', '')
    lines = [
        f"{pin['name']} ({pin['package']})",
        f"Upstream: {pin.get('repo', '')}",
        f"Upstream tag: {upstream_tag} ({pin.get('commit', '')})",
        f"Build tag: {pin.get('tag', '')}",
        f"Version: {version_name} / {pin['versionCode']}",
        f"License: {pin.get('license', '')} (see LICENSE and LICENSES/)",
        "",
        "Modifications for Kibox:",
        "- Built from source for arm64-v8a only.",
        "- Removed ML Kit barcode/document scanning and map rendering runtimes.",
        "- Applied Kibox Play Games fixes (profile creation, snapshots, leaderboards).",
        "- Enabled FakeStore (vending-app) billing for Play Store price lookups.",
        "- Re-signed with the Kibox release key for installation inside the container.",
        "",
    ]
    return "\n".join(lines).encode("utf-8")


def read_version_name(build_tools: pathlib.Path, apk: pathlib.Path) -> str:
    aapt2 = find_tool(build_tools, "aapt2")
    result = subprocess.run(
        [str(aapt2), "dump", "badging", str(apk)],
        check=True,
        capture_output=True,
        text=True,
    )
    match = re.search(r"versionName='([^']+)'", result.stdout)
    if not match:
        sys.exit(f"cannot read versionName from {apk}")
    return match.group(1)


def signed_apk_bytes(
    build_tools: pathlib.Path,
    apk: pathlib.Path,
    work: pathlib.Path,
    name: str,
    keystore: pathlib.Path,
    ks_pass: str,
    key_alias: str,
    key_pass: str,
) -> bytes:
    stripped = work / f"{name}-stripped.apk"
    signed = work / f"{name}-signed.apk"
    strip_apk(apk, stripped)
    sign_apk(build_tools, stripped, signed, keystore, ks_pass, key_alias, key_pass)
    data = signed.read_bytes()
    if not data.startswith(b"PK"):
        sys.exit(f"signed {apk.name} is not a zip archive")
    return data


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True, type=pathlib.Path)
    parser.add_argument("--vending-apk", type=pathlib.Path)
    parser.add_argument("--pin", required=True, type=pathlib.Path)
    parser.add_argument("--source-dir", required=True, type=pathlib.Path)
    parser.add_argument("--build-tools", required=True, type=pathlib.Path)
    parser.add_argument("--out", required=True, type=pathlib.Path)
    parser.add_argument("--keystore", default=os.environ.get("BOKU_KEYSTORE_PATH", ""))
    parser.add_argument("--ks-pass", default=os.environ.get("BOKU_KEYSTORE_PASS", ""))
    parser.add_argument("--key-alias", default=os.environ.get("BOKU_KEY_ALIAS", ""))
    parser.add_argument("--key-pass", default=os.environ.get("BOKU_KEY_PASS", ""))
    args = parser.parse_args()

    if not args.apk.is_file():
        sys.exit(f"missing built APK {args.apk}")
    if args.vending_apk is not None and not args.vending_apk.is_file():
        sys.exit(f"missing built vending APK {args.vending_apk}")
    keystore = pathlib.Path(args.keystore) if args.keystore else None
    if keystore is None or not keystore.is_file():
        sys.exit("missing release keystore")
    if not (args.ks_pass and args.key_alias and args.key_pass):
        sys.exit("missing release signing credentials")

    pin = load_pin(args.pin)
    args.out.mkdir(parents=True, exist_ok=True)
    meta_dir = args.out / "meta"
    meta_dir.mkdir(parents=True, exist_ok=True)

    licenses = read_license_files(pin, args.source_dir)
    notice = build_notice(pin, pin["versionName"])

    with tempfile.TemporaryDirectory() as temp_dir:
        work = pathlib.Path(temp_dir)
        apk_bytes = signed_apk_bytes(
            args.build_tools,
            args.apk,
            work,
            "gms",
            keystore,
            args.ks_pass,
            args.key_alias,
            args.key_pass,
        )
        vending_bytes = None
        vending_version = None
        if args.vending_apk is not None:
            vending_version = read_version_name(args.build_tools, args.vending_apk)
            vending_bytes = signed_apk_bytes(
                args.build_tools,
                args.vending_apk,
                work,
                "vending",
                keystore,
                args.ks_pass,
                args.key_alias,
                args.key_pass,
            )

    files: dict[str, bytes] = {APK_ENTRY: apk_bytes}
    apks = [
        {
            "package": pin["package"],
            "file": APK_ENTRY,
            "sha256": sha256_bytes(apk_bytes),
            "versionName": pin["versionName"],
        }
    ]
    if vending_bytes is not None:
        files[VENDING_ENTRY] = vending_bytes
        apks.append(
            {
                "package": VENDING_PACKAGE,
                "file": VENDING_ENTRY,
                "sha256": sha256_bytes(vending_bytes),
                "versionName": vending_version,
            }
        )
    files.update(licenses)
    files["NOTICE"] = notice
    manifest = {
        "schema": 1,
        "id": pin["id"],
        "name": pin["name"],
        "versionCode": pin["versionCode"],
        "versionName": pin["versionName"],
        "minKiboxVersion": pin["minKiboxVersion"],
        "apks": apks,
        "files": {path: sha256_bytes(data) for path, data in sorted(files.items())},
    }
    manifest_bytes = (json.dumps(manifest, indent=2, ensure_ascii=False) + "\n").encode()

    package = args.out / f"{pin['id']}-{pin['versionCode']}.kzip"
    with zipfile.ZipFile(package, "w") as archive:
        write_zip_entry(archive, "component.json", manifest_bytes)
        for path, data in sorted(files.items()):
            write_zip_entry(archive, path, data)
    size = package.stat().st_size
    if size > MAX_COMPONENT_BYTES:
        package.unlink()
        sys.exit(f"component is {size} bytes, above the {MAX_COMPONENT_BYTES} byte budget")
    if not all(apk["sha256"] for apk in manifest["apks"]):
        sys.exit("empty APK checksum")

    meta = {
        "id": pin["id"],
        "name": pin["name"],
        "description": pin["description"],
        "versionCode": pin["versionCode"],
        "versionName": pin["versionName"],
        "minKiboxVersion": pin["minKiboxVersion"],
        "notes": pin["notes"],
    }
    (meta_dir / f"{pin['id']}.json").write_text(
        json.dumps(meta, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    print(f"packaged {package.name}: {size} bytes, sha256 {sha256_bytes(package.read_bytes())}")
    print(f"apk sha256 {manifest['apks'][0]['sha256']}")


if __name__ == "__main__":
    main()
