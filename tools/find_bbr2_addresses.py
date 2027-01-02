#!/usr/bin/env python3
"""Locate BBR2 libmain.so hook addresses after a game update.

The game is an in-house C++ engine with stripped symbols, so addresses move on
every update. This script matches functions against normalized instruction
fingerprints recorded from build 506, then recovers data globals and PLT stubs.
It only reads the library and prints candidate addresses and prologues; it
never edits hooks.cpp.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import struct
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable, Iterator

MANIFEST = Path(__file__).with_name("bbr2_targets.json")
PT_LOAD = 1
R_AARCH64_JUMP_SLOT = 1026


class ElfError(Exception):
    """Raised when the input is not a usable arm64 ELF."""


@dataclass(frozen=True)
class Section:
    index: int
    name: str
    addr: int
    offset: int
    size: int
    link: int
    entsize: int
    data: bytes


@dataclass(frozen=True)
class Image:
    path: Path
    raw: bytes
    segments: tuple[tuple[int, bytes], ...]
    sections: dict[str, Section]
    section_list: tuple[Section, ...]
    text_addr: int
    text: bytes

    def cstring(self, addr: int, limit: int = 96) -> str | None:
        """Return a printable NUL-terminated string at a virtual address."""
        for base, data in self.segments:
            if base <= addr < base + len(data):
                start = addr - base
                end = data.find(b"\0", start, start + limit + 1)
                if end <= start:
                    return None
                chunk = data[start:end]
                if any(byte < 0x20 or byte >= 0x7F for byte in chunk):
                    return None
                return chunk.decode("ascii")
        return None


def load_image(path: Path) -> Image:
    """Parse the ELF headers, loadable segments and sections used below."""
    raw = path.read_bytes()
    if len(raw) < 64 or raw[:4] != b"\x7fELF":
        raise ElfError(f"{path} is not an ELF file")
    if raw[4] != 2 or raw[5] != 1:
        raise ElfError(f"{path} is not a little-endian ELF64 file")
    header = struct.unpack_from("<16sHHIQQQIHHHHHH", raw, 0)
    if header[2] != 183:
        raise ElfError(f"{path} is not arm64 (e_machine={header[2]})")
    phoff, shoff = header[5], header[6]
    phentsize, phnum = header[9], header[10]
    shentsize, shnum, shstrndx = header[11], header[12], header[13]

    segments: list[tuple[int, bytes]] = []
    for index in range(phnum):
        offset = phoff + index * phentsize
        (p_type, _flags, p_offset, p_vaddr, _paddr, p_filesz, _memsz,
         _align) = struct.unpack_from("<IIQQQQQQ", raw, offset)
        if p_type == PT_LOAD and p_filesz:
            if p_offset + p_filesz > len(raw):
                raise ElfError("truncated PT_LOAD segment")
            segments.append((p_vaddr, raw[p_offset : p_offset + p_filesz]))

    if shstrndx >= shnum:
        raise ElfError("missing section-name table")
    raw_headers: list[tuple[int, ...]] = []
    for index in range(shnum):
        values = struct.unpack_from("<IIQQQQIIQQ", raw, shoff + index * shentsize)
        raw_headers.append(values)
    shstr = raw_headers[shstrndx]
    names = raw[shstr[4] : shstr[4] + shstr[5]]
    sections: dict[str, Section] = {}
    section_list: list[Section] = []
    for index, values in enumerate(raw_headers):
        name_offset, _type, _flags, addr, offset, size, link, _info, _align, entsize = values
        end = names.find(b"\0", name_offset)
        name = names[name_offset:end].decode("ascii", "replace") if end >= 0 else ""
        data = raw[offset : offset + size]
        section = Section(index, name, addr, offset, size, link, entsize, data)
        section_list.append(section)
        if name and name not in sections:
            sections[name] = section

    text = sections.get(".text")
    if text is None or not text.data:
        raise ElfError("missing .text section")
    return Image(path, raw, tuple(segments), sections, tuple(section_list), text.addr, text.data)


def _read_encoded(
    blob: bytes, offset: int, base: int, encoding: int, field_addr: int
) -> tuple[int, int]:
    """Read one DW_EH_PE encoded value; return (value, new_offset)."""
    if encoding == 0xFF:
        return 0, offset
    fmt = encoding & 0x0F
    parts = {
        0x00: ("<Q", 8),
        0x02: ("<H", 2),
        0x03: ("<I", 4),
        0x04: ("<Q", 8),
        0x09: ("<b", 1),
        0x0A: ("<h", 2),
        0x0B: ("<i", 4),
        0x0C: ("<q", 8),
    }
    if fmt == 0x01:
        value = 0
        shift = 0
        while True:
            byte = blob[offset]
            offset += 1
            value |= (byte & 0x7F) << shift
            if not byte & 0x80:
                break
            shift += 7
    else:
        spec = parts.get(fmt)
        if spec is None:
            raise ElfError(f"unsupported .eh_frame_hdr encoding 0x{encoding:02x}")
        fmt_char, size = spec
        value = struct.unpack_from(fmt_char, blob, offset)[0]
        offset += size
    application = encoding & 0x70
    if application == 0x10:
        value += field_addr
    elif application == 0x30:
        value += base
    elif application != 0x00:
        raise ElfError(f"unsupported .eh_frame_hdr application 0x{encoding:02x}")
    return value, offset


def function_ranges(image: Image) -> list[tuple[int, int]]:
    """Recover .text function ranges from the .eh_frame_hdr binary search table."""
    section = image.sections.get(".eh_frame_hdr")
    if section is None or len(section.data) < 4:
        raise ElfError("missing .eh_frame_hdr; cannot recover function boundaries")
    blob = section.data
    version, eh_enc, count_enc, table_enc = blob[:4]
    if version != 1:
        raise ElfError(f"unsupported .eh_frame_hdr version {version}")
    base = section.addr
    offset = 4
    _, offset = _read_encoded(blob, offset, base, eh_enc, base + offset)
    count, offset = _read_encoded(blob, offset, base, count_enc, base + offset)
    text_start = image.text_addr
    text_end = text_start + len(image.text)
    starts: set[int] = set()
    for _ in range(count):
        start, offset = _read_encoded(blob, offset, base, table_enc, base + offset)
        _, offset = _read_encoded(blob, offset, base, table_enc, base + offset)
        if text_start <= start < text_end and start % 4 == 0:
            starts.add(start)
    ordered = sorted(starts)
    if not ordered:
        raise ElfError(".eh_frame_hdr contains no .text functions")
    return [
        (start, ordered[index + 1] if index + 1 < len(ordered) else text_end)
        for index, start in enumerate(ordered)
    ]


def _adrp_page(pc: int, word: int) -> int:
    imm = (((word >> 5) & 0x7FFFF) << 2) | ((word >> 29) & 3)
    if imm & (1 << 20):
        imm -= 1 << 21
    return (pc & ~0xFFF) + (imm << 12)


def normalized_words(words: Iterable[int]) -> list[int]:
    """Mask layout-dependent fields so moved functions keep their fingerprint."""
    result: list[int] = []
    tracked: set[int] = set()
    for word in words:
        rd = word & 31
        if (word & 0x9F000000) == 0x90000000 or (word & 0x9F000000) == 0x10000000:
            result.append(word & ~0x60FFFFE0)
            tracked.add(rd)
            continue
        if (word & 0x7C000000) == 0x14000000:
            result.append(word & ~0x03FFFFFF)
            continue
        if (word & 0xFF000010) == 0x54000000:
            result.append(word & ~0x00FFFFE0)
            continue
        if (word & 0x7E000000) == 0x34000000:
            result.append(word & ~0x00FFFFE0)
            continue
        if (word & 0x7E000000) == 0x36000000:
            result.append(word & ~0x8007FFE0)
            continue
        if (word & 0x3B000000) == 0x18000000:
            result.append(word & ~0x00FFFFE0)
            tracked.discard(rd)
            continue

        rn = (word >> 5) & 31
        masked = word
        if (word & 0x1F000000) == 0x11000000:
            if rn in tracked:
                masked = word & ~0x003FFC00
            result.append(masked)
            if rn in tracked and not (word & 0x40000000):
                tracked.add(rd)
            else:
                tracked.discard(rd)
            continue
        if (word & 0x3B000000) == 0x39000000:
            if rn in tracked:
                masked = word & ~0x003FFC00
            result.append(masked)
            if word & (1 << 22):
                tracked.discard(rd)
            continue
        if (word & 0x3A000000) == 0x28000000:
            if rn in tracked:
                masked = word & ~0x003F8000
            result.append(masked)
            if word & (1 << 22):
                tracked.discard(rd)
                tracked.discard((word >> 10) & 31)
            continue
        result.append(masked)
        tracked.discard(rd)
    return result


def function_words(image: Image, start: int, end: int) -> tuple[int, ...]:
    if start < image.text_addr or end > image.text_addr + len(image.text) or start > end:
        raise ElfError(f"function range 0x{start:x}-0x{end:x} outside .text")
    count = (end - start) // 4
    return struct.unpack_from(f"<{count}I", image.text, start - image.text_addr)


def signature(words: Iterable[int]) -> str:
    masked = normalized_words(words)
    packed = struct.pack(f"<{len(masked)}I", *masked)
    return hashlib.sha256(packed).hexdigest()


def call_target(words: tuple[int, ...], start: int, index: int) -> int | None:
    """Decode the direct BL at instruction index to its target address."""
    if index < 0 or index >= len(words):
        return None
    word = words[index]
    if (word & 0xFC000000) != 0x94000000:
        return None
    immediate = word & 0x03FFFFFF
    if immediate & 0x02000000:
        immediate -= 0x04000000
    return start + index * 4 + immediate * 4


def _scan_add_targets(
    words: tuple[int, ...], start: int
) -> Iterator[tuple[int, int]]:
    """Yield (instruction index, resolved address) for ADRP/ADR + ADD references."""
    values: dict[int, int] = {}
    for index, word in enumerate(words):
        rd = word & 31
        rn = (word >> 5) & 31
        pc = start + index * 4
        if (word & 0x9F000000) == 0x90000000:
            values[rd] = _adrp_page(pc, word)
            continue
        if (word & 0x9F000000) == 0x10000000:
            imm = (((word >> 5) & 0x7FFFF) << 2) | ((word >> 29) & 3)
            if imm & (1 << 20):
                imm -= 1 << 21
            value = pc + imm
            values[rd] = value
            yield index, value
            continue
        if (word & 0x1F000000) == 0x11000000:
            imm12 = (word >> 10) & 0xFFF
            if word & (1 << 22):
                imm12 <<= 12
            if rn in values and not word & 0x40000000:
                value = values[rn] + imm12
                values[rd] = value
                yield index, value
            else:
                values.pop(rd, None)
            continue
        if (word & 0x3B000000) == 0x39000000:
            if word & (1 << 22):
                values.pop(rd, None)
            continue
        if (word & 0x7C000000) == 0x14000000 or (word & 0xFF000010) == 0x54000000:
            continue
        if (word & 0x7E000000) in (0x34000000, 0x36000000):
            continue
        if (word & 0x3A000000) == 0x28000000:
            if word & (1 << 22):
                values.pop(rd, None)
                values.pop((word >> 10) & 31, None)
            continue
        values.pop(rd, None)


def resolve_add_at(
    words: tuple[int, ...], start: int, index: int
) -> int | None:
    """Return the ADRP/ADR-based ADD target at instruction index, if any."""
    for found_index, value in _scan_add_targets(words, start):
        if found_index == index:
            return value
    return None


def referenced_strings(image: Image, start: int, end: int) -> list[str]:
    """Return printable C strings referenced by ADRP/ADR+ADD in a function."""
    strings: list[str] = []
    seen: set[str] = set()
    for _index, value in _scan_add_targets(function_words(image, start, end), start):
        text = image.cstring(value, 48)
        if text and 2 < len(text) and text not in seen:
            seen.add(text)
            strings.append(text)
    return strings


def scan_string_refs(
    image: Image, ranges: list[tuple[int, int]], anchors: set[str]
) -> dict[int, set[str]]:
    """Map function starts to anchor strings referenced by that function."""
    addresses: dict[int, set[str]] = {}
    for base, data in image.segments:
        for anchor in anchors:
            encoded = anchor.encode() + b"\0"
            position = data.find(encoded)
            while position >= 0:
                addresses.setdefault(base + position, set()).add(anchor)
                position = data.find(encoded, position + 1)
    if not addresses:
        return {}
    refs: dict[int, set[str]] = {}
    for start, end in ranges:
        for _index, value in _scan_add_targets(function_words(image, start, end), start):
            found = addresses.get(value)
            if found:
                refs.setdefault(start, set()).update(found)
    return refs


def find_plt_stub(image: Image, symbol: str) -> int | None:
    """Resolve a JUMP_SLOT symbol name to its .plt stub address."""
    rela = image.sections.get(".rela.plt")
    plt = image.sections.get(".plt")
    if rela is None or plt is None:
        return None
    if rela.link >= len(image.section_list):
        return None
    dynsym = image.section_list[rela.link]
    if dynsym.link >= len(image.section_list):
        return None
    dynstr = image.section_list[dynsym.link]
    got_slot = None
    entry_size = rela.entsize or 24
    sym_size = dynsym.entsize or 24
    for offset in range(0, len(rela.data) - entry_size + 1, entry_size):
        r_offset, r_info, _addend = struct.unpack_from("<QQq", rela.data, offset)
        if (r_info & 0xFFFFFFFF) != R_AARCH64_JUMP_SLOT:
            continue
        sym_index = r_info >> 32
        name_offset = struct.unpack_from("<I", dynsym.data, sym_index * sym_size)[0]
        end = dynstr.data.find(b"\0", name_offset)
        name = dynstr.data[name_offset:end].decode("ascii", "replace")
        if name == symbol:
            got_slot = r_offset
            break
    if got_slot is None:
        return None

    words = struct.unpack_from(f"<{len(plt.data) // 4}I", plt.data)
    for index, word in enumerate(words[:-1]):
        if (word & 0x9F000000) != 0x90000000:
            continue
        ldr = words[index + 1]
        if (ldr & 0xFFC00000) != 0xF9400000:
            continue
        if ((ldr >> 5) & 31) != (word & 31):
            continue
        page = _adrp_page(plt.addr + index * 4, word)
        target = page + (((ldr >> 10) & 0xFFF) << 3)
        if target == got_slot:
            return plt.addr + index * 4
    return None


def _prologue(words: tuple[int, ...]) -> list[str]:
    return [f"0x{word:08x}" for word in words[:2]]


def resolve(image: Image, manifest: dict) -> tuple[dict, dict, dict, dict, int]:
    """Resolve function sites, anchor helpers, data globals and PLT stubs."""
    ranges = function_ranges(image)
    entries: dict[str, dict] = {}
    for section_name in ("functions", "anchors"):
        for name, entry in manifest.get(section_name, {}).items():
            entries[name] = entry
    wanted_lengths = {entry["length"] for entry in entries.values()}
    by_key: dict[tuple[str, int], list[tuple[int, int]]] = {}
    for start, end in ranges:
        length = (end - start) // 4
        if length not in wanted_lengths:
            continue
        words = function_words(image, start, end)
        key = (signature(words), length)
        by_key.setdefault(key, []).append((start, end))

    resolved: dict[str, dict] = {}
    candidates: dict[str, list[tuple[int, int]]] = {
        name: list(by_key.get((entry["signature"], entry["length"]), []))
        for name, entry in entries.items()
    }
    words_cache: dict[int, tuple[int, ...]] = {}

    def words_for(start: int, end: int) -> tuple[int, ...]:
        words = words_cache.get(start)
        if words is None:
            words = function_words(image, start, end)
            words_cache[start] = words
        return words

    for _ in range(len(entries) + 2):
        progressed = False
        for name, entry in entries.items():
            if name in resolved:
                continue
            matches = candidates[name]
            if not matches:
                continue
            method = "signature"
            hint = entry.get("call_hint")
            if len(matches) > 1 and hint:
                anchor_name, call_index = hint
                target = resolved.get(anchor_name, {}).get("address")
                if target is not None:
                    filtered = [
                        (start, end)
                        for start, end in matches
                        if call_target(words_for(start, end), start, call_index) == target
                    ]
                    if filtered:
                        matches = filtered
                        method = "signature+call"
            caller_hint = entry.get("caller_hint")
            if len(matches) > 1 and caller_hint:
                caller = resolved.get(caller_hint["name"])
                if caller is not None:
                    caller_start = caller["address"]
                    caller_end = next(
                        end for start, end in ranges if start == caller_start
                    )
                    caller_words = words_for(caller_start, caller_end)
                    targets = {
                        call_target(caller_words, caller_start, index)
                        for index in caller_hint["call_indices"]
                    }
                    filtered = [
                        (start, end) for start, end in matches if start in targets
                    ]
                    if filtered:
                        matches = filtered
                        method = "signature+caller"
            if len(matches) == 1:
                start, end = matches[0]
                resolved[name] = {
                    "old": entry.get("old"),
                    "address": start,
                    "prologue": _prologue(words_for(start, end)),
                    "method": method,
                }
                progressed = True
            elif len(matches) > 1:
                candidates[name] = matches
        if not progressed:
            break

    unresolved_anchor_strings: set[str] = set()
    for section_name in ("functions", "anchors"):
        for name, entry in manifest.get(section_name, {}).items():
            if name in resolved:
                continue
            if not candidates[name] and entry.get("anchors"):
                unresolved_anchor_strings.update(entry["anchors"])
    anchor_refs: dict[int, set[str]] = {}
    if unresolved_anchor_strings:
        anchor_refs = scan_string_refs(image, ranges, unresolved_anchor_strings)

    functions: dict[str, dict] = {}
    anchors: dict[str, dict] = {}
    for section_name, destination in (("functions", functions), ("anchors", anchors)):
        for name, entry in manifest.get(section_name, {}).items():
            if name in resolved:
                destination[name] = resolved[name]
                continue
            matches = candidates[name]
            item = {"old": entry.get("old"), "address": None}
            if len(matches) > 1:
                item["method"] = "ambiguous"
                item["candidates"] = [start for start, _ in matches]
            else:
                item["method"] = "unresolved"
                wanted = set(entry.get("anchors", []))
                if wanted and anchor_refs:
                    scored = [
                        (len(wanted & strings), start)
                        for start, strings in anchor_refs.items()
                        if wanted & strings
                    ]
                    scored.sort(key=lambda pair: (-pair[0], pair[1]))
                    if scored:
                        item["method"] = "anchor-candidates"
                        item["candidates"] = [start for _, start in scored[:12]]
                if wanted:
                    item["anchors"] = entry["anchors"]
            destination[name] = item

    globals_found: dict[str, dict] = {}
    for name, entry in manifest.get("globals", {}).items():
        result = {"old": entry.get("old"), "address": None, "method": "unresolved"}
        for source in entry.get("sources", []):
            function_name, add_index = source["function"], source["add_index"]
            function = resolved.get(function_name)
            if not function:
                continue
            start = function["address"]
            end = next(end for begin, end in ranges if begin == start)
            value = resolve_add_at(words_for(start, end), start, add_index)
            if value is not None:
                result.update(
                    {
                        "address": value,
                        "method": f"add:{function_name}+{add_index}",
                    }
                )
                break
        globals_found[name] = result

    plt_found: dict[str, dict] = {}
    for name, entry in manifest.get("plt", {}).items():
        plt_found[name] = {
            "old": entry.get("old"),
            "address": find_plt_stub(image, entry["symbol"]),
            "method": f"plt:{entry['symbol']}",
        }

    return functions, anchors, globals_found, plt_found, len(ranges)


def format_report(
    image: Image,
    functions: dict,
    anchors: dict,
    globals_found: dict,
    plt_found: dict,
    function_count: int,
) -> str:
    lines = [f"{image.path}: {function_count} functions"]
    for name, entry in functions.items():
        old = entry.get("old")
        old_text = f"0x{old:x}" if isinstance(old, int) else "?"
        if entry.get("address") is not None:
            words = " ".join(entry["prologue"])
            lines.append(
                f"{name:28s} old={old_text:<10s} new=0x{entry['address']:x}  "
                f"words={words}  [{entry['method']}]"
            )
        else:
            lines.append(
                f"{name:28s} old={old_text:<10s} UNRESOLVED [{entry['method']}]"
            )
            if entry.get("anchors"):
                lines.append("  anchors: " + ", ".join(entry["anchors"]))
            if entry.get("candidates"):
                lines.append(
                    "  candidates: "
                    + ", ".join(f"0x{value:x}" for value in entry["candidates"])
                )
    for name, entry in globals_found.items():
        old = entry.get("old")
        old_text = f"0x{old:x}" if isinstance(old, int) else "?"
        if entry.get("address") is not None:
            lines.append(
                f"{name:28s} old={old_text:<10s} new=0x{entry['address']:x}  "
                f"[{entry['method']}]"
            )
        else:
            lines.append(
                f"{name:28s} old={old_text:<10s} UNRESOLVED [{entry['method']}]"
            )
    for name, entry in plt_found.items():
        old = entry.get("old")
        old_text = f"0x{old:x}" if isinstance(old, int) else "?"
        if entry.get("address") is not None:
            lines.append(
                f"{name:28s} old={old_text:<10s} new=0x{entry['address']:x}  "
                f"[{entry['method']}]"
            )
        else:
            lines.append(
                f"{name:28s} old={old_text:<10s} UNRESOLVED [{entry['method']}]"
            )
    unresolved_anchors = [
        name for name, entry in anchors.items() if entry.get("address") is None
    ]
    if unresolved_anchors:
        lines.append(
            "unresolved helpers: " + ", ".join(unresolved_anchors)
        )
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("library", type=Path, help="path to libmain.so")
    parser.add_argument("--manifest", type=Path, default=MANIFEST)
    parser.add_argument("--json", action="store_true", help="emit JSON")
    args = parser.parse_args(argv)
    try:
        manifest = json.loads(args.manifest.read_text(encoding="utf-8"))
        image = load_image(args.library)
        functions, anchors, globals_found, plt_found, count = resolve(image, manifest)
    except (OSError, ValueError, KeyError, struct.error, ElfError) as error:
        print(f"error: {error}", file=sys.stderr)
        return 2
    if args.json:
        print(
            json.dumps(
                {
                    "library": str(args.library),
                    "functions": functions,
                    "anchors": anchors,
                    "globals": globals_found,
                    "plt": plt_found,
                    "functionCount": count,
                },
                indent=2,
            )
        )
    else:
        print(format_report(image, functions, anchors, globals_found, plt_found, count))
    all_hooks = list(functions.values()) + list(globals_found.values()) + list(
        plt_found.values()
    )
    missing = [entry for entry in all_hooks if entry.get("address") is None]
    return 0 if not missing else 1


if __name__ == "__main__":
    raise SystemExit(main())
