# Validation record: v2.7-1bb0d70-claudsu

Validated on 2026-12-14 in Windows + WSL Ubuntu 24.04. No target-device
engine deployment or Zygote attach was performed.

| Layer | Actual result |
| --- | --- |
| Official stable release/tag | v2.7 / 439; signed tag points to 1bb0d7068eec94dd98433aae1c67f231788eb2b1 |
| Independent source build | arm64-v8a and x86_64 CMake + Cargo release completed, exit 0 |
| Source input SHA256 | all 8 current inputs match manifest |
| Patch reconstruction | fresh official source + 5 pinned submodules; git apply --check and apply completed |
| ClaudSU root wire contract | driver magic matches uapi/supercall.h; UAPI maximum 11 |
| Embedded assets | all 6 exact file SHA256 values match manifest; actual ELF machine type checked |
| 16KB ELF | every PT_LOAD p_align=0x4000, offset/vaddr congruent modulo 16384 |
| Actual version bytes | v2.7-1bb0d70-claudsu present in every artifact |
| External manager protocol | unchanged file hash; 6 standalone tests passed, exit 0 |
| Root backend contract | 2 standalone tests passed, exit 0 |
| Upstream Android-target checks | cargo check and clippy for aarch64-linux-android and x86_64-linux-android exit 0 |
| Lint qualification | 7 clippy warnings remain; not warning-free; see BUILD.md |
| Scripts | bash -n rebuild.sh compatibility-tests.sh completed |
| csud/Manager/KMI/APK | integrating lead owns this separate validation layer |
| Normal boot/module callbacks/physical16KB | not performed in this task |

Repeat static/source reconstruction and asset checks:

```sh
python3 third_party/builtzygisk/verify.py --check-patch
```

Actual independent build workspace (outside checkout):
`/root/build/claudsu-zygisk-task3-20261214`. Native output is in its `output/`.
Windows evidence staging:
`E:/ClaudSU/build-zygisk-task3-20261214/`.
`build-final.log.utf8` records BUILT arm64-v8a, BUILT x86_64 and BUILD_COMPLETE;
`host-tests.log.utf8` records 6 + 2 tests passed; `rust-checks.log` records
both Android target checks/clippy and root backend rustfmt check.

Upstream code retains its C++ dependency warnings (builtin __FILE__ redefinition
and YukiPLT aligned_storage deprecation). Repository git diff --check reports
single-space blank context lines inside the unified claudsu.patch; these are
patch syntax, not executable source whitespace. Non-patch task source checks
are separate from this known patch-file diagnostic.
