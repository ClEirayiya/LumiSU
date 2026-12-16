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
execution gate, csud broker, manager panels and configurable AI protocols). The
gate is disabled by default (settings schema 2); legacy enabled configs migrate
to disabled in memory. Explicit enablement starts a detached broker and waits
for kernel registration. Opening the security center never starts the broker, and
broker exit or termination clears the kernel gate and cancels pending requests so
a dead broker cannot leave a permanent shell/exec denial. While the gate is enabled,
the kernel also lets an invocation proceed unjudged when the broker is not live or the
pending queue is full (degraded mode; the manager keeps reporting `broker_online=0`).
Origin tracking limits degrade coverage without failing native clone/fork/vfork.
A complete report whose risk is `safe` or `low` is auto-approved without a prompt by
default (`auto_allow_safe`); incomplete reports and `medium`/`high`/`critical`/`unknown`
still require explicit consent. The exec guard defers paths whose open fails with
`ENOENT`/`ENOTDIR`/`ENAMETOOLONG`/`ELOOP` to the remaining exec hooks and the original
syscall, so the virtual `sucompat` path `/system/bin/su` (intentionally absent) is no
longer queued as an unknown script that blocked root apps and Manager. Other open
failures stay fail-closed.
Device-side end-to-end validation of this fix has not been recorded. Updating the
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
was built from `4327a8449e4e7d8a6fb234c9cfa1a0d3af02d614ef5b71feaea0f93c1d270025`.
The signed APK is 11,112,465 bytes with SHA-256
`7ed1fbf02a832e3b5d14482a3ab32f37997b4378f311f690fa6b674b240b4130`.
All 16 KMI/architecture combinations, both csuinit loaders and both native daemon variants were rebuilt.
Local verification passed 618 manager tests (93 suites), 34 Rust authorization fixtures,
12 analyzer fixtures and 18 block-guard tests. `cargo fmt --all -- --check` and Android
cargo check passed; full-tree Clippy still reports 149 existing deny-level lints in
untouched code and is not claimed to pass. Target-device installation, kernel loading
and end-to-end Zygisk/script-gate verification are not yet verified for this fix.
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
内核模块、守护进程需本地构建；`releases/` 提供 1.0.36 签名 APK 与对应说明，包含脚本执行前审查（默认关闭，显式开启才启动独立 broker，broker 退出自动解除内核门禁，克隆追踪失败不阻断 fork）、sucompat 虚拟 `/system/bin/su` 不再被当作未知脚本误拦的修复，以及 Zygisk v2.7 socket/启动策略匹配修复。
本次修复后的真机安装与端到端验收尚未记录；仅推送仓库，不自动创建标签或 GitHub Release。
内核侧防护由模块注册的 LSM 钩子实现；若目标内核镜像缺少这些钩子，设备仍可启动，
但对应防护会静默失效。构建前置、源码指纹与签名参数见上文英文部分。

## Contributors

- 咿呀 ([@ClEirayiya](https://github.com/ClEirayiya))
- 羽濑川伊穗 ([@yulaichuanyisui](https://github.com/yulaichuanyisui))
## License

GPL-3.0. Upstream KernelSU is Copyright (C) tiann and contributors; this fork keeps
the upstream license, attribution files and required endpoint references.
