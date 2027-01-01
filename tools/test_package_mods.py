#!/usr/bin/env python3
"""Self-check for tools/package_mods.py using fake SDK tools and AARs."""

import hashlib
import json
import pathlib
import stat
import subprocess
import sys
import tempfile
import zipfile

ROOT = pathlib.Path(__file__).resolve().parent
SCRIPT = ROOT / "package_mods.py"


def write_aar(path: pathlib.Path, files: dict[str, bytes]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(path, "w") as archive:
        for name, data in files.items():
            archive.writestr(name, data)


def main() -> None:
    with tempfile.TemporaryDirectory() as temp:
        root = pathlib.Path(temp)
        sdk = root / "sdk"
        d8 = sdk / "build-tools" / "36.0.0" / "d8"
        d8.parent.mkdir(parents=True)
        d8.write_text(
            "#!/bin/sh\n"
            "while [ $# -gt 0 ]; do\n"
            "  if [ \"$1\" = \"--output\" ]; then out=\"$2\"; shift 2; else shift; fi\n"
            "done\n"
            "mkdir -p \"$out\"\n"
            "printf 'dex-from-test' > \"$out/classes.dex\"\n",
            encoding="utf-8",
        )
        d8.chmod(d8.stat().st_mode | stat.S_IXUSR)
        android_jar = sdk / "platforms" / "android-37.2" / "android.jar"
        android_jar.parent.mkdir(parents=True)
        android_jar.write_bytes(b"android")

        api_aar = root / "api-release.aar"
        write_aar(api_aar, {"classes.jar": b"api"})
        boku_aar = root / "boku-release.aar"
        write_aar(
            boku_aar,
            {
                "classes.jar": b"classes",
                "jni/arm64-v8a/libbokumod.so": b"boku-so",
                "assets/fonts/itim.ttf": b"font",
            },
        )
        swl_aar = root / "swl-release.aar"
        write_aar(swl_aar, {"jni/arm64-v8a/libswlmod.so": b"swl-so"})
        bbr2_aar = root / "bbr2-release.aar"
        write_aar(
            bbr2_aar,
            {
                "classes.jar": b"classes",
                "jni/arm64-v8a/libbbr2mod.so": b"bbr2-so",
                "assets/fonts/itim.ttf": b"font",
            },
        )
        out = root / "dist"
        command = [
            sys.executable,
            str(SCRIPT),
            "--sdk",
            str(sdk),
            "--api-aar",
            str(api_aar),
            "--boku-aar",
            str(boku_aar),
            "--swl-aar",
            str(swl_aar),
            "--bbr2-aar",
            str(bbr2_aar),
            "--out",
            str(out),
        ]
        subprocess.run(command, check=True)
        first = {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted(out.glob("*.kmod"))}
        subprocess.run(command, check=True)
        second = {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted(out.glob("*.kmod"))}
        assert first == second, "package output is not deterministic"

        with zipfile.ZipFile(out / "boku-1500.kmod") as archive:
            names = set(archive.namelist())
            assert names == {
                "mod.json",
                "classes.dex",
                "lib/arm64-v8a/libbokumod.so",
                "assets/fonts/itim.ttf",
            }, names
            manifest = json.loads(archive.read("mod.json"))
            assert manifest["entry"] == "aeeL.mods.Bootstrap"
            assert manifest["dex"] == "classes.dex"
            assert manifest["files"]["classes.dex"] == hashlib.sha256(b"dex-from-test").hexdigest()
            assert manifest["files"]["assets/fonts/itim.ttf"] == hashlib.sha256(b"font").hexdigest()

        with zipfile.ZipFile(out / "swl-1100.kmod") as archive:
            names = set(archive.namelist())
            assert names == {"mod.json", "lib/arm64-v8a/libswlmod.so"}, names
            manifest = json.loads(archive.read("mod.json"))
            assert manifest["dex"] is None
            assert "entry" not in manifest
            assert len(manifest["settings"]) == 8
            assert manifest["files"]["lib/arm64-v8a/libswlmod.so"] == hashlib.sha256(b"swl-so").hexdigest()
            meta = json.loads((out / "meta" / "swl.json").read_text(encoding="utf-8"))
            assert meta["versionCode"] == 1100

        with zipfile.ZipFile(out / "bbr2-100.kmod") as archive:
            names = set(archive.namelist())
            assert names == {
                "mod.json",
                "classes.dex",
                "lib/arm64-v8a/libbbr2mod.so",
                "assets/fonts/itim.ttf",
            }, names
            manifest = json.loads(archive.read("mod.json"))
            assert manifest["game"] == "com.vectorunit.cobalt.googleplay"
            assert manifest["entry"] == "aeeL.mods.Bootstrap"
            assert manifest["dex"] == "classes.dex"
            assert manifest["files"]["lib/arm64-v8a/libbbr2mod.so"] == hashlib.sha256(b"bbr2-so").hexdigest()
            meta = json.loads((out / "meta" / "bbr2.json").read_text(encoding="utf-8"))
            assert meta["versionCode"] == 100
        print("package_mods self-check passed")


if __name__ == "__main__":
    main()
