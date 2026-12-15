## LumiSU 1.0.36-test

管理器版本代码 1000036，内核版本代码 32746。

### 本轮修复
- 修复内置 Zygisk v2.7 引擎 socket 标签与启动策略的集成错配；保持既有调用者身份校验、正常启动路径及权限集合。
- 加入源码、引擎资产和启动策略一致性校验，以及 15 项变异回归。
- 配置连接区分建连失败、通信中断、身份拒绝和非法回复，不再一概显示服务未运行。
- 运行状态读取使用 runtime_status；模块清单缺失或扫描失败显示未知，不将已枚举误报为模块已执行。
- 保留此前的 SUSFS 首次修补资格、可关闭警告弹窗、平板导航位置及设备身份显示配置功能。

### 验证与验收
- 用户于 2026-12-15 确认 1.0.36 可用并要求推送仓库；这是用户验收记录，不是新增的自动化真机日志。
- Manager 全量：88 suites / 562 tests，0 failures / errors / skipped。
- 28 项 Rust 夹具、3 项 Python 驱动及 15 项 socket 契约回归通过。
- 16 个 KMI/架构模块、双 csuinit、双 csud 已重编；来源、签名、APK 内指纹与 16 KB ELF 对齐核验通过。
- Android cargo check 通过；全仓 Clippy 仍有 163 errors / 74 warnings，全仓格式检查仍未通过，不标为全绿。
- 1.0.34 故障候选及 1.0.35 诊断候选已由本版替代。
- 本次更新主分支和仓库发布文件，不创建标签或 GitHub Release。



version_code: 1000036
sha256: 962fc03bd9e88a258f0c4165a94ff270c83de8f6425074fbee97a16f87baf896
size: 10824937
source_fingerprint: a9b43ad30d1b4515ad40fa1bacfa4ffeacca86da886f3f345e6989863e4ed7be

### 1.0.36 补发：内置 Zygisk 初始化桥接
- 恢复被移除的 sys_bridge 目标与 init-agent 注入路径：监控进程先把 libsys_bridge.so 注入 PID 1，注入成功后脱离，不再默认以 PTRACE_O_TRACEFORK 常驻抓取 init。
- csud 将 libsys_bridge.so 与既有引擎资产一并写入 /data/system/app_cache/lib64；config.prop 不含 init_agent=0 时默认启用；桥接缺失或注入失败时仍回退旧 ptrace 路径。
- 重建 16 个 KMI 模块、双 csuinit、双 csud 与 zygisk 资产；清单新增 libsys_bridge.so 摘要校验，provenance aarch64=8 / x86_64=8。
- 管理器 88 suites / 562 tests 全绿；socket 契约 15 项、zygisk 状态 4 项（含 Rust 19+16）通过。
- 同版本号就地补发，替换本目录 APK。

### APK 校验

version_code: 1000036
sha256: 962fc03bd9e88a258f0c4165a94ff270c83de8f6425074fbee97a16f87baf896
size: 10824937
source_fingerprint: a9b43ad30d1b4515ad40fa1bacfa4ffeacca86da886f3f345e6989863e4ed7be
