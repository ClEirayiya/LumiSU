# ClaudSU 交接说明（开发者入口）

最后更新：2026-12-12。本包是源码 + 完整文档，供另一位开发者接手。
**先读这一份，再按文档地图深入。**

## 1. 这是什么

ClaudSU 是 fork 自 KernelSU 的 Android root 管理器（包名 `me.weishu.claudsu`，标签 LumiSU / ClaudSU），
含内核模块、Rust 用户态守护、Kotlin/Compose 管理器。fork 基线与既有改动见 `CLAUDSU_CUSTOMIZATIONS.md`，
通用开发约定见 `AGENTS.md`。

管理器 UI 目前有三套皮肤：Material（默认）、Miuix、COUI（`io.github.suqi8.coui`）。
COUI 是完整皮肤，各页的 Material 实现内部按 `LocalUiSkin` 分支切到 COUI 组件；
`LumiSUTheme` 自己安装 `LocalUiSkin`，因此所有页面（含 preview / 渲染测试）拿到的皮肤与传入参数一致。

## 2. 当前状态

- 验证设备：OnePlus PLC110 / 一加 Ace 5 至尊版，Android 17（SDK 37），
  内核 `6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k`，**4KB 页**。
- 内核模块：`userspace/csud/bin/<arch>/` 下按 KMI 分目录，源与 `claudsu-build.json` 的 `kmis` 一一对应。
  每个 `.ko` 的 `.modinfo` 带 `claudsu_source_hash`，必须等于 `scripts/verify_lkm_provenance.py --print-hash` 的当前值。
- 本机已有用户自己的 ace5u 上游 `kernelsu`；ClaudSU 自己的模块名是 `claudsu`，应用只统计 `^claudsu `。
- 管理器单元测试：`:app:testDebugUnitTest` 共 68 个 suite / 439 个用例（含 Paparazzi 几何审计与 Robolectric 交互测试）。

## 3. 快速构建

前提：x86-64 主机，JDK 21，Android SDK（compileSdk 37 / build-tools 37.0.0），
`jniLibs/arm64-v8a/libcsud.so` 与 `userspace/csud/bin` 的模块已就位（本包已含）。

```powershell
$env:JAVA_HOME='C:\Program Files\Microsoft\jdk-21.0.9.10-hotspot'   # 按本机实际 JDK 调整
$env:ANDROID_HOME='C:\Users\User\AppData\Local\Android\Sdk'      # 按本机实际 SDK 调整
cd manager        # settings.gradle.kts 在 manager/，不在上一级
.\gradlew.bat --offline '-PcsuSkipProvenance' ':app:assembleDebug'
```

`-PcsuSkipProvenance` 跳过 `verifyClaudSuLkm`（内嵌 `libcsud.so` 未做 provenance 校验，不影响功能）。
产物目录：`manager/app/build/outputs/apk/debug/`，文件名由 `base { archivesName }` 决定，
格式 `<name>_<versionName>_<managerVersionCode>-debug.apk`（当前 `LumiSU_1.0.31-test_1000031-debug.apk`）。
Release 出包：本机没有 Windows Rust 工具链，`E:\ClaudSU\build-apk.ps1` 的 `cargo` 路径不存在；实际可用的路线是
在 WSL（Ubuntu-24.04，NDK `/root/build/android-ndk-r27c`）里用 `E:\ClaudSU\tools\_wsl_build_csuinit*.sh` /
`_wsl_build_csud*.sh` 编出 **csuinit → 16 个 LKM → libcsud.so**（顺序不能反，`csud/build.rs` 会拒绝陈旧 csuinit），
再把 .so 写回 `manager/app/src/main/jniLibs/<arch>/libcsud.so` 并更新 sidecar，最后在 Windows 侧执行
`gradlew.bat :app:assembleRelease -PKEYSTORE_FILE=... -PcsuSourceHash=<指纹>`。注意 PATH 必须含 `C:\msys64\mingw64\bin`。
WSL 构建脚本里的 `RUSTFLAGS` 必须带 `-C link-arg=-Wl,-z,max-page-size=16384`（NDK r27c 默认 4 KB，16 KB 页设备会拒绝加载）。

`userspace/csud/bin` 的资源由 `rust-embed` 以 zstd 嵌入（`assets.rs` 的四个 `RustEmbed` 都写了 `#[compression = "zstd"]`）。
压缩级别来自 `third_party/include-flate-compress`（vendored 的 0.3.4，只把 level 0 改成 19，经工作区 `[patch.crates-io]` 接入）——
不要删除这个目录，否则 Cargo 会退回 crates.io 版本，`libcsud.so` 会重新变大。

## 4. 文档地图

| 文档 | 内容 |
|---|---|
| `CLAUDSU_CUSTOMIZATIONS.md` | fork 基线（KernelSU commit `64833c0…`）与全部既有改动 |
| `AGENTS.md` | 通用开发约定、组件工作流、构建前提 |
| `docs/README*.md` | 多语种项目说明（上游模板） |
| `BUILD.md`（仓库树外） | 证书 / provenance 契约与构建常见问题 |

## 5. 已知问题（非阻塞）

- **ClaudSU 模块判定**：应用只统计 `/proc/modules` 中的 `^claudsu `；已有 `claudsu` 显示「本次开机此前已载入」，增量 `+1` 才显示管理器可接管 root。上游 `kernelsu`（如 ace5u）不会被当作 ClaudSU。
- **16KB 页设备**：随包的 `claudsu.ko` 按目标 KMI 编译，16KB 页设备需要对应页大小的构建产物；管理器侧 csuinit 已按 `max-page-size=16384` 链接。

## 6. 许可注意

KernelSU 部分为 GPL-2.0，署名与许可文件保持 intact。
`third_party/builtzygisk` 的许可与出处见该目录下的 `LICENSE` 与 `README.md`。
