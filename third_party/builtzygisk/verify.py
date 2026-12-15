#!/usr/bin/env python3
"""Verify vendored source hashes and the exact assets csud embeds (stdlib only)."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import struct
import subprocess
import tarfile
import tempfile

HERE = Path(__file__).resolve().parent
REPO = HERE.parent.parent
NAMES = ("libandroid_runtime_ext.so", "libsys_bridge.so", "zygisk-ptrace64", "zygiskd64")
ABIS = {"aarch64": ("arm64-v8a", 183), "x86_64": ("x86_64", 62)}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def inputs(manifest):
    for name, expected in manifest["source_inputs"].items():
        path = HERE / "source-inputs" / name
        require(sha(path) == expected, f"source hash mismatch: {name}")
    for name, expected in manifest["adaptations"].items():
        require(sha(HERE / name) == expected, f"adaptation hash mismatch: {name}")
    print(f"PASS source inputs: {len(manifest['source_inputs'])}; adaptations: {len(manifest['adaptations'])}")


def elf(path, machine, version, check_version=True):
    data = path.read_bytes()
    require(data[:6] == b"\x7fELF\x02\x01", f"not ELF64 little-endian: {path}")
    require(struct.unpack_from("<H", data, 18)[0] == machine, f"wrong ABI: {path}")
    phoff = struct.unpack_from("<Q", data, 32)[0]
    entsize, count = struct.unpack_from("<HH", data, 54)
    require(entsize >= 56 and count > 0, f"invalid program headers: {path}")
    loads = []
    for i in range(count):
        kind, _, offset, vaddr, _, _, _, align = struct.unpack_from("<IIQQQQQQ", data, phoff + i * entsize)
        if kind == 1:
            require(align >= 16384 and align & (align - 1) == 0, f"not 16KB aligned: {path}: {align}")
            require(offset % 16384 == vaddr % 16384, f"16KB offset mismatch: {path}")
            loads.append(align)
    require(loads, f"missing LOAD segments: {path}")
    if check_version:
        require(version.encode() in data, f"missing actual build version: {path}")
    return loads


def embedded(manifest, output):
    context = socket_policy_contract(None, (REPO / "userspace/csud/src/builtin_zygisk_sepolicy.rule").read_text(encoding="utf-8"), manifest["contracts"])
    version = manifest["rebuild"]["version_string"]
    for arch, (abi, machine) in ABIS.items():
        for name in NAMES:
            path = output / abi / name if output else REPO / "userspace/csud/bin" / arch / "builtin-zygisk" / name
            expected = manifest["embedded"][arch]["builtin-zygisk/" + name]
            if name == "zygiskd64":
                require(context.encode() in path.read_bytes(), f"daemon binary socket context differs: {path}")
            require(sha(path) == expected, f"embedded hash mismatch: {path}")
            loads = elf(path, machine, version, name != "libsys_bridge.so")
            print(f"PASS {arch}/{name}: sha256={expected}; LOAD align={','.join(hex(n) for n in loads)}")
    if not output:
        duplicate = REPO / "userspace/csud/bin/builtin-zygisk/manifest.json"
        require(json.loads(duplicate.read_text(encoding="utf-8")) == manifest, "embedded metadata copy differs from provenance manifest")
        protocol = REPO / "userspace/csud/src/builtin_zygisk_protocol.rs"
        require(sha(protocol) == manifest["contracts"]["configuration_protocol_sha256"], "manager configuration protocol changed")
        wrapper = (REPO / "userspace/csud/src/builtin_zygisk.rs").read_text(encoding="utf-8")
        for text in ("/data/system/app_cache", "app.sync.config.v1", "builtin-zygisk/zygisk-ptrace64", "builtin-zygisk/zygiskd64", "builtin-zygisk/libandroid_runtime_ext.so", "builtin-zygisk/libsys_bridge.so", manifest["upstream_tag"]):
            require(text in wrapper, f"missing csud contract: {text}")
        print("PASS metadata mirror; manager v1 protocol unchanged; csud names/runtime contract")


def socket_policy_contract(source, policy, contracts):
    """Keep the boot policy matched to the socket inode the pinned daemon emits."""
    context = contracts["engine_socket_file_context"]
    matched = re.fullmatch(r"u:object_r:([a-zA-Z0-9_]+):s0", context)
    require(matched is not None, "invalid engine socket file context")
    label = matched.group(1)
    if source is not None:
        # Preserve quoted strings while removing Rust line/block comments.
        source = re.sub(r'("(?:\\.|[^"\\])*")|/\*.*?\*/|//[^\r\n]*',
                        lambda m: m.group(1) or "", source, flags=re.S)
        start = source.find("pub fn unix_listener_from_path(")
        require(start >= 0, "daemon listener definition not found")
        opening = source.find("{", start)
        require(opening >= 0, "daemon listener body not found")
        depth, end = 0, None
        for token in re.finditer(r'"(?:\\.|[^"\\])*"|[{}]', source[opening:]):
            if token.group() == "{":
                depth += 1
            elif token.group() == "}":
                depth -= 1
                if depth == 0:
                    end = opening + token.end()
                    break
        require(end is not None, "daemon listener definition is incomplete")
        listener = source[opening:end]
        calls = re.findall(r'Command\s*::\s*new\s*\(\s*"chcon"\s*\)', listener)
        labels = re.findall(r'Command\s*::\s*new\s*\(\s*"chcon"\s*\)\s*\.arg\(\s*"(u:object_r:[a-zA-Z0-9_]+:s0)"\s*\)\s*\.arg\(\s*path\s*\)\s*\.status\(\s*\)', listener)
        require(len(calls) == 1 and labels == [context], "daemon socket label differs from boot policy contract")
    matching = []
    for raw in policy.splitlines():
        line = raw.split("#", 1)[0].strip()
        if not line:
            continue
        tokens = re.findall(r"[{}]|[^\s{}]+", line)
        if tokens[0] != "allow":
            continue
        fields, pos = [], 1
        for _ in range(4):
            require(pos < len(tokens), "incomplete boot policy allow rule")
            if tokens[pos] == "{":
                pos += 1
                values = set()
                while pos < len(tokens) and tokens[pos] != "}":
                    require(tokens[pos] != "{", "nested boot policy set")
                    values.add(tokens[pos])
                    pos += 1
                require(pos < len(tokens) and values, "unclosed or empty boot policy set")
                pos += 1
            else:
                require(tokens[pos] != "}", "unexpected boot policy close brace")
                values = {tokens[pos]}
                pos += 1
            fields.append(values)
        require(pos == len(tokens), "unexpected boot policy allow fields")
        domains, targets, classes, permissions = fields
        if (label in targets or "*" in targets) and ("sock_file" in classes or "*" in classes):
            matching.append((domains, targets, classes, permissions))
    expected = [({"zygote"}, {label}, {"sock_file"}, {"read", "write", "getattr", "open"})]
    require(matching == expected, "boot policy must grant only the expected zygote socket-file access")
    return context


def unpack(archive, dest):
    dest.mkdir(parents=True, exist_ok=True)
    with tarfile.open(archive, "r:gz") as tf:
        # All archives have one top-level directory. Reject traversal and unsafe links.
        for member in tf.getmembers():
            parts = Path(member.name).parts[1:]
            if not parts:
                continue
            require(not member.issym() and not member.islnk(), f"unexpected archive link: {member.name}")
            require(".." not in parts and not Path(*parts).is_absolute(), f"unsafe archive path: {member.name}")
            member.name = str(Path(*parts))
            tf.extract(member, dest, filter="data")


def patch_check(manifest):
    with tempfile.TemporaryDirectory(prefix="claudsu-zygisk-verify-") as tmp:
        root = Path(tmp)
        unpack(HERE / "source-inputs/NyaZygisk-v2.7.tar.gz", root)
        for name, spec in manifest["submodules"].items():
            unpack(HERE / "source-inputs" / spec["archive"], root / "loader/src/external" / name)
        patch = HERE / "claudsu.patch"
        subprocess.run(["git", "init", "-q"], cwd=root, check=True)
        subprocess.run(["git", "apply", "--check", str(patch)], cwd=root, check=True)
        subprocess.run(["git", "apply", "--verbose", str(patch)], cwd=root, check=True, capture_output=True)
        source = (root / "zygiskd/src/root_impl/kernelsu.rs").read_text(encoding="utf-8")
        uapi = (REPO / "uapi/supercall.h").read_text(encoding="utf-8")
        for local, public in (("INSTALL_MAGIC1", "CSU_INSTALL_MAGIC1"), ("INSTALL_MAGIC2", "CSU_INSTALL_MAGIC2")):
            value = re.search(rf"const {local}: u32 = (0x[0-9A-Fa-f]+)", source).group(1)
            require(re.search(rf"{public} = {value};", uapi), f"driver magic differs: {local}")
        maximum = re.search(r"const MAX_UAPI: u32 = ([0-9]+)", source).group(1)
        require(re.search(rf"KERNEL_SU_UAPI_VERSION = {maximum};", uapi), "engine UAPI differs from current kernel")
        require('prop_path_ = zygiskd::GetTmpPath() + "/runtime_status";' in (root / "loader/src/ptracer/monitor_impl.cpp").read_text(encoding="utf-8"), "runtime status path changed")
        require('SOCKET_NAME[] = "app_sync"' in (root / "loader/src/ptracer/monitor.hpp").read_text(encoding="utf-8"), "monitor socket changed")
        require('LP_SELECT("app32", "app64")' in (root / "loader/src/include/daemon.hpp").read_text(encoding="utf-8"), "daemon socket changed")
        socket_policy_contract((root / "zygiskd/src/utils.rs").read_text(encoding="utf-8"), (REPO / "userspace/csud/src/builtin_zygisk_sepolicy.rule").read_text(encoding="utf-8"), manifest["contracts"])
        print("PASS clean source + all pinned submodules: git apply --check/apply; ClaudSU UAPI/magic/runtime naming; engine socket policy")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--inputs-only", action="store_true")
    parser.add_argument("--check-patch", action="store_true")
    parser.add_argument("--built-output", type=Path)
    args = parser.parse_args()
    manifest = json.loads((HERE / "manifest.json").read_text(encoding="utf-8"))
    inputs(manifest)
    if args.check_patch:
        patch_check(manifest)
    if not args.inputs_only:
        embedded(manifest, args.built_output)


if __name__ == "__main__":
    main()
