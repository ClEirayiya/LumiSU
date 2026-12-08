# ClaudSU customization record

This tree is a customized fork of the upstream KernelSU `main` source snapshot.
The upstream snapshot used for this work is:

- Repository: `https://github.com/tiann/KernelSU.git`
- Commit: `64833c005eca6a8dc3d73ec2d37d84c37e0d9ad2`
- Application package: `me.weishu.claudsu`
- Application label: `ClaudSU`

## Applied changes

1. Added the supplied artwork as the application identity resource. The original
   attachment is retained at `branding/claudsu-original.png`; Android density
   resources, splash resources, the about screen, module shortcut fallback and
   website assets use the same artwork.
2. Renamed the application namespace, JNI library, AIDL interface names, manager
   paths, userspace daemon paths and kernel/userspace symbols from the old
   product naming to `ClaudSU`/`csu`.
3. Added a shared Claude-inspired design system: paper/ink/terracotta semantic
   colors, editorial serif headings, sans-serif reading text, restrained borders
   and larger rounded surfaces.
4. Added `ClaudMotion`: bounded entrance and press feedback, one timing grammar,
   animator-scale accessibility support, and non-overshooting navigation settling.
5. Disabled the default manager update check for the renamed fork so the fork does
   not silently treat upstream APKs as compatible in-place updates.
6. Kept upstream license and attribution files intact. External upstream URLs are
   retained where they are required as actual service/repository endpoints.
7. Added a built-in **temporary root** feature ("安装中心 → 临时 Root") that uses the
   third-party **kmroot 0.9.4** fast engines (`libkmfast.so` / `libkmfast61.so` /
   `libkm612n.so`, CVE-2026-98260 k_itimer UAF) to obtain `uid=0` and invoke
   ClaudSU `csud late-load` in one tap. The temporary-root path was verified end-to-end
   on a real device; exact `claudsu.ko` takeover still requires a matching OEM LKM.
   This replaces an earlier month-rain `libcve98260.so` integration (removed). The
   engines are prebuilt third-party binaries with no source; see
   `docs/kmroot-PROVENANCE.md` for provenance, hashes and redistribution caveats.
   Feature docs: `TEMP-ROOT.md`, `MONTH-RAIN-ROUTE.md`, `HANDOFF.md`; the authoritative
   kmroot call contract is vendored at `third_party/kmroot-reference/trrun.sh`.

## Verification

The following checks passed in the supplied workstation:

```text
./manager/gradlew :app:compileDebugKotlin --offline --console=plain
BUILD SUCCESSFUL

git diff --check -- manager/app/src/main/java manager/app/src/main/res \
  manager/app/src/main/cpp manager/app/build.gradle.kts manager/settings.gradle.kts \
  Cargo.toml userspace/csud userspace/csuinit
exit 0
```

A full APK build was attempted. It is not marked as successful because this
ARM64 workstation contains x86-64-only NDK host tools and an Android 37 platform
resource table that the available ARM64 AAPT2 cannot parse. The exact logs are in
`verification/gradle-assemble-debug-*.log`. The source/Kotlin result above is
independent and passed.

For a normal x86-64 Android build host, prepare the required `csud` JNI binary as
specified by `AGENTS.md`, then run:

```bash
cd manager
./gradlew clean assembleRelease
```
