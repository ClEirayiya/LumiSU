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
| `manager/` | Kotlin + Jetpack Compose manager app with three skins (Material, Miuix, COUI) |
| `scripts/` | Provenance, consistency and packaging checks, plus the per-KMI build drivers |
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

The generated `*.ko`, `libcsud.so` and `csuinit` files are not committed and
must be built locally. Their directories also contain tracked metadata and
third-party assets. `releases/` contains the signed `1.0.36-test` APK and matching
release notes. This build adds the pre-execution script review stack (kernel
execution gate, csud broker, manager panels and configurable AI protocols) and
reconciles an inactive script gate with the broker on refresh. Device-side
end-to-end validation of the script gate has not been recorded. Updating the
repository does not create a GitHub Release.

### Kernel module

Requires an Android NDK (r29 or newer, LLVM) and the matching GKI kernel sources.
The trees are expected at `~/gki-<kmi>` for arm64 (`android15-6.6` lives at
`~/gki-common`) and at `~/gki-<kmi>-x86_64` for x86_64, each already prepared with
`gki_defconfig` + `modules_prepare`. Override the repository root with `CSU_REPO`
and the scratch directory with `CSU_WORK` if your layout differs.

```sh
JOBS=8 ./scripts/build-one-kmi.sh android15-6.6      # aarch64
JOBS=8 ./scripts/build-one-kmi-x86.sh android15-6.6  # x86_64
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

The `1.0.36-test` build (manager version code 1000036, kernel version code 32746)
was built from `336a63bd19dbcaeb303be1e572abfd2cc0f5548a56d4483ba3f2dcee4a5e8abc`.
The signed APK is 11,110,969 bytes with SHA-256
`e2b3a704bd37d2cdd0962052b3aa869cdb5fe826753b2b7861df1be66a182b4e`.
All 16 KMI/architecture combinations, both csuinit loaders and both native daemon variants were rebuilt.
Local verification passed 618 manager tests (93 suites), 30 Rust authorization fixtures,
12 analyzer fixtures and 18 block-guard tests. `cargo fmt --all -- --check` and Android
cargo check passed; full-tree Clippy still reports 151 existing deny-level lints and is
not claimed to pass. Script-gate device installation and end-to-end interception are not yet verified.
The earlier `1.0.34-test` candidate remains superseded after its Zygisk failure report.
Every module records its source hash in `.modinfo` as `claudsu_source_hash`, the daemon reports it
through `CSU_IOCTL_GET_BUILD_INFO`, and the manager compares the running hash with the
bundled one to decide whether to offer a kernel update.

Provenance checks are a source-consistency gate. They are not proof that a module
loads on, or is safe for, any particular device build.

## Update feed

The manager app asks GitHub for the newest release of this repository. Nothing has
to be hosted elsewhere: `claudsu-build.json` names the repository
(`update_api_github`), and the app reads
`https://api.github.com/repos/<owner>/<repo>/releases/latest`, which is public and
needs no token.

The feed is a **normal (non-prerelease) release** whose tag carries the version —
`v1.0.32-test` means version code `1000032`. The release **body** carries the
machine-readable facts GitHub's API has no fields for, one per line:

```
version_code: 1000032
sha256: <sha256 of the APK asset>
size: <size of the APK asset in bytes>
```

`mandatory: 1` may be added to force the update. The APK must be attached as a
release asset: only `https://github.com/<owner>/<repo>/releases/download/<tag>/<file>`
is accepted as a download URL by the app's allow-list. See `docs/RELEASE.md` for the
checklist.

## Reporting security issues

See `SECURITY.md`.

## 中文简介

LumiSU 是基于 KernelSU 的 Android root 管理器：内核模块 + Rust 守护进程 + Kotlin 管理器。
内核模块、守护进程需本地构建；`releases/` 提供 1.0.36 签名 APK 与对应说明，包含脚本执行前审查（内核门禁、csud broker、管理器面板与可配置 AI 协议）及 Zygisk v2.7 socket/启动策略匹配修复。
脚本门禁尚未记录真机安装与端到端拦截验收；仅推送仓库，不自动创建标签或 GitHub Release。
内核侧防护由模块注册的 LSM 钩子实现；若目标内核镜像缺少这些钩子，设备仍可启动，
但对应防护会静默失效。构建前置、源码指纹与签名参数见上文英文部分。

## Contributors

- 咿呀 ([@ClEirayiya](https://github.com/ClEirayiya))
- 羽濑川伊穗 ([@yulaichuanyisui](https://github.com/yulaichuanyisui))
## License

GPL-3.0. Upstream KernelSU is Copyright (C) tiann and contributors; this fork keeps
the upstream license, attribution files and required endpoint references.
