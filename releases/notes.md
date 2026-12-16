## LumiSU 1.0.36-test（2026-12-16 自动放行安全报告与 broker 降级修复）

管理器版本代码 1000036，内核版本代码 32746。同版本号就地更新，替换本目录 APK。

### 本轮修复
- 安全报告自动放行：开启脚本执行前审查后，完整且风险为 `safe`/`low` 的报告由守护进程直接批准（默认开启，设置项 `auto_allow_safe` 显式关闭才逐条弹窗），不再每条命令都等待用户确认；记录原因 `risk_auto_approved_handoff_unconfirmed`，不创建临时授权。
- `medium` 仍弹窗且可显式授予临时权限；`high`/`critical`/`unknown` 及不完整报告继续要求显式确认，未知/高危不能临时授权。
- 内核降级：开启门禁时若 broker 不在线（未启动、退出或被杀）或待审队列已满，exec 守卫直接放行给原 syscall，不再阻塞全部 root 应用与脚本；管理器状态继续显示 `broker_online=0`，限制清单新增一条说明。
- 保留此前默认关闭、显式开启启动独立 broker、broker 退出自动解除内核门禁、克隆追踪失败不阻断 fork、sucompat 虚拟路径不再被误拦与 Zygisk v2.7 策略修复。

### 验证
- Manager 全量：93 suites / 618 tests，0 failures / errors / skipped；Gradle BUILD SUCCESSFUL in 3m 22s。
- Rust 宿主夹具：授权模块 34 项、分析器 12 项、block-guard 18 项通过；`cargo fmt --all -- --check` exit 0。
- 16 个 KMI/架构模块（aarch64/x86_64 各 8）按新指纹重编，modinfo 全部匹配；双架构 csuinit 与 libcsud.so 重编，provenance aarch64=8 / x86_64=8，consistency OK。
- Android aarch64 cargo clippy 仍因 149 处未改动代码的既有 deny 级 lint 失败，新增/改动文件 0 处；未记为通过。
- 目标设备 GU8LQCD6C6MNCURO 未在线；本轮真机安装、内核模块加载与端到端放行未实测，需安装新 APK 并更新匹配 KMI 的内核模块后验证。

### APK 校验

version_code: 1000036
sha256: 7ed1fbf02a832e3b5d14482a3ab32f37997b4378f311f690fa6b674b240b4130
size: 11112465
source_fingerprint: 4327a8449e4e7d8a6fb234c9cfa1a0d3af02d614ef5b71feaea0f93c1d270025

### 历史：1.0.36 sucompat 路径误拦修复（已被本轮取代）
- 修复脚本守卫对 `/system/bin/su` 的 `ENOENT` 误判；APK：sha256 e29e42b1103f52e2a0236c487269df41788a1c6a6714441261861bfa01543d12 / size 11112053 / source_fingerprint c6a4a895d297db4129f68f754ad596d83b8466f15394419e64b22d11a68f5513。

### 历史：1.0.36 Zygisk 回归修复
- 修复默认启用与 broker 生命周期导致 shell/Zygisk 失效；设置 schema 2 默认关闭，旧配置在内存中迁移为关闭。
- 上轮 APK：sha256 c90cb1bb48ffeef9d5b6a661a31155b07d0b18a9ff07e20cd13055a979b1a3aa / size 11112221 / source_fingerprint 34c128baf1fb103c83eade49eff95c55491192fbf5a884bf587100427c934acb。
- 更早 1.0.36 脚本审查补发：sha256 e2b3a704bd37d2cdd0962052b3aa869cdb5fe826753b2b7861df1be66a182b4e / size 11110969 / source_fingerprint 336a63bd19dbcaeb303be1e572abfd2cc0f5548a56d4483ba3f2dcee4a5e8abc。
