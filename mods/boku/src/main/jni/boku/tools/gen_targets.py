#!/usr/bin/env python3
"""Turn targets.def into the plain target table.

The generated table stores the class and method names as ordinary string
literals. Edit targets.def, never the generated header or source.
"""

import re
import sys

TARGET_ID = re.compile(r"T_[A-Z0-9_]+")


def parse(path):
    rows = []
    with open(path, "r", encoding="utf-8") as source:
        for number, line in enumerate(source, 1):
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            parts = line.split("|")
            if len(parts) != 5:
                raise SystemExit(f"{path}:{number}: expected 5 fields, got {len(parts)}")
            target_id, class_name, method_name, parameter_count, parameter_type = parts
            if not TARGET_ID.fullmatch(target_id):
                raise SystemExit(f"{path}:{number}: bad target id {target_id!r}")
            if not class_name or not method_name:
                raise SystemExit(f"{path}:{number}: empty class or method")
            if not parameter_count.isdigit() or not 0 <= int(parameter_count) <= 255:
                raise SystemExit(f"{path}:{number}: bad parameter count {parameter_count!r}")
            rows.append(
                (target_id, class_name, method_name, int(parameter_count), parameter_type)
            )
    if not rows:
        raise SystemExit(f"{path}: no targets")
    seen = set()
    for row in rows:
        if row[0] in seen:
            raise SystemExit(f"{path}: duplicate target id {row[0]}")
        seen.add(row[0])
    return rows


def escape(text):
    return text.replace("\\", "\\\\").replace('"', '\\"')


def emit_header(path, rows):
    lines = [
        "#pragma once",
        "",
        "#include <cstdint>",
        "",
        "// Generated from targets.def; edit that file, not this one.",
        "enum TargetId {",
    ]
    for target_id, _, _, _, _ in rows:
        lines.append(f"    {target_id},")
    lines += [
        "    T_COUNT,",
        "};",
        "",
        "struct TargetInfo {",
        "    const char* className;",
        "    const char* methodName;",
        "    const char* parameterType;",
        "    uint8_t parameterCount;",
        "};",
        "",
        "extern const TargetInfo kTargetInfo[T_COUNT];",
        "",
    ]
    with open(path, "w", encoding="utf-8") as out:
        out.write("\n".join(lines))


def emit_source(path, rows):
    lines = [
        '#include "targets_generated.h"',
        "",
        "const TargetInfo kTargetInfo[T_COUNT] = {",
    ]
    for _, class_name, method_name, parameter_count, parameter_type in rows:
        parameter = "nullptr" if not parameter_type else f'"{escape(parameter_type)}"'
        lines.append(
            f'    {{"{escape(class_name)}", "{escape(method_name)}", '
            f"{parameter}, {parameter_count}}},"
        )
    lines += [
        "};",
        "",
    ]
    with open(path, "w", encoding="utf-8") as out:
        out.write("\n".join(lines))


def main():
    if len(sys.argv) != 4:
        raise SystemExit("usage: gen_targets.py <targets.def> <header-out> <source-out>")
    def_path, header_path, source_path = sys.argv[1:]
    rows = parse(def_path)
    emit_header(header_path, rows)
    emit_source(source_path, rows)


if __name__ == "__main__":
    main()
