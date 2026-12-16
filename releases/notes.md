## LumiSU 1.0.36-test（2026-12-16 sucompat 路径误拦修复）

管理器版本代码 1000036，内核版本代码 32746。同版本号就地更新，替换本目录 APK。

### 本轮修复
- 修复开启脚本执行前审查后，全部有 root 权限的应用打不开、管理器无法读取内核信息的问题。
- 根因：内核 exec 钩子顺序中脚本守卫早于 sucompat；Android/LumiSU 的 `/system/bin/su` 是由 sucompat 虚拟提供的路径，文件系统上并不存在。守卫对 `script_open_image()` 的 `ENOENT` 仍当作未知脚本入队/拦截，导致 exec 永远到不了 sucompat。
- 修复：`kernel/feature/script_guard.c` 的 `script_snapshot()` 对无法到达的路径错误（`ENOENT`、`ENOTDIR`、`ENAMETOOLONG`、`ELOOP`）直接放行给后续 exec 钩子与原 syscall；其他打开错误（权限、描述符、内存等）仍按未知内容 fail-closed。普通不存在的路径本就会被原 syscall 返回同样的错误，不再产生无意义的待审请求。
- 保留此前默认关闭、显式开启启动独立 broker、broker 退出自动解除内核门禁、克隆追踪失败不阻断 fork 与 Zygisk v2.7 策略修复。

### 验证
- Manager 全量：93 suites / 618 tests，0 failures / errors / skipped；Gradle BUILD SUCCESSFUL in 3m 18s。
- Rust 宿主夹具：授权模块 31 项、分析器 12 项通过。
- 16 个 KMI/架构模块（aarch64/x86_64 各 8）按新指纹重编，modinfo 全部匹配；双架构 csuinit 与 libcsud.so 重编，provenance aarch64=8 / x86_64=8，consistency OK。
- Android cargo check、rustfmt --check exit 0；APK 内 libcsud.so 四段 PT_LOAD 均为 0x4000 且嵌入源码指纹。
- 未改动的既有文件仍使全 crate Clippy 失败（152 处既有 deny 级 lint），未记为通过。
- 目标设备 GU8LQCD6C6MNCURO 未在线；本轮修复后的真机安装、内核模块加载与 root 应用启动未实测，需安装新 APK 并更新匹配 KMI 的内核模块后验证。

### APK 校验

version_code: 1000036
sha256: e29e42b1103f52e2a0236c487269df41788a1c6a6714441261861bfa01543d12
size: 11112053
source_fingerprint: c6a4a895d297db4129f68f754ad596d83b8466f15394419e64b22d11a68f5513

### 历史：1.0.36 Zygisk 回归修复（已被本轮同版本修复取代）
- 修复默认启用与 broker 生命周期导致 shell/Zygisk 失效；设置 schema 2 默认关闭，旧配置在内存中迁移为关闭。
- 上轮 APK：sha256 c90cb1bb48ffeef9d5b6a661a31155b07d0b18a9ff07e20cd13055a979b1a3aa / size 11112221 / source_fingerprint 34c128baf1fb103c83eade49eff95c55491192fbf5a884bf587100427c934acb。
- 更早 1.0.36 脚本审查补发：sha256 e2b3a704bd37d2cdd0962052b3aa869cdb5fe826753b2b7861df1be66a182b4e / size 11110969 / source_fingerprint 336a63bd19dbcaeb303be1e572abfd2cc0f5548a56d4483ba3f2dcee4a5e8abc。
