## LumiSU 1.0.36-test（2026-12-16 脚本执行前审查补发）

管理器版本代码 1000036，内核版本代码 32746。同版本号就地更新，替换本目录 APK。

### 本轮变更
- 将分区/脚本拦截升级为执行前授权审查：内核 execve/execveat 门禁等待队列、来源与进程身份核验、受限静态分析、结构化报告及动态授权记录。
- 管理器新增脚本审查面板与安全中心入口：允许/拒绝、临时授权撤销、直接确认、可配置超时与来源策略；AI 支持 OpenAI 兼容、Anthropic Messages、Gemini generateContent 三种原生协议，默认仅展示协议/模型/密钥，密钥不入 URL。
- 修复首次安装后内核拦截未启用：设置已开启但 broker 未注册时刷新显式执行 ensure 并等待内核注册，启动失败日志有界可读。
- 保留此前 SUSFS 首次修补资格、可关闭警告弹窗、平板导航、设备身份配置及内置 Zygisk 修复。

### 验证
- Manager 全量：93 suites / 618 tests，0 failures / errors / skipped。
- Rust：授权模块 30 项、分析器 12 项、block_guard 18 项通过。
- 16 个 KMI/架构模块、双 csuinit、双 libcsud.so 重编；provenance aarch64=8 / x86_64=8，APK 内原生库 16 KB 对齐并嵌入源码指纹。
- Android cargo check 与 rustfmt --check 通过；全 crate Clippy 仍有 151 处既有 deny 级 lint，未记为通过。
- 未记录目标设备安装、内核加载或端到端脚本拦截验收。

### APK 校验

version_code: 1000036
sha256: e2b3a704bd37d2cdd0962052b3aa869cdb5fe826753b2b7861df1be66a182b4e
size: 11110969
source_fingerprint: 336a63bd19dbcaeb303be1e572abfd2cc0f5548a56d4483ba3f2dcee4a5e8abc

### 历史：1.0.36 补发（Zygisk 初始化桥接与 socket 策略）
- 修复内置 Zygisk v2.7 引擎 socket 标签与启动策略集成错配，并恢复 init-agent 桥接，失败时回退旧 ptrace 路径。
- 之前构建：sha256 962fc03bd9e88a258f0c4165a94ff270c83de8f6425074fbee97a16f87baf896 / size 10824937 / source_fingerprint a9b43ad30d1b4515ad40fa1bacfa4ffeacca86da886f3f345e6989863e4ed7be。
- 2026-12-15 用户确认当时版本可用；该验收早于本次脚本审查候选，不用于本次真机结论。
