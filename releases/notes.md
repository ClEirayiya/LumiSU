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

### APK 校验

version_code: 1000036
sha256: 1005064e6b4aace3bafdda6141f102d4b8735bc0ce4ed8ba64f11ea342d47e27
size: 10814677
source_fingerprint: 969b9d91da1e895960b02c33f7aded7d9dc57008e03be3c20bb968da582a0650
