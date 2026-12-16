## LumiSU 1.0.36-test（2026-12-16 Zygisk 回归修复）

管理器版本代码 1000036，内核版本代码 32746。同版本号就地更新，替换本目录 APK。

### 本轮变更
- 修复 1.0.36 脚本审查默认启用与 broker 生命周期缺陷导致的 shell/Zygisk 失效：设置 schema 2 默认关闭，旧配置在内存中迁移为关闭并保留其他合法字段，需要用户显式重新开启。
- 打开安全中心或读取诊断不再自动启动 broker；只有用户显式开启或启动时已显式启用才注册内核门禁。显式启动的 broker 采用 double-fork 脱离 Manager/root shell 与 init boot 子进程。
- 内核在 broker 退出或被终止时清除 `script_enabled`、标记 broker dead 并取消 pending，避免死亡 broker 留下永久 EACCES 的 shell/exec 门禁；broker 循环出错返回前也会尽力 disarm。
- 来源追踪容量或分配失败仅置 degraded，不再让原生 clone/fork/vfork 返回 ENOSPC/ESHUTDOWN；脚本 exec 仍经过活跃门禁审查。
- 保留此前脚本执行前审查、三协议 AI 配置及 Zygisk v2.7 socket/启动策略修复。

### 验证
- Manager 全量：93 suites / 618 tests，0 failures / errors / skipped。
- Rust 宿主夹具：授权模块 31 项、分析器 12 项通过；block_guard 18 项沿用上一轮通过结果（本轮未改该文件）。
- 16 个 KMI/架构模块、双 csuinit、双 libcsud.so 按新指纹重编；provenance aarch64=8 / x86_64=8，APK 内原生库 16 KB 对齐并嵌入源码指纹。
- Android cargo check 与 rustfmt --check 通过；全 crate Clippy 仍有 152 处未触及既有代码的 deny 级 lint，本轮修改文件 0 error，未记为通过。
- 目标设备 GU8LQCD6C6MNCURO 在最终验证时离线；本轮修复后未记录真机安装、内核加载或端到端 Zygisk/脚本门禁验收。

### APK 校验

version_code: 1000036
sha256: c90cb1bb48ffeef9d5b6a661a31155b07d0b18a9ff07e20cd13055a979b1a3aa
size: 11112221
source_fingerprint: 34c128baf1fb103c83eade49eff95c55491192fbf5a884bf587100427c934acb

### 历史：1.0.36 脚本执行前审查补发（已被本轮同版本修复取代）
- 引入脚本执行前审查：内核 execve/execveat 门禁、来源与进程身份核验、受限静态分析、结构化报告及动态授权记录；管理器面板、临时授权、直接确认、超时与来源策略；AI 支持 OpenAI 兼容、Anthropic Messages、Gemini generateContent 三种协议，默认仅展示协议/模型/密钥，密钥不入 URL。
- 上一轮 APK：sha256 e2b3a704bd37d2cdd0962052b3aa869cdb5fe826753b2b7861df1be66a182b4e / size 11110969 / source_fingerprint 336a63bd19dbcaeb303be1e572abfd2cc0f5548a56d4483ba3f2dcee4a5e8abc。
- 更早 Zygisk socket 修复包：sha256 962fc03bd9e88a258f0c4165a94ff270c83de8f6425074fbee97a16f87baf896 / size 10824937 / source_fingerprint a9b43ad30d1b4515ad40fa1bacfa4ffeacca86da886f3f345e6989863e4ed7be。
