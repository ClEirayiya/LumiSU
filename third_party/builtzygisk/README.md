# ClaudSU built-in Zygisk

This directory vendors the source inputs and compatibility patch for the boot-owned
Zygisk engine embedded by csud. It is not an installable Zygisk module.

## Actual upstream

- Project: [HSSkyBoy/NyaZygisk](https://github.com/HSSkyBoy/NyaZygisk)
  (the former [Nk-Be URL](https://github.com/Nk-Be/NyaZygisk) redirects here).
- Stable release: [v2.7](https://github.com/HSSkyBoy/NyaZygisk/releases/tag/v2.7),
  versionCode 439, published 2026-12-06T16:25:39Z.
- Signed annotated tag: `6e52fbf1a5acaf7232dac89e8f2250b076ddefe8`.
- Source commit: `1bb0d7068eec94dd98433aae1c67f231788eb2b1`.
- Local build identity: `v2.7-1bb0d70-claudsu`.

The previous manifest mixed a SukiSU-Nova v3.0.0 label with a different v2.5
BuiltZygisk source snapshot (dfe0b4d). This update replaces the actual source and
both 64-bit native asset sets; it does not relabel old binaries. The official
release ZIP is a provenance reference, not the source of embedded binaries.

## Preserved ClaudSU contract

- Normal boot only, disabled by default, existing safe-mode/conflicting-provider
  checks and no live handover. Existing manager configuration protocol stays v1.
- Private binaries: `/data/adb/csu/builtin-zygisk/bin/zygisk-ptrace64` and
  `zygiskd64`.
- Runtime root: `/data/system/app_cache`; loader:
  `lib64/libandroid_runtime_ext.so`; daemon socket: `app64.sock`;
  monitor socket: `app_sync`; status file: `runtime_status`.
- ClaudSU root probing uses independent CSU driver magic and current Info
  layout, before legacy APatch/Magisk probes. Kernel UAPI 7..11, minimum kernel
  version 32738; late-load flag is rejected. No upstream KSU magic fallback.
- csud retains per-app unmount ownership. Anonymous mappings/custom module linker,
  property/unshare hooks and post-specialization trace cleanup remain disabled.
- Upstream resident init bridge, live control/stage CLI, arbitrary native
  service and hyos_spawner injection are not enabled. Boot ptrace monitoring and
  spawned Zygote injection remain the supported lifecycle.
- Existing `plt_engine=bytehook` / `lsplt` configuration is retained.

Upstream v2.7 brings updated module dispatch/PLT backends, rollback on partial
hook initialization, synchronous cached mount namespace acknowledgement, bounded
IPC and event-driven daemon configuration/module state. These are source-level
changes; target-device module injection still requires a normal-boot acceptance
run and is not implied by a successful build or host protocol tests.

See [BUILD.md](BUILD.md) for toolchain, rebuild, tests, provenance and limitations.
GPL-3.0 licensing and upstream attribution remain in [LICENSE](LICENSE) and the
unmodified source archive. Each submodule archive retains its own license.
