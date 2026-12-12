# ClaudSU customization record

This tree is a customized fork of the upstream KernelSU `main` source snapshot.
The upstream snapshot used for this work is:

- Repository: `https://github.com/tiann/KernelSU.git`
- Commit: `64833c005eca6a8dc3d73ec2d37d84c37e0d9ad2`
- Application package: `me.weishu.claudsu`
- Application label: `LumiSU`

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
5. Added the COUI skin (`io.github.suqi8.coui`) as a complete third renderer
   alongside Material and Miuix. `LumiSUTheme` installs `LocalUiSkin` itself, so
   every page, preview and render test resolves the skin it was given; page bodies
   branch on `LocalUiSkin.current` and share one `Expressive*` bridge.
6. Vendored `include-flate-compress` 0.3.4 under `third_party/` with one edit: the
   zstd encoder now runs at level 19 instead of level 0. `rust-embed` embeds the
   `userspace/csud/bin` payload with `#[compression = "zstd"]`, which shrinks the
   packaged `libcsud.so` by roughly 1.5 MB per architecture.
7. Removed the temporary-root leftovers: the `rikka.shizuku` provider entry in
   `AndroidManifest.xml`, both Shizuku dependencies, and the resource tables of two
   dead transitive jars (the duplicate `.proto` copies from protobuf-javalite and the
   Metaphone tables from commons-codec) are excluded from packaging.
8. Kept upstream license and attribution files intact. External upstream URLs are
   retained where they are required as actual service/repository endpoints.

## Verification

The following checks pass in this workstation:

```text
./manager/gradlew :app:compileDebugKotlin --offline --console=plain
BUILD SUCCESSFUL

./manager/gradlew :app:testDebugUnitTest --offline --console=plain
BUILD SUCCESSFUL (70 suites, 446 tests, 0 failures)

./manager/gradlew :app:assembleDebug --offline --console=plain
BUILD SUCCESSFUL
```

For a normal x86-64 Android build host, prepare the required `csud` JNI binary as
specified by `AGENTS.md`, then run:

```bash
cd manager
./gradlew clean assembleRelease
```
