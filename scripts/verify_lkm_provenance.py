#!/usr/bin/env python3
"""Fail-closed provenance checks for ClaudSU modules and packaged daemons.

This is a source-consistency check, NOT proof of hardware compatibility or a
cryptographic attestation. Never fabricate metadata for precompiled modules.
"""
from __future__ import annotations
import argparse
import hashlib
import json
import struct
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
GENERATED = {"build", ".cxx", ".gradle", ".kotlin", "target", "__pycache__", "out", "out-x64", ".git"}
SUFFIXES = {".c", ".h", ".S", ".s", ".rs", ".kt", ".java", ".aidl", ".proto", ".xml", ".png", ".webp", ".ttf", ".toml", ".py", ".sh", ".kts", ".properties", ".json", ".zip", ".gz", ".patch", ".rule", ".lock", ".cmake"}


def config(root: Path = ROOT) -> dict:
    return json.loads((root / "claudsu-build.json").read_text())


def source_hash(root: Path = ROOT) -> str:
    """Content hash, including dirty/untracked source; exclude all generated outputs."""
    files = set()
    for directory in ("kernel", "uapi", "userspace/csud/src", "userspace/csuinit/src", "userspace/boot-compat", "manager/app/src/main", "manager/app/src/test", "third_party/builtzygisk", "scripts"):
        for p in (root / directory).rglob("*"):
            rel = p.relative_to(root)
            if (any(x in GENERATED for x in rel.parts) or "jniLibs" in rel.parts
                    or p.name in {"compile_commands.json", "claudsu.mod.c"}):
                continue
            if p.is_file() and (p.suffix in SUFFIXES or p.name in {"Kbuild", "Kconfig", "Makefile", "banner"}):
                files.add(rel.as_posix())
    for name in ("claudsu-build.json", "Cargo.toml", "Cargo.lock", "userspace/csud/build.rs", "userspace/csud/Cargo.toml", "userspace/csuinit/build.rs", "userspace/csuinit/Cargo.toml", "manager/build.gradle.kts", "manager/app/build.gradle.kts", "manager/settings.gradle.kts", "manager/gradle/libs.versions.toml"):
        files.add(name)
    h = hashlib.sha256(b"ClaudSU-source-v2\0")
    for name in sorted(files):
        data = (root / name).read_bytes()
        key = name.encode()
        h.update(len(key).to_bytes(8, "big")); h.update(key)
        h.update(len(data).to_bytes(8, "big")); h.update(data)
    return h.hexdigest()


def modinfo(path: Path) -> tuple[int, dict[str, str]]:
    """Parse .modinfo from a little-endian ELF64 relocatable, without shell tools."""
    b = path.read_bytes()
    if len(b) < 64 or b[:6] != b"\x7fELF\x02\x01" or struct.unpack_from("<H", b, 16)[0] != 1:
        raise ValueError(f"not an ELF64 little-endian module: {path}")
    machine = struct.unpack_from("<H", b, 18)[0]
    off = struct.unpack_from("<Q", b, 40)[0]
    size, count, names = struct.unpack_from("<HHH", b, 58)
    if size != 64 or names >= count or off + size * count > len(b):
        raise ValueError(f"invalid ELF section table: {path}")
    sections = [struct.unpack_from("<IIQQQQIIQQ", b, off+i*size) for i in range(count)]
    strings = sections[names]
    table = b[strings[4]:strings[4]+strings[5]]
    for s in sections:
        end = table.find(b"\0", s[0])
        if table[s[0]:end] == b".modinfo":
            if s[4] + s[5] > len(b):
                raise ValueError("module metadata out of bounds")
            entries = [x.split(b"=",1) for x in b[s[4]:s[4]+s[5]].split(b"\0") if b"=" in x]
            return machine, {k.decode():v.decode() for k,v in entries}
    raise ValueError(f"no .modinfo: {path}")


def verify(root: Path, arch: str) -> list[dict]:
    c, fingerprint = config(root), source_hash(root)
    result = []
    for kmi in c["kmis"]:
        p = root / "userspace/csud/bin" / arch / (kmi+"_claudsu.ko")
        machine, info = modinfo(p)
        required = {"name":"claudsu", "claudsu_source_hash":fingerprint,
                    "claudsu_kmi":kmi, "claudsu_version":str(c["version_code"]),
                    "claudsu_manager":c["manager_package"], "claudsu_certificate":c["manager_certificate_sha256"]}
        for key, expected in required.items():
            if info.get(key) != expected:
                raise ValueError(f"{arch}/{kmi}: {key} mismatch/missing. REBUILD CURRENT SOURCE (do not rename upstream .ko)")
        if machine != {"aarch64":183, "x86_64":62}[arch]:
            raise ValueError(f"wrong ELF architecture: {p}")
        kernel = kmi.split("-",1)[1]
        if not info.get("vermagic", "").startswith(kernel+"."):
            raise ValueError(f"KMI/vermagic mismatch: {p}")
        result.append({"file":p.name,"sha256":hashlib.sha256(p.read_bytes()).hexdigest(),"modinfo":info})
    # init runs before /system is mounted: a downloaded/old/dynamically-linked
    # init can silently undo the .ko provenance checks at boot time.
    init = root / "userspace/csud/bin" / arch / "csuinit"
    data = init.read_bytes()
    if len(data) < 64 or data[:6] != b"\x7fELF\x02\x01" or fingerprint.encode() not in data:
        raise ValueError(f"stale/non-ELF csuinit for {arch}: rebuild boot-time loader")
    if struct.unpack_from("<H", data, 18)[0] != {"aarch64":183, "x86_64":62}[arch]:
        raise ValueError(f"wrong csuinit architecture: {arch}")
    phoff = struct.unpack_from("<Q", data, 32)[0]
    phsize, phcount = struct.unpack_from("<HH", data, 54)
    if phoff + phsize * phcount > len(data):
        raise ValueError("invalid csuinit program headers")
    if any(struct.unpack_from("<I", data, phoff+i*phsize)[0] == 3 for i in range(phcount)):
        raise ValueError("csuinit must be statically linked for early boot")
    return result


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--root",type=Path,default=ROOT)
    ap.add_argument("--print-hash",action="store_true")
    ap.add_argument("--arch",choices=("aarch64","x86_64"))
    ap.add_argument("--rust-output",type=Path)
    ap.add_argument("--jni",type=Path)
    args = ap.parse_args()
    r = args.root.resolve()
    if args.print_hash:
        print(source_hash(r)); return 0
    arches = [args.arch] if args.arch else config(r)["module_architectures"]
    records = {a:verify(r,a) for a in arches}
    fingerprint = source_hash(r)
    if args.rust_output:
        if not args.arch: raise ValueError("--rust-output needs --arch")
        body = "pub const BUILD_FINGERPRINT: &str = "+json.dumps(fingerprint)+";\n"
        body += "pub const VERIFIED_MODULES: &[(&str, &str)] = &[\n"
        body += "".join("    ("+json.dumps(x["file"])+", "+json.dumps(x["sha256"])+"),\n" for x in records[args.arch])
        args.rust_output.write_text(body+"];\n")
    if args.jni:
        sidecar = json.loads(args.jni.with_suffix(".so.build.json").read_text())
        actual = hashlib.sha256(args.jni.read_bytes()).hexdigest()
        if sidecar.get("fingerprint") != fingerprint or sidecar.get("sha256") != actual:
            raise ValueError("stale libcsud.so: rebuild csuinit -> all LKM -> csud -> APK")
        if fingerprint.encode() not in args.jni.read_bytes():
            raise ValueError("daemon lacks the current source fingerprint")
    print("Verified LKM provenance: "+", ".join(f"{a}={len(v)}" for a,v in records.items()))
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (OSError, ValueError, KeyError, struct.error) as error:
        print("BLOCKED:", error)
        raise SystemExit(1)
