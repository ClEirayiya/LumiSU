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

## Scene and Off-state candidate

The `1.0.43-test` worktree fixes confirmed manager-side failures: orphaned seccomp listeners breaking ordinary background I/O, script-Off synchronization and old-request cancellation, and several `su` argument compatibility cases. These are reproducible host findings, not a claim that Scene has passed on a connected Android device. No default device-ID erasure was found.

This is a **source-only update**: the user requested stopping compilation and committing the repository. No matching 1.0.43 APK is published. A future build must recalculate the source fingerprint and rebuild its native components. See the [Scene investigation](<docs/SCENE_COMPATIBILITY.md>) and [local verification record](<E:/ClaudSU/build-1.0.43/VALIDATION.md>). The previous signed/stable artifacts remain untouched.

## Previous local compatibility candidate (1.0.42)

The `1.0.42-test` worktree adds a compatibility control under Settings. The default manager identity is LumiSU. Explicit compatibility saves the original configuration, disables the independent interception policies and zero-write budget, enables traditional `su`, and verifies kernel readback before reporting success. Restoration reapplies the saved configuration; failed recovery keeps the snapshot. Opening the panel makes no policy changes.

Selecting script review `off` affects only script review. Partition runtime consent and module/power policy are independent, and already supervised processes can retain their filter. Invalid or unreadable state is shown as unknown instead of defaulting to off. The off/default `su` fallback now skips history-directory initialization while keeping configuration/ownership/link validation. See `docs/SCRIPT_REVIEW.md` for details and boundaries. This local candidate requires its matching rebuilt LKM for the new read-only state query; device acceptance and remote publication are tracked separately.

Local candidate verification: **11172549 bytes**, SHA-256 `ee527e26ae50b6d330ee85c0ac8bf61c280897d134e33545a05446be351f1c28`, source fingerprint `96ea7bc5615ce4f0d93ba9603c72facd0c6e67ad794d5db52bd81d32c512f976`. [Local APK](<E:/ClaudSU/prebuilt/candidates/96ea7bc5615ce4f0d93ba9603c72facd0c6e67ad794d5db52bd81d32c512f976/ee527e26ae50b6d330ee85c0ac8bf61c280897d134e33545a05446be351f1c28/LumiSU_1.0.42-test_1000042-release.apk>) · [Validation report](<E:/ClaudSU/build-1.0.42/VALIDATION.md>). APK v2 signature, 16-KB alignment, 16 rebuilt LKM targets and 658 manager tests passed. Target-device acceptance is still pending; the stable 1.0.41 APK was not replaced.

## Building

The generated `*.ko`, `libcsud.so` and `csuinit` files are not committed and
must be built locally. Their directories also contain tracked metadata and
third-party assets. `releases/` contains the signed `1.0.41-test` APK and matching
release notes. This build adds a runtime behavior guard for commands started through
`su`, so partition protection no longer depends on script review. The `su` child
installs a seccomp user-notification filter just before `exec`; every block-device
open (read or write), destructive block ioctl, module load/unload and restart syscall
stops in the kernel and is decided by the `su` supervisor. The card and the tiers are
the same partition guard as before, now with an explicit read/write operation. When
seccomp user notification is unavailable (old kernel or non-root caller), the guard
falls back to classifying the command line only.
Script review keeps its selectable strategies (kernel execution gate, csud broker,
manager panels and configurable AI protocols). The gate is off by default (settings
schema 2, `strategy` = `off`); legacy configs without `strategy` derive it from
`enabled`/`auto_allow_safe` (`enabled=false` → `off`, `enabled=true` with
`auto_allow_safe=false` → `strict`, other `enabled=true` → `smart`), and legacy
configs without schema 2 migrate to `off` in memory. The strategies are `off` (no
recording or prompt), `observe` (record covered executions and let them run without
prompting; explicit source-deny policies still apply), `smart` (record and let every
script run; partition behavior is handled by the runtime guard) and `strict` (prompt
for every covered execution, no temporary-grant reuse). Only root-involving
executions (effective uid 0) are held; ordinary app scripts and `dex`/interpreter
launches are never gated. Manager processes are protected: the kernel skips any execution whose source appid
is the manager (`is_uid_manager`), the broker records manager-origin requests as
`manager_protected_handoff_unconfirmed` before any source-deny policy, the consent
guard lets manager ancestors through, and the behavior guard does not supervise
`su` started by the manager. The root-authorization whitelist exempts
system-installed apps (`allow_system`, default on; detected from the `@system` or
`@product` marker at the end of a `/data/system/packages.list` line) and appids in
`allowlist` (toggled per app in root authorization → app authorization): exempt
runs are still recorded as `whitelist_bypass_handoff_unconfirmed`, and explicit
source-deny policies still apply. A non-`off` strategy starts a
detached broker and waits for kernel registration.
Opening the security center never starts the broker, and broker exit or termination
clears the kernel gate and cancels pending requests so a dead broker cannot leave a
permanent shell/exec denial. While the gate is enabled, the kernel also lets an
invocation proceed unjudged when the broker is not live or the pending queue is full
(degraded mode; the manager keeps reporting `broker_online=0`). Origin tracking limits
degrade coverage without failing native clone/fork/vfork. Strict still requires explicit consent for every
covered execution; `smart` and `observe` never block a script. The exec guard defers
paths whose open fails with
`ENOENT`/`ENOTDIR`/`ENAMETOOLONG`/`ELOOP` to the remaining exec hooks and the original
syscall, so the virtual `sucompat` path `/system/bin/su` (intentionally absent) is no
longer queued as an unknown script that blocked root apps and Manager. Other open
failures stay fail-closed. The script-review card and the block-guard consent card
now launch the Manager with flags the platform accepts (`-f 0x10200000`,
`NEW_TASK | RESET_TASK_IF_NEEDED`): the old script-review `--activity-new-task` was
rejected by `Intent.parseCommandArgs` with `Unknown option`, so the card never
opened and requests hit the 90-second timeout. Both launchers now capture the
output and exit status of `cmd`/`am`, log a refused start with its reason, and fall
back to `am start` when `cmd` is unavailable or refuses.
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

The `1.0.41-test` build (manager version code 1000041, kernel version code 32751)
was built from `84542913e17a41b66ddb2b3ed6a95ee254735775350d9f1198cf664de5294e24`.
The signed APK is 11,139,925 bytes with SHA-256
`99c7b2914bb6a5c4ba14c4c85536d26ceba6f695216df8a38d0839e5c9d33748`.
All 16 KMI/architecture combinations, both csuinit loaders and both native daemon variants were rebuilt.
Local verification passed 623 manager tests (93 suites) and 51 Rust authorization fixtures,
plus 12 analyzer fixtures. `cargo fmt --all -- --check` and Android
cargo check passed; full-tree Clippy still reports 178 existing deny-level lints in
untouched code and is not claimed to pass. Target-device installation, kernel loading
and end-to-end verification are not yet verified for this build.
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
内核模块、守护进程需本地构建；`releases/` 提供 1.0.41 签名 APK 与对应说明，包含脚本执行前审查的可选策略（关闭 / 仅记录 / 智能 / 严格，默认关闭，非关闭策略才启动独立 broker，broker 退出自动解除内核门禁，克隆追踪失败不阻断 fork）、策略选择面板与旧配置兼容推导、修复脚本审查与分区写确认弹窗因非法启动参数而永不显示的问题（改用 `-f 0x10200000`、捕获并记录启动失败原因、`am` 回退），以及此前 sucompat 虚拟 `/system/bin/su` 不再被当作未知脚本误拦、Zygisk v2.7 socket/启动策略匹配修复。
脚本审查只拦截有效 uid 为 0 的涉 root 脚本执行，普通应用脚本与 dex/解释器启动不再进入审查；管理器自身全部进程受保护——内核按管理器 appid 直接放行（不进入等待队列），csud 记为 `manager_protected_handoff_unconfirmed` 且先于显式来源拒绝策略，行为守卫与分区确认也不拦管理器进程；系统安装应用（`allow_system` 默认开启，按 `/data/system/packages.list` 行末 `@system`/`@product` 标记判定）以及在「Root 授权 → 应用授权」中打开脚本审查白名单的第三方应用直接放行（记为 `whitelist_bypass_handoff_unconfirmed`，显式来源拒绝策略仍优先）。
本次构建的真机安装与端到端验收尚未记录；仅推送仓库，不自动创建标签或 GitHub Release。
内核侧防护由模块注册的 LSM 钩子实现；若目标内核镜像缺少这些钩子，设备仍可启动，
但对应防护会静默失效。构建前置、源码指纹与签名参数见上文英文部分。

## Contributors

- 咿呀 ([@ClEirayiya](https://github.com/ClEirayiya))
- 羽濑川伊穗 ([@yulaichuanyisui](https://github.com/yulaichuanyisui))
## License

GPL-3.0. Upstream KernelSU is Copyright (C) tiann and contributors; this fork keeps
the upstream license, attribution files and required endpoint references.
