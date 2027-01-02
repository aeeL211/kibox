#!/usr/bin/env python3
"""Self-check for tools/find_bbr2_addresses.py using a synthetic arm64 ELF."""

import json
import struct
import sys
import tempfile
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))
import find_bbr2_addresses as fb  # noqa: E402

HDR = 0x0
RODATA = 0x400
TEXT = 0x1000
EH_FRAME_HDR = 0x2000
DYNSTR = 0x3000
DYNSYM = 0x3010
RELA_PLT = 0x3040
PLT = 0x4000
GOT_SLOT = 0x5000


def adrp(pc: int, rd: int, page: int) -> int:
    diff = (page - (pc & ~0xFFF)) >> 12
    immlo = diff & 3
    immhi = (diff >> 2) & 0x7FFFF
    return 0x90000000 | (immlo << 29) | (immhi << 5) | rd


def add_imm(rd: int, rn: int, imm: int, shift: int = 0) -> int:
    return 0x91000000 | (shift << 22) | ((imm & 0xFFF) << 10) | (rn << 5) | rd


def bl(pc: int, target: int) -> int:
    return 0x94000000 | (((target - pc) >> 2) & 0x03FFFFFF)


NOP = 0xD503201F
RET = 0xD65F03C0
MOV_X0_X1 = 0xAA0103E0
MOV_X0_X2 = 0xAA0203E0
MOV_X0_X8 = 0xAA0803E0


def build_elf() -> tuple[bytes, dict]:
    functions = [
        (0x1000, [MOV_X0_X1, RET], "helper1"),
        (0x1008, [MOV_X0_X2, RET], "helper2"),
        (
            0x1010,
            [
                adrp(0x1010, 0, RODATA),
                add_imm(0, 0, RODATA),
                bl(0x1018, 0x1000),
                RET,
            ],
            "foo",
        ),
        (
            0x1020,
            [
                adrp(0x1020, 0, RODATA),
                add_imm(0, 0, RODATA),
                bl(0x1028, 0x1008),
                RET,
            ],
            "bar",
        ),
        (
            0x1030,
            [
                adrp(0x1030, 0, RODATA),
                add_imm(0, 0, RODATA + 10),
                RET,
            ],
            "anchorUser",
        ),
        (
            0x103C,
            [adrp(0x103C, 0, RODATA), add_imm(0, 0, RODATA), RET],
            "callee1",
        ),
        (
            0x1048,
            [adrp(0x1048, 0, RODATA), add_imm(0, 0, RODATA + 10), RET],
            "callee2",
        ),
        (0x1054, [bl(0x1054, 0x103C), RET], "caller"),
        (
            0x105C,
            [
                adrp(0x105C, 8, 0x7000),
                add_imm(8, 8, 0x10),
                MOV_X0_X8,
                RET,
            ],
            "loader",
        ),
    ]
    text_words: list[int] = []
    starts: list[int] = []
    for address, words, _name in functions:
        assert address == TEXT + len(text_words) * 4
        starts.append(address)
        text_words.extend(words)
    text = struct.pack(f"<{len(text_words)}I", *text_words)
    text_end = TEXT + len(text)

    eh = bytearray()
    eh += bytes([1, 0x00, 0x03, 0x3B])
    eh += struct.pack("<Q", 0)
    eh += struct.pack("<I", len(starts))
    for start in starts:
        eh += struct.pack("<i", start - EH_FRAME_HDR)
        eh += struct.pack("<i", 0)
    rodata = b"AnchorOne\0AnchorTwo\0"

    dynstr = b"\0_ZdlPvm\0"
    dynsym = struct.pack("<IBBHQQ", 0, 0, 0, 0, 0, 0)
    dynsym += struct.pack("<IBBHQQ", 1, 0x12, 0, 0, 0, 0)
    rela = struct.pack("<QQq", GOT_SLOT, (1 << 32) | fb.R_AARCH64_JUMP_SLOT, 0)
    plt = struct.pack("<II", adrp(PLT, 16, GOT_SLOT), 0xF9400000 | (16 << 5) | 17)

    names = {}
    shstr = bytearray()
    for index_name in (
        "",
        ".text",
        ".eh_frame_hdr",
        ".rodata",
        ".dynstr",
        ".dynsym",
        ".rela.plt",
        ".plt",
        ".shstrtab",
    ):
        names[index_name] = len(shstr)
        shstr += index_name.encode() + b"\0"
    shstr_offset = 0x300
    blobs = {
        RODATA: rodata,
        TEXT: text,
        EH_FRAME_HDR: bytes(eh),
        DYNSTR: dynstr,
        DYNSYM: dynsym,
        RELA_PLT: rela,
        PLT: plt,
        shstr_offset: bytes(shstr),
    }

    end = max(offset + len(data) for offset, data in blobs.items())
    end = (end + 0xFFF) & ~0xFFF
    raw = bytearray(end)
    for offset, data in blobs.items():
        raw[offset : offset + len(data)] = data

    phoff = 64
    ph = struct.pack(
        "<IIQQQQQQ", 1, 5, 0, 0, 0, end, end, 0x1000
    )
    raw[phoff : phoff + len(ph)] = ph

    sections = [
        (0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
        (names[".text"], 1, 6, TEXT, TEXT, len(text), 0, 0, 4, 0),
        (
            names[".eh_frame_hdr"],
            1,
            2,
            EH_FRAME_HDR,
            EH_FRAME_HDR,
            len(eh),
            0,
            0,
            4,
            0,
        ),
        (names[".rodata"], 1, 2, RODATA, RODATA, len(rodata), 0, 0, 1, 0),
        (names[".dynstr"], 3, 2, DYNSTR, DYNSTR, len(dynstr), 0, 0, 1, 0),
        (names[".dynsym"], 11, 2, DYNSYM, DYNSYM, len(dynsym), 4, 0, 8, 24),
        (names[".rela.plt"], 4, 2, RELA_PLT, RELA_PLT, len(rela), 5, 0, 8, 24),
        (names[".plt"], 1, 6, PLT, PLT, len(plt), 0, 0, 4, 0),
        (names[".shstrtab"], 3, 0, 0, shstr_offset, len(shstr), 0, 0, 1, 0),
    ]
    shoff = 0x80
    for index, section in enumerate(sections):
        raw[shoff + index * 64 : shoff + (index + 1) * 64] = struct.pack(
            "<IIQQQQIIQQ", *section
        )
    ehdr = struct.pack(
        "<16sHHIQQQIHHHHHH",
        b"\x7fELF\x02\x01\x01" + bytes(9),
        3,
        183,
        1,
        0,
        phoff,
        shoff,
        0,
        64,
        56,
        1,
        64,
        len(sections),
        8,
    )
    raw[0 : len(ehdr)] = ehdr

    info = {name: (address, words) for address, words, name in functions}
    return bytes(raw), info


def entry_for(info: dict, name: str, extra: dict | None = None) -> dict:
    address, words = info[name]
    entry = {
        "old": address,
        "length": len(words),
        "signature": fb.signature(tuple(words)),
    }
    if extra:
        entry.update(extra)
    return entry


def test_manifest_matches_build() -> None:
    manifest = json.loads((ROOT / "bbr2_targets.json").read_text(encoding="utf-8"))
    assert manifest["build"] == 506
    for name in (
        "kProfileStat",
        "kOnboardingIsFinished",
        "kStartTutorialAction",
        "kOwnedMapErase",
    ):
        entry = manifest["functions"][name]
        assert len(entry["signature"]) == 64
        assert isinstance(entry["old"], int)
    assert manifest["globals"]["kGlobalContext"]["old"] == 0xE84FE8
    assert manifest["plt"]["kOperatorDelete"]["symbol"] == "_ZdlPvm"


def run() -> None:
    raw, info = build_elf()
    with tempfile.TemporaryDirectory() as temp:
        root = Path(temp)
        library = root / "libmain.so"
        library.write_bytes(raw)
        image = fb.load_image(library)
        ranges = fb.function_ranges(image)
        assert [start for start, _end in ranges] == [
            0x1000,
            0x1008,
            0x1010,
            0x1020,
            0x1030,
            0x103C,
            0x1048,
            0x1054,
            0x105C,
        ]
        assert fb.find_plt_stub(image, "_ZdlPvm") == PLT

        foo_addr, foo_words = info["foo"]
        bar_addr, bar_words = info["bar"]
        assert fb.signature(foo_words) == fb.signature(bar_words)
        shifted = list(foo_words)
        shifted[0] = adrp(0x9000, 0, 0xA000)
        shifted[1] = add_imm(0, 0, 0x123)
        shifted[2] = bl(0x9008, 0xB000)
        assert fb.normalized_words(shifted) == fb.normalized_words(foo_words)
        assert fb.call_target(tuple(foo_words), foo_addr, 2) == 0x1000

        manifest = {
            "functions": {
                "foo": entry_for(info, "foo", {"call_hint": ["_helper1", 2]}),
                "bar": entry_for(info, "bar", {"call_hint": ["_helper2", 2]}),
                "callee": entry_for(
                    info,
                    "callee2",
                    {"caller_hint": {"name": "_caller", "call_indices": [0]}},
                ),
                "loader": entry_for(info, "loader"),
                "missing": {
                    "old": 0x999,
                    "length": 3,
                    "signature": "0" * 64,
                    "anchors": ["AnchorTwo"],
                },
            },
            "anchors": {
                "_helper1": entry_for(info, "helper1"),
                "_helper2": entry_for(info, "helper2"),
                "_caller": entry_for(info, "caller"),
            },
            "globals": {
                "kFakeGlobal": {
                    "old": 0x7010,
                    "sources": [{"function": "loader", "add_index": 1}],
                }
            },
            "plt": {"kDelete": {"old": PLT, "symbol": "_ZdlPvm"}},
        }
        functions, anchors, globals_found, plt_found, count = fb.resolve(
            image, manifest
        )
        assert count == 9
        assert functions["foo"]["address"] == foo_addr
        assert functions["foo"]["method"] == "signature+call"
        assert functions["bar"]["address"] == bar_addr
        assert functions["bar"]["method"] == "signature+call"
        assert functions["callee"]["address"] == 0x103C
        assert functions["callee"]["method"] == "signature+caller"
        assert functions["loader"]["address"] == 0x105C
        assert functions["missing"]["address"] is None
        assert functions["missing"]["method"] == "anchor-candidates"
        assert 0x1030 in functions["missing"]["candidates"]
        assert anchors["_caller"]["address"] == 0x1054
        assert globals_found["kFakeGlobal"]["address"] == 0x7010
        assert plt_found["kDelete"]["address"] == PLT

        report = fb.format_report(
            image, functions, anchors, globals_found, plt_found, count
        )
        assert "old=0x1010" in report
        assert "words=0x" in report
        assert "UNRESOLVED" in report

        manifest_path = root / "manifest.json"
        manifest_path.write_text(json.dumps(manifest), encoding="utf-8")
        output = StringIO()
        with redirect_stdout(output):
            code = fb.main(
                [str(library), "--manifest", str(manifest_path), "--json"]
            )
        assert code == 1
        data = json.loads(output.getvalue())
        assert data["functions"]["foo"]["address"] == foo_addr

        resolved_manifest = dict(manifest)
        resolved_manifest["functions"] = {
            name: entry
            for name, entry in manifest["functions"].items()
            if name != "missing"
        }
        manifest_path.write_text(json.dumps(resolved_manifest), encoding="utf-8")
        output = StringIO()
        with redirect_stdout(output):
            code = fb.main([str(library), "--manifest", str(manifest_path)])
        assert code == 0
        assert "kFakeGlobal" in output.getvalue()

        invalid = root / "bad.so"
        invalid.write_bytes(b"not an elf")
        try:
            fb.load_image(invalid)
        except fb.ElfError:
            pass
        else:
            raise AssertionError("invalid ELF was accepted")

    test_manifest_matches_build()
    print("find_bbr2_addresses self-check passed")


if __name__ == "__main__":
    run()
