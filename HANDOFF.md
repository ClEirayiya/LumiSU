# ClaudSU 交接说明（开发者入口）

最后更新：2026-11-20。本包是源码 + 完整文档，供另一位开发者接手。
**先读这一份，再按文档地图深入。**

## 1. 这是什么

ClaudSU 是 fork 自 KernelSU 的 Android root 管理器（包名 `me.weishu.claudsu`，标签 ClaudSU），
含内核模块、Rust 用户态守护、Kotlin/Compose 管理器。fork 基线与既有改动见 `CLAUDSU_CUSTOMIZATIONS.md`，
通用开发约定见 `AGENTS.md`。

**本轮新增的核心特性是「临时 Root」**：管理器「安装中心 → 临时 Root」页，一次点击经
**kmroot 0.9.4 快速引擎**（CVE-2026-98260，k_itimer UAF）拿到 `uid=0` 全能力并调用
ClaudSU `csud late-load`，把 ClaudSU 模块装进运行中的内核。临时 root 夺取已在真机端到端验证成功；
ClaudSU 模块接管仍需与设备 release 匹配的 `claudsu.ko`（见下）。

## 2. 当前状态（已验证）

- 验证设备：OnePlus PLC110 / 一加 Ace 5 至尊版，Android 17（SDK 37），
  内核 `6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k`，**4KB 页**。
- 结果：`prof_13.txt` 精确匹配 → `kmfast fake` 自校准 `slide=0x1404c00000` →
  `child report uid=0 euid=0 … resuid=0/0/0`、`CapEff=000001ffffffffff` →
  包内 `libcsud.so` `late-load rc=0` → 持页停车 → 应用脱管 + 写 boot_id 守卫。
- 本机已有用户自己的 ace5u 上游 `kernelsu`；ClaudSU 自己的模块名是 `claudsu`，应用只统计 `^claudsu `。
  但随包 `android15-6.6_claudsu.ko` 的 vermagic 为 `6.6.111-4k-ge148935a1d48-dirty`，与设备
  `6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k` 不匹配；当前真机证据确认的是临时 root 与 csud late-load 调用链，精确 ClaudSU 模块接管待匹配 LKM。
- 此前交付 APK：`ClaudSU-3.6.0-temproot-kmroot.apk`，
  sha256 `61AAD4FE9924E966AE7B1611C51CA5B600A99E40AB7830FAE96A05733F727DBD`（45,950,530 B）；
  该 hash 对应的是旧的通用 `libksud.so` late-load 版本，不代表当前 `libcsud.so`/ClaudSU 命名清理后的源码。当前源码改动需重新 assemble 后生成新 hash。

## 3. 快速构建

前提：x86-64 主机；`jniLibs/arm64-v8a/libcsud.so` 与其内嵌 KMI 模块已就位（本包已含）。
通用前提（`csud` JNI 准备等）见 `AGENTS.md`。

```powershell
$env:JAVA_HOME='C:\Program Files\Microsoft\jdk-21.0.9.10-hotspot'   # 按本机实际 JDK 调整
$env:ANDROID_HOME='C:\Users\User\AppData\Local\Android\Sdk'         # 按本机实际 SDK 调整
cd manager        # settings.gradle.kts 在 manager/，不在上一级
& 'D:\gradle-9.6.1\bin\gradle.bat' --no-daemon '-PcsuSkipProvenance' ':app:assembleDebug'
```

`-PcsuSkipProvenance` 跳过 `verifyClaudSuLkm`（内嵌 `libcsud.so` 未做 provenance 校验，不影响功能）。
产物：`manager/app/build/outputs/apk/debug/ClaudSU_3.6.0-builtin-zygisk.1_32738-debug.apk`。
Linux/macOS 用 `./gradlew` 等价命令。

## 4. 文档地图

| 文档 | 内容 |
|---|---|
| `TEMP-ROOT.md` | **临时 Root 权威文档**：链是什么、真机验证、引擎分派契约、档案、持页守卫与 panic 机理、应用侧实现、Shizuku 前提、已知问题、构建 |
| `MONTH-RAIN-ROUTE.md` | 选型经过：月虹 ghostlock（CVE-2026-43499，本机已修不可用）vs cve98260；libextract 从 boot.img 恢复 kallsyms；anchor 推导法；**最终选 kmroot 的原因** |
| `docs/kmroot-PROVENANCE.md` | kmroot 引擎/档案出处、内嵌文件 SHA-256、调用契约、档案格式、**许可/redistribution 注意**、如何为新构建产档案 |
| `CLAUDSU_CUSTOMIZATIONS.md` | fork 基线（KernelSU commit `64833c0…`）与既有改动 + 临时 Root 项 |
| `AGENTS.md` | 通用开发约定、组件工作流、构建前提 |
| `third_party/kmroot-reference/trrun.sh` | kmroot 设备端主流程（权威调用契约参考，应用不执行它） |

## 5. 临时 Root 代码地图

`manager/app/src/main/java/me/weishu/claudsu/ui/temproot/`：

- `WorkspaceTempRoot.kt`（当前源码）：页面与一次性 `fake` 流程编排、按钮门禁、ClaudSU `^claudsu ` 模块增量判定。
- `TempRootEngine.kt`（314 行）：Shizuku `newProcess` 执行、`run()` 脱管/独立轮询超时/NPE 防护、
  `engineFor(release)` 分派、boot_id 持页守卫（`alreadySprayed`/`markSprayed`）。
- `TempRootProfiles.kt`（189 行）：扁平档案解析、精确匹配门禁、SHA-256 stamp 解包、原文部署。
- `TempRootScreen.kt`（38 行）：导航入口。

构建输入：`jniLibs/arm64-v8a/{libkmfast,libkmfast61,libkm612n,libksud,libcsud}.so`；临时 Root 的 `KMENGINE_KSUD` 使用 `libcsud.so`，`libksud.so` 仅保留作上游兼容组件，不作为 ClaudSU 接管入口。
`assets/temproot/profiles/prof_00..prof_18.txt`（19 份）。
字符串：`res/values/workspace.xml` 与 `res/values-zh-rCN/workspace.xml` 的 `ws_temp_*`。

## 6. 安全红线（务必遵守）

1. **绝不能 kill 停车的引擎进程**。成功后引擎故意押住被释放的 k_itimer slab 页维持 uid=0；
   kill 会触发 `wait4 → release_task → posix_cpu_timers_exit → rb_next` 踩污染红黑树 → **内核 panic**
   （本机实测三次，签名相同）。只能**重启设备**清理。
2. **每次开机只喷洒一次**。boot_id 守卫标记在 `/data/local/tmp/claudsu-temproot-held`（+`.alt`），
   并检查旧标记 `cve98260-held`。重装 APK ≠ 重启，页仍被押着。
3. 引擎必须经 **Shizuku（shell uid 2000）** 跑；本机是 root 模式兼容服务 `stellar_server`（uid 0）提供 binder，
   从 root 起步同样成功。无 Shizuku 时按钮禁用。

## 7. 已知问题（非阻塞）

- **16KB 对齐提示**：`libkmfast/libkmfast61` 是 4KB 对齐（kmroot 预编译固有，无源码可重编）；
  本机 4KB 页照常运行，Android 对可调试应用弹的是提示不是错误。16KB 页设备需 kmroot 提供 16KB 引擎。
- **`getenforce` cosmetic**：引擎内嵌脚本末尾在 root worker 里调 getenforce 报 not found，只影响最后一行日志。
- **ClaudSU 模块判定**：应用只统计 `/proc/modules` 中的 `^claudsu `；已有 `claudsu` 显示「本次开机此前已载入」，增量 `+1` 才显示管理器可接管 root。上游 `kernelsu`（如 ace5u）不会被当作 ClaudSU。

## 8. 许可注意

内嵌的 kmroot 引擎是**第三方无源码预编译二进制**，其 redistribution 许可未明确——
**对外分发本包/APK 前请先确认 kmroot 作者授权**（详见 `docs/kmroot-PROVENANCE.md` 第三节）。
KernelSU 部分为 GPL-2.0，署名与许可文件保持 intact。