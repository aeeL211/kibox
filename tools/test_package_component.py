#!/usr/bin/env python3
"""Self-check for tools/package_component.py and component index updates."""

import hashlib
import json
import pathlib
import stat
import subprocess
import sys
import tempfile
import zipfile

ROOT = pathlib.Path(__file__).resolve().parent
PACKAGE_SCRIPT = ROOT / "package_component.py"
INDEX_SCRIPT = ROOT / "update_mods_index.py"


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def write_executable(path: pathlib.Path, content: str) -> None:
    path.write_text(content, encoding="utf-8")
    path.chmod(path.stat().st_mode | stat.S_IXUSR)


def make_tools(sdk: pathlib.Path) -> pathlib.Path:
    build_tools = sdk / "build-tools" / "35.0.0"
    build_tools.mkdir(parents=True)
    write_executable(
        build_tools / "zipalign",
        "#!/usr/bin/env python3\n"
        "import shutil, sys\n"
        "args = sys.argv[1:]\n"
        "if '-c' in args:\n"
        "    sys.exit(0)\n"
        "shutil.copyfile(args[-2], args[-1])\n",
    )
    write_executable(
        build_tools / "apksigner",
        "#!/usr/bin/env python3\n"
        "import shutil, sys\n"
        "args = sys.argv[1:]\n"
        "if args and args[0] == 'verify':\n"
        "    sys.exit(0)\n"
        "out = args[args.index('--out') + 1]\n"
        "shutil.copyfile(args[-1], out)\n",
    )
    write_executable(
        build_tools / "aapt2",
        "#!/usr/bin/env python3\n"
        "print(\"package: name='com.android.vending' versionName='0.3.20.52225'\")\n",
    )
    return build_tools


def make_apk(path: pathlib.Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(path, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        archive.writestr("AndroidManifest.xml", b"manifest")
        archive.writestr("classes.dex", b"dex")
        archive.writestr("resources.arsc", b"resources")
        archive.writestr("lib/arm64-v8a/libcronet.so", b"arm64")
        archive.writestr("lib/armeabi-v7a/libcronet.so", b"arm32")
        archive.writestr("lib/x86/libcronet.so", b"x86")
        archive.writestr("lib/x86_64/libcronet.so", b"x64")
        archive.writestr("META-INF/MANIFEST.MF", b"manifest")
        archive.writestr("META-INF/CERT.SF", b"sf")
        archive.writestr("META-INF/CERT.RSA", b"rsa")
        archive.writestr("META-INF/services/example", b"service")


def main() -> None:
    with tempfile.TemporaryDirectory() as temp:
        root = pathlib.Path(temp)
        build_tools = make_tools(root / "sdk")
        source_dir = root / "gms-src"
        (source_dir / "LICENSES").mkdir(parents=True)
        (source_dir / "LICENSE").write_text("apache", encoding="utf-8")
        (source_dir / "LICENSES" / "Apache-2.0.txt").write_text("apache-2", encoding="utf-8")
        (source_dir / "LICENSES" / "CC-BY-4.0.txt").write_text("cc-by", encoding="utf-8")
        (source_dir / "LICENSES" / "CC0-1.0.txt").write_text("cc0", encoding="utf-8")

        pin = {
            "id": "gms",
            "name": "microG (Play Games)",
            "description": "Test component",
            "repo": "https://example.invalid/GmsCore.git",
            "upstreamTag": "v0.3.19.252432",
            "tag": "v0.3.20.252432",
            "commit": "0" * 40,
            "versionCode": 252432040,
            "versionName": "0.3.20.252432",
            "package": "com.google.android.gms",
            "license": "Apache-2.0",
            "licenseFiles": [
                "LICENSE",
                "LICENSES/Apache-2.0.txt",
                "LICENSES/CC-BY-4.0.txt",
                "LICENSES/CC0-1.0.txt",
            ],
            "minKiboxVersion": 1000,
            "notes": ["first note", "second note"],
        }
        pin_path = root / "pin.json"
        pin_path.write_text(json.dumps(pin), encoding="utf-8")
        apk = root / "gmscore.apk"
        make_apk(apk)
        vending_apk = root / "vending.apk"
        make_apk(vending_apk)
        keystore = root / "kibox.jks"
        keystore.write_bytes(b"keystore")
        out = root / "dist"

        command = [
            sys.executable,
            str(PACKAGE_SCRIPT),
            "--apk",
            str(apk),
            "--vending-apk",
            str(vending_apk),
            "--pin",
            str(pin_path),
            "--source-dir",
            str(source_dir),
            "--build-tools",
            str(build_tools),
            "--out",
            str(out),
            "--keystore",
            str(keystore),
            "--ks-pass",
            "secret",
            "--key-alias",
            "kibox",
            "--key-pass",
            "secret",
        ]
        subprocess.run(command, check=True)
        package = out / "gms-252432040.kzip"
        first = sha256(package.read_bytes())
        subprocess.run(command, check=True)
        assert sha256(package.read_bytes()) == first, "component package is not deterministic"

        with zipfile.ZipFile(package) as archive:
            names = set(archive.namelist())
            expected = {
                "component.json",
                "apks/gmscore.apk",
                "apks/vending.apk",
                "LICENSE",
                "LICENSES/Apache-2.0.txt",
                "LICENSES/CC-BY-4.0.txt",
                "LICENSES/CC0-1.0.txt",
                "NOTICE",
            }
            assert names == expected, names
            manifest = json.loads(archive.read("component.json"))
            assert manifest["id"] == "gms"
            assert manifest["versionCode"] == 252432040
            assert manifest["versionName"] == "0.3.20.252432"
            assert manifest["apks"] == [
                {
                    "package": "com.google.android.gms",
                    "file": "apks/gmscore.apk",
                    "sha256": sha256(archive.read("apks/gmscore.apk")),
                    "versionName": "0.3.20.252432",
                },
                {
                    "package": "com.android.vending",
                    "file": "apks/vending.apk",
                    "sha256": sha256(archive.read("apks/vending.apk")),
                    "versionName": "0.3.20.52225",
                },
            ]
            notice = archive.read("NOTICE").decode("utf-8")
            assert "Upstream tag: v0.3.19.252432" in notice, notice
            assert "Build tag: v0.3.20.252432" in notice, notice
            assert "FakeStore" in notice, notice
            assert set(manifest["files"]) == expected - {"component.json"}
            for name, digest in manifest["files"].items():
                assert sha256(archive.read(name)) == digest, name

            for entry in manifest["apks"]:
                apk_bytes = archive.read(entry["file"])
                signed = root / f"signed-{entry['package']}.apk"
                signed.write_bytes(apk_bytes)
                with zipfile.ZipFile(signed) as apk_zip:
                    apk_names = set(apk_zip.namelist())
                    assert "lib/arm64-v8a/libcronet.so" in apk_names
                    assert not any(
                        name.startswith("lib/") and not name.startswith("lib/arm64-v8a/")
                        for name in apk_names
                    ), apk_names
                    assert "META-INF/CERT.RSA" not in apk_names
                    assert "META-INF/CERT.SF" not in apk_names
                    assert "META-INF/MANIFEST.MF" not in apk_names
                    assert "META-INF/services/example" in apk_names
                    assert "classes.dex" in apk_names

        meta = json.loads((out / "meta" / "gms.json").read_text(encoding="utf-8"))
        assert meta["name"] == "microG (Play Games)"
        assert meta["description"] == "Test component"
        assert meta["notes"] == ["first note", "second note"]

        mirror = root / "mirror"
        mirror.mkdir()
        existing_mod = {
            "id": "boku", "game": "com.pixticle.bokuboku", "versionCode": 1500,
            "versionName": "1.5", "url": "https://example.invalid/boku.kmod",
            "size": 1, "sha256": "a" * 64, "minKiboxVersion": 1000, "notes": "",
        }
        other_component = {"id": "other", "versionCode": 1}
        (mirror / "mods.json").write_text(
            json.dumps({"schema": 1, "mods": [existing_mod], "components": [other_component]}),
            encoding="utf-8",
        )
        subprocess.run(
            [
                sys.executable, str(INDEX_SCRIPT),
                "--component-dist", str(out),
                "--mirror", str(mirror),
            ],
            check=True,
        )
        index = json.loads((mirror / "mods.json").read_text(encoding="utf-8"))
        assert index["mods"] == [existing_mod]
        by_id = {entry["id"]: entry for entry in index["components"]}
        assert set(by_id) == {"gms", "other"}, by_id
        entry = by_id["gms"]
        assert entry["url"].endswith("/packages/gms-252432040.kzip")
        assert entry["size"] == package.stat().st_size
        assert entry["sha256"] == first
        assert entry["notes"] == ["first note", "second note"]
        assert entry["description"] == "Test component"

        mod_dist = root / "mod-dist"
        (mod_dist / "meta").mkdir(parents=True)
        mod_package = mod_dist / "swl-1100.kmod"
        mod_package.write_bytes(b"kmod")
        (mod_dist / "meta" / "swl.json").write_text(
            json.dumps({
                "id": "swl", "game": "com.maxgames.stickwarlegacy",
                "versionCode": 1100, "versionName": "1.1",
                "minKiboxVersion": 1000, "notes": "",
            }),
            encoding="utf-8",
        )
        subprocess.run(
            [sys.executable, str(INDEX_SCRIPT), "--dist", str(mod_dist), "--mirror", str(mirror)],
            check=True,
        )
        index = json.loads((mirror / "mods.json").read_text(encoding="utf-8"))
        assert [entry["id"] for entry in index["mods"]] == ["swl"]
        assert set(entry["id"] for entry in index["components"]) == {"gms", "other"}
        print("test_package_component passed")


if __name__ == "__main__":
    main()
