# Built-in Zygisk build and acceptance

## Inputs and identity

The only current source is NyaZygisk v2.7, commit
`1bb0d7068eec94dd98433aae1c67f231788eb2b1`, signed annotated tag
`6e52fbf1a5acaf7232dac89e8f2250b076ddefe8`. Check the official
[release](https://github.com/HSSkyBoy/NyaZygisk/releases/tag/v2.7),
[tag API](https://api.github.com/repos/HSSkyBoy/NyaZygisk/git/tags/6e52fbf1a5acaf7232dac89e8f2250b076ddefe8),
and [submodule tree](https://api.github.com/repos/HSSkyBoy/NyaZygisk/git/trees/1bb0d7068eec94dd98433aae1c67f231788eb2b1?recursive=1).
`manifest.json` records every current input hash, submodule commit, patch hash,
actual build version and all six embedded asset hashes. The embedded metadata
copy is identical. The old BuiltZygisk-source/bhook-025976e/lsplt-2cfb537 archives
are retained only as historical baseline inputs; rebuild.sh never consumes them.

## Recorded toolchain

- Linux x86_64 / WSL Ubuntu 24.04; Android NDK r27c 27.2.12479018, Clang 18.0.3.
- CMake 3.28.3, Ninja 1.11.1, C++23, static libc++ (no shared libc++ dependency).
- rustc/cargo 1.100.0; API29 arm64-v8a and x86_64 targets.
- Rust release: opt-level z, LTO, one codegen unit, panic abort, stripped/no debug.
  This uses stable prebuilt std, not upstream nightly build-std immediate-abort.
- All 64-bit artifacts link with max-page-size=16384. verify.py checks every
  PT_LOAD alignment and offset congruence, ELF64 machine type and version bytes.
- Rustix is the exact ad62ff04 source archive under a local path instead of a
  floating Git branch. Registry sources are locked by Cargo.lock and checksums;
  an empty Cargo cache still requires crates.io/network access. No registry
  configuration or repository workspace Cargo files are changed by this build.

## Rebuild outside the repository

Use a fresh directory. The script rejects directories under the checkout and
existing build destinations. Install Rust Android std targets, CMake, Ninja,
Git, Python 3.12+, and NDK r27c first. No Gradle or root workspace cargo is run.

```sh
export ANDROID_NDK_HOME=/root/build/android-ndk-r27c
export BUILD_DIR=/root/build/claudsu-zygisk-rebuild-v27
bash third_party/builtzygisk/rebuild.sh
```

Output is `$BUILD_DIR/output/{arm64-v8a,x86_64}/` with exactly
`libandroid_runtime_ext.so`, `zygisk-ptrace64` and `zygiskd64`.
The script verifies output against the recorded embedded hashes.
Byte-for-byte reproducibility across different NDK/Rust versions is not claimed.

## Independent validation

```sh
python3 third_party/builtzygisk/verify.py --check-patch
export PATCHED_SOURCE=$BUILD_DIR/source
export TEST_DIR=/root/build/claudsu-zygisk-contract-tests-v27
bash third_party/builtzygisk/compatibility-tests.sh
```

The standalone protocol tests compile the unchanged builtin_zygisk_protocol.rs,
not the repository Cargo workspace. Six tests cover request/config encoding,
reserved bits, user-scoped manager identity, read-only detail operations and
desired-enabled versus observed-running. Two root-backend tests cover Info
(16 bytes), UID query (8 bytes), independent driver magic, UAPI7..11, old version
and late-load rejection. The clean-source test expands official inputs and all
submodules, then applies the complete single patch and checks current CSU magic
and UAPI definitions against uapi/supercall.h.

Both native asset sets were rebuilt from source successfully. Independent
Android-target check and clippy exit 0; seven style warnings remain (redundant
serde_json import, manual ok/map_or/contains, open-options, double-ended last,
and a documentation gap where the disabled unmount takeover was removed).
These warnings are not represented as a warning-free clippy result. The csud
cargo-ndk check/clippy/fmt, manager packaging, KMI matrix and APK extraction are
owned by the integrating lead and are separate acceptance layers.

## Runtime acceptance still required

No engine was deployed or attached to a live process by this upgrade task.
Normal-boot device validation must check manager on/off/LSPlt persistence,
safe-mode/conflicting provider behavior, runtime hashes/status and actual
Zygote/system_server/app module callbacks. Test both 4KB and physical 16KB page
devices; ELF alignment alone is not an end-to-end 16KB compatibility claim.
The adaptation intentionally does not enable upstream init bridge, arbitrary
native services, hyos_spawner, live rearm/handover, anonymous mappings, custom
linker or per-app unmount takeover. Only two 64-bit ABIs are packaged.

## Rollback

Before integrating, save the task-only diff. Restore the task-owned paths from
the baseline and rebuild the integrating daemon/APK. Never overwrite mapped
engine executables on a running device; the existing csud boot-only deployment
path must own installation of a previous bundle on the next normal boot.

```sh
git diff --binary -- third_party/builtzygisk userspace/csud/bin/aarch64/builtin-zygisk userspace/csud/bin/x86_64/builtin-zygisk userspace/csud/bin/builtin-zygisk userspace/csud/src/builtin_zygisk.rs > /tmp/zygisk-v27.patch
# Apply rollback only before/through the integrating build owner:
git restore --source=30b6ded -- third_party/builtzygisk userspace/csud/bin/aarch64/builtin-zygisk userspace/csud/bin/x86_64/builtin-zygisk userspace/csud/bin/builtin-zygisk userspace/csud/src/builtin_zygisk.rs
```
