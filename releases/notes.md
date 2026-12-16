## LumiSU 1.0.38-test（2026-12-17 修复脚本审查与分区写确认弹窗不显示）

管理器版本代码 1000038，内核版本代码 32748。

### 本轮修复
- 脚本审查等待确认时管理器不弹窗：`show_prompt` 原先给 `cmd activity start-activity` 传了不存在的 `--activity-new-task`，`Intent.parseCommandArgs` 报 `Unknown option` 并以 255 退出，输出被丢弃；守护进程只能等到 90 秒超时后拒绝，表现为「没有弹窗、全部被拦截」。现在改用平台支持的 `-f 0x10200000`（`NEW_TASK | RESET_TASK_IF_NEEDED`），保留 `--user <uid/100000>`；`cmd` 不可用或拒绝时回退 `am start -n ... --es request_id <id> --activity-single-top --activity-exclude-from-recents -f 0x10200000`。
- 每次启动都捕获 stdout/stderr 与退出码：成功写 info 日志，失败连同拒绝原因写 warn（logcat tag `LumiSU`），不再把「没弹窗」当成「用户没回答」。
- 分区写确认（block-guard consent 卡片）同样改为 `cmd` 优先、`am` 回退并捕获输出，判定 `Error type` / `Exception occurred` / `Error:` / `unknown option` 等拒绝文案，补 `-f 0x10200000`。
- 保留 1.0.37 的四种脚本审查策略（`off`/`observe`/`smart`/`strict`，默认 `off`）、旧配置推导、管理面板与 CLI；本轮未改内核与 ABI。使用 `smart`/`strict` 时需人工确认的脚本现在可以真正弹出确认卡片；`observe` 不弹窗、记录后一律放行。

### 验证
- Manager 全量：93 suites / 620 tests，0 failures / errors / skipped；Gradle BUILD SUCCESSFUL in 3m 42s。
- Rust 宿主夹具：授权模块 43 项（新增 2 项：弹窗启动参数只含受支持 flag、`--user` 随 uid 推导）、分析器 12 项通过；`cargo fmt --all -- --check` exit 0；Android aarch64 cargo check exit 0。
- 16 个 KMI/架构模块（aarch64/x86_64 各 8）按新指纹 `be274b73ac9d7ec00f6eaba807d983f5b9f7a70eaa5d285064cd3e6e8d28b23c` 重编，modinfo 全部匹配；双架构 csuinit 与 libcsud.so 重编并 16 KB 页对齐，provenance aarch64=8 / x86_64=8。
- Android aarch64 cargo clippy 仍因 152 处未改动代码的既有 deny 级 lint 失败，本轮改动文件 0 处；未记为通过。
- 模拟器（Android 16 x86_64）用同一 `cmd activity start-activity ... -f 0x10200000` 命令已实测 `Displayed ... ScriptReviewActivity`；真机未在线，安装、模块加载与端到端弹窗未实测，需安装新 APK 并更新匹配 KMI 的内核模块后验证。

### APK 校验

version_code: 1000038
sha256: 8c3b5d14589fbb38a533a271a5c0351c780a7001b4652c5d10a77718e9fc2951
size: 11120149
source_fingerprint: be274b73ac9d7ec00f6eaba807d983f5b9f7a70eaa5d285064cd3e6e8d28b23c

## LumiSU 1.0.37-test（已被 1.0.38 取代：脚本审查多策略与开关）

管理器版本代码 1000037，内核版本代码 32747。同版本号就地更新，替换本目录 APK。

### 本轮改动
- 脚本审查新增可选策略 `strategy`（设置 schema 2 内新增键）：`off`（不拦截、不询问、不记录）、`observe`（记录已覆盖脚本执行并一律放行，不弹窗；显式来源拒绝策略仍生效）、`smart`（完整且 `safe`/`low` 自动放行，中风险/高风险/未知/不完整等待确认，复用有效临时授权）、`strict`（每次都等待确认，不复用临时授权）。默认 `off`。
- 旧配置兼容：无 `strategy` 时由 `enabled` 与 `auto_allow_safe` 推导（`enabled=false`→`off`；`enabled=true` 且 `auto_allow_safe=false`→`strict`；其余 `enabled=true`→`smart`）；schema 小于 2 的旧配置仍在内存中迁移为 `off`。`enabled` 字段保留并恒等于 `strategy != off`。
- 管理器脚本审查面板用策略选择器替换原开关（四项：关闭/仅记录/智能/严格，附说明），保留直接确认开关；CLI 新增 `csud script-review config strategy=...`。
- 仅记录与关闭模式下，broker 错误或队列满的降级放行不再阻断执行；`smart`/`strict` 行为与此前一致（受保护入口仍按风险/确认决策）。
- 保留 1.0.36 的自动放行、broker 降级与 sucompat 虚拟路径修复；本轮无内核 ABI 变更。

### 验证
- Manager 全量：93 suites / 620 tests，0 failures / errors / skipped；Gradle BUILD SUCCESSFUL in 3m 28s。
- Rust 宿主夹具：授权模块 41 项（含 observe/off/strict 策略与旧配置推导）、分析器 12 项通过；`cargo fmt --all -- --check` exit 0；Android aarch64 cargo check exit 0。
- 16 个 KMI/架构模块（aarch64/x86_64 各 8）按新指纹 `8e4591efa35cfd8715113a1a961ca000b99f4254040ac3868e45f0768a586b1b` 重编，modinfo 全部匹配；双架构 csuinit 与 libcsud.so 重编并 16 KB 页对齐，provenance aarch64=8 / x86_64=8。
- Android aarch64 cargo clippy 仍因 152 处未改动代码的既有 deny 级 lint 失败，本轮改动文件 0 处；未记为通过。
- 目标设备未在线；本轮真机安装、内核模块加载、策略切换与弹窗端到端未实测，需安装新 APK 并更新匹配 KMI 的内核模块后验证。

### APK 校验

version_code: 1000037
sha256: b4ae80d28b0808a18ed4b8723ab17dbead36813f76bc312786939e253f050da4
size: 11118797
source_fingerprint: 8e4591efa35cfd8715113a1a961ca000b99f4254040ac3868e45f0768a586b1b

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
