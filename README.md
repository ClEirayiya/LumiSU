# LumiSU

LumiSU is a source-available Android root manager derived from [KernelSU](https://github.com/tiann/KernelSU).
It provides kernel-level `su`, a module system, a Rust userspace daemon and a Kotlin/Compose manager app.

- Manager package: `me.weishu.claudsu`
- Manager label: LumiSU
- Kernel module name: `claudsu`
- Daemon: `/data/adb/csud`
- License: GPL-3.0 (see `LICENSE`)

## Components

| Path | What it is |
| --- | --- |
| `kernel/` | GKI loadable kernel module `claudsu.ko`, built for 8 KMIs (android12-5.10 … android17-6.18), arm64 and x86_64 |
| `uapi/` | Kernel ⇄ userspace ABI (supercall, feature, build-info ioctls) |
| `userspace/csud/` | Rust daemon: su server, module handling, security policy, block-device write guard |
| `userspace/csuinit/` | Early-boot shim that loads the module and starts the daemon |
| `userspace/boot-compat/` | Boot image / magiskboot compatibility helpers |
| `manager/` | Kotlin + Jetpack Compose manager app |
| `scripts/` | Provenance, consistency and packaging checks |
| `third_party/builtzygisk/` | Vendored zygisk build inputs (GPL-3.0, upstream attribution kept) |
| `website/`, `js/`, `fastlane/`, `docs/`, `branding/` | Site, npm wrapper, store metadata, docs, artwork |

Kernel-side protection is implemented as LSM hooks registered by the module
(`file_permission`, `file_ioctl`, `mmap_file`, plus syscall hooks for
`init_module`/`finit_module`/`reboot`). A device whose kernel image does not carry
these hooks still boots, but the corresponding protections degrade silently —
check the manager's kernel page after patching.

## Fork lineage

Upstream snapshot: `tiann/KernelSU` at commit `64833c005eca6a8dc3d73ec2d37d84c37e0d9ad2`.
Renames and behavioural changes are listed in `CLAUDSU_CUSTOMIZATIONS.md`.
Upstream license, attribution and endpoint references are preserved.

## Building

Build artifacts are **not** committed: prebuilt `*.ko`, `libcsud.so`, `csuinit`
and signed APKs are all produced locally. `manager/app/src/main/jniLibs/` and
`userspace/csud/bin/` therefore look empty after a fresh clone.

### Kernel module

Requires an Android NDK (r29 or newer, LLVM) and the matching GKI kernel sources.

```sh
JOBS=8 ./build-one-kmi.sh android15-6.6      # aarch64
JOBS=8 ./build-one-kmi-x86.sh android15-6.6  # x86_64
```

Both scripts abort with exit code 13 if the produced module still has unresolved
`csu_*` symbols — a module that fails this gate would fail to load at boot and leave
the device without root.

### Daemon

```sh
cargo build --release --target aarch64-linux-android
```

`userspace/csud/build.rs` runs `scripts/verify_lkm_provenance.py` over the module
trees and `scripts/check_consistency.py` before any packaging step; a stale module
or an edited manager resource refuses to package.

### Manager

```sh
cd manager
./gradlew :app:assembleRelease -PcsuSourceHash=<source hash>
```

Needs JDK 21 and Android SDK platform 37 + build-tools 37.0.0.
Release signing is supplied through the Gradle properties `KEYSTORE_FILE`,
`KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`; no keystore is committed.

## Provenance

```sh
python3 scripts/verify_lkm_provenance.py --root . --print-hash
python3 scripts/check_consistency.py
```

The source hash of tree state `1.0.30-test` (kernel version code 32740) is
`237901d900e176a9b6421d18e4b53dfa13b0b1a1672d34df816a470390ea54b7`.
Every module records it in `.modinfo` as `claudsu_source_hash`, the daemon reports it
through `CSU_IOCTL_GET_BUILD_INFO`, and the manager compares the running hash with the
bundled one to decide whether to offer a kernel update.

Provenance checks are a source-consistency gate. They are not proof that a module
loads on, or is safe for, any particular device build.

## Reporting security issues

See `SECURITY.md`.

## 中文简介

LumiSU 是基于 KernelSU 的 Android root 管理器：内核模块 + Rust 守护进程 + Kotlin 管理器。
本仓库只包含源码，预编译的内核模块、守护进程与 APK 均需本地构建。
内核侧防护由模块注册的 LSM 钩子实现；若目标内核镜像缺少这些钩子，设备仍可启动，
但对应防护会静默失效。构建前置、源码指纹与签名参数见上文英文部分。

## License

GPL-3.0. Upstream KernelSU is Copyright (C) tiann and contributors; this fork keeps
the upstream license, attribution files and required endpoint references.
