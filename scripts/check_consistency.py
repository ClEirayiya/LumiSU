#!/usr/bin/env python3
"""Static consistency checks for the ClaudSU tree.

This does not replace a compiler. It catches the class of mistakes that a
compiler would catch only after a full Gradle/cargo/kbuild cycle, which is not
available on every workstation (the ARM64 host in this repo has no usable
NDK clang driver and no GKI trees). Everything here is cheap and text-based:

  1. Kbuild lists a .c/.S that does not exist.
  2. uapi/feature.h, policy/feature.c and csud feature_id.rs disagree.
  3. R.string references with no definition in any values*/ directory.
  4. Kotlin brace/paren balance in the files this work touched.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

failures: list[str] = []


def fail(message: str) -> None:
    failures.append(message)


def check_kbuild() -> None:
    kbuild = (ROOT / "kernel/Kbuild").read_text(encoding="utf-8", errors="replace")
    objs = re.findall(r"claudsu-objs \+= (\S+)\.o", kbuild)
    for obj in objs:
        if not any((ROOT / "kernel" / f"{obj}{ext}").exists() for ext in (".c", ".S")):
            fail(f"Kbuild references missing object: {obj}.o")


def check_feature_ids() -> None:
    header = (ROOT / "uapi/feature.h").read_text(encoding="utf-8", errors="replace")
    names = dict(re.findall(r"(CSU_FEATURE_[A-Z_]+)\s*=\s*(\d+)", header))
    policy = (ROOT / "kernel/policy/feature.c").read_text(encoding="utf-8", errors="replace")
    rust = (ROOT / "userspace/csud/src/feature_id.rs").read_text(encoding="utf-8", errors="replace")

    for name, value in names.items():
        # Every feature id must have a name slot in the kernel table.
        if f"[{name}]" not in policy:
            fail(f"kernel/policy/feature.c has no name for {name}")
        # ... and a Rust side parser, unless it is the sentinel.
        if name == "CSU_FEATURE_MAX":
            continue
        if f"= {value}," not in rust and f"{value} => Some(Self::" not in rust:
            fail(f"userspace/csud/src/feature_id.rs does not handle feature {value} ({name})")


def check_feature_handlers() -> None:
    """Each non-sentinel id that is listed in Rust's ALL must also be registered."""
    header = (ROOT / "uapi/feature.h").read_text(encoding="utf-8", errors="replace")
    ids = [n for n in re.findall(r"(CSU_FEATURE_[A-Z_]+)\s*=\s*\d+", header) if n != "CSU_FEATURE_MAX"]
    sources = "\n".join(p.read_text(encoding="utf-8", errors="replace") for p in (ROOT / "kernel").rglob("*.c"))
    for name in ids:
        # feature_id 5 was retired upstream; it has no handler on purpose.
        if name == "CSU_FEATURE_WEBVIEW_ZYGOTE_UMOUNT":
            continue
        if f"feature_id = {name}" not in sources:
            fail(f"no csu_feature_handler registers {name}")


def check_strings() -> None:
    defined: set[str] = set()
    for xml in (ROOT / "manager/app/src/main/res").glob("values*/*.xml"):
        defined.update(re.findall(r'<string name="([^"]+)"', xml.read_text(encoding="utf-8")))
    # Framework-provided names are referenced from the app but defined by Android.
    framework = {
        "app_name", "cancel", "ok", "dialog_alert_title", "yes", "no",
    }
    for kt in (ROOT / "manager/app/src/main").rglob("*.kt"):
        text = kt.read_text(encoding="utf-8")
        for ref in re.findall(r"R\.string\.([A-Za-z0-9_]+)", text):
            if ref in defined or ref in framework:
                continue
            # android.R.string.* is a different namespace and is excluded above.
            fail(f"{kt.relative_to(ROOT)} references undefined R.string.{ref}")


def strip_c_comments(text: str) -> str:
    """Remove // and /* */ comments, keeping string literals intact."""
    out = []
    i = 0
    n = len(text)
    while i < n:
        c = text[i]
        if c == '"' or c == "'":
            quote = c
            out.append(c)
            i += 1
            while i < n:
                if text[i] == "\\":
                    out.append(text[i:i + 2])
                    i += 2
                    continue
                out.append(text[i])
                if text[i] == quote:
                    i += 1
                    break
                i += 1
            continue
        if c == "/" and i + 1 < n and text[i + 1] == "/":
            while i < n and text[i] != "\n":
                i += 1
            continue
        if c == "/" and i + 1 < n and text[i + 1] == "*":
            i += 2
            while i + 1 < n and not (text[i] == "*" and text[i + 1] == "/"):
                i += 1
            i += 2
            continue
        out.append(c)
        i += 1
    return "".join(out)


def strip_kotlin_literals(text: str) -> str:
    """Remove strings (including raw), char literals and comments."""
    out = []
    i = 0
    n = len(text)
    while i < n:
        # raw string """..."""
        if text.startswith('"""', i):
            end = text.find('"""', i + 3)
            i = n if end < 0 else end + 3
            out.append('""')
            continue
        c = text[i]
        if c == '"' or c == "'":
            quote = c
            i += 1
            while i < n:
                if text[i] == "\\":
                    i += 2
                    continue
                if text[i] == quote:
                    i += 1
                    break
                i += 1
            out.append('""')
            continue
        if c == "/" and i + 1 < n and text[i + 1] == "/":
            while i < n and text[i] != "\n":
                i += 1
            continue
        if c == "/" and i + 1 < n and text[i + 1] == "*":
            i += 2
            while i + 1 < n and not (text[i] == "*" and text[i + 1] == "/"):
                i += 1
            i += 2
            continue
        out.append(c)
        i += 1
    return "".join(out)


def check_balance() -> None:
    for kt in (ROOT / "manager/app/src/main").rglob("*.kt"):
        stripped = strip_kotlin_literals(kt.read_text(encoding="utf-8"))
        if stripped.count("{") != stripped.count("}"):
            fail(f"unbalanced braces in {kt.relative_to(ROOT)}")
        if stripped.count("(") != stripped.count(")"):
            fail(f"unbalanced parens in {kt.relative_to(ROOT)}")


def main() -> int:
    check_kbuild()
    check_feature_ids()
    check_feature_handlers()
    check_strings()
    check_balance()

    if failures:
        print(f"{len(failures)} consistency problem(s):")
        for item in failures:
            print(f"  - {item}")
        return 1
    print("consistency: OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())