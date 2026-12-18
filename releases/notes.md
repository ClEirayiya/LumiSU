## LumiSU 1.0.43-test（Scene 兼容与关闭状态修复，本地候选）

管理器版本代码 1000043，内核版本代码 32753。按用户要求停止编译并仅提交源码；没有本版匹配的签名 APK，不代表已完成整包或真机验收。

- 修复直接启动 shell 退出后关闭 seccomp 监听器、导致后台后代普通 openat/ioctl 返回 ENOSYS 的缺陷；独立 guardian 保持监听器寿命，并保留直接子进程退出状态。
- 普通 I/O 不再排在人工授权之后；风险请求使用有界 worker，队满明确拒绝，不静默放行。
- Off 将配置、内核禁用与真实回读串行化；旧等待用独立终态和持久化世代结束，快速重开不会复活旧授权，迟到答案被拒绝。
- 页面区分内核开关与 broker 活性，保存失败也重新读取实际状态；未知不显示为已关闭。
- 外部弹窗启动支持有界双管道读取及取消；su 参数修复 -cn、-k、分离长选项，并保留目标 argv。
- 不修改或伪造设备 ID。当前没有在线目标设备、Scene 的准确版本或读取失败日志，不能把宿主复现当成 Scene 真机结论。
- 不发布中间构建：后续须从本次提交重新计算源码指纹，并重建配套原生组件。
- [分层验收记录与回滚](<E:/ClaudSU/build-1.0.43/VALIDATION.md>) · [专项排查及设备清单](<../docs/SCENE_COMPATIBILITY.md>)。

## LumiSU 1.0.42-test（此前本地兼容模式候选，2026-12-18）

管理器版本代码 1000042，内核版本代码 32752。

- 管理器环境身份默认显示 LumiSU；只有显式开启兼容模式才执行实际 root 实现探测。授权、内核 ABI 与 root 可用性检查保持独立。
- 设置页新增「LumiSU 兼容模式」：先保存原配置，再关闭脚本与分区拦截、停用零写预算、将模块/电源规则设为观察并恢复传统 su；逐项回读后才显示成功。
- 提供恢复原配置按钮。恢复逐项尝试，保留原先未设置的 su 配置状态；失败时保留恢复快照与错误，不将部分完成显示成成功。显式拒绝规则保留，存在拒绝项时不报告完全兼容。
- 修复脚本审查关闭后 su 回退仍依赖记录目录的问题。只跳过关闭/默认状态不需要的记录初始化，配置文件权限、所有者、符号链接和格式仍验证。
- 分区保护界面显示实际回读状态；命令失败或状态缺失时显示未知/错误，允许重试。
- 新增只读安全策略状态 ioctl 与 security peek；打开兼容面板不会推送规则或清空审计事件。
- 脚本审查、分区行为守卫、模块/电源规则彼此独立；旧的已监督进程可能保留过滤器，切换后需关闭并重新打开 root 应用。
- Manager：97 suites / 658 tests，0 failures / 0 errors / 0 skipped。包含四种皮肤、320/411/840dp、两倍字体、显式切换、失败恢复与状态未知用例。
- 本版增加只读内核状态接口，验证兼容状态需要匹配的重建 LKM。目标 GU8LQCD6C6MNCURO 未在线，端到端应用验收尚未完成；本轮仅产出本地候选。

### 1.0.42 本地候选校验

- 文件：[LumiSU_1.0.42-test_1000042-release.apk](<E:/ClaudSU/prebuilt/candidates/96ea7bc5615ce4f0d93ba9603c72facd0c6e67ad794d5db52bd81d32c512f976/ee527e26ae50b6d330ee85c0ac8bf61c280897d134e33545a05446be351f1c28/LumiSU_1.0.42-test_1000042-release.apk>)
- size: 11172549
- sha256: ee527e26ae50b6d330ee85c0ac8bf61c280897d134e33545a05446be351f1c28
- source_fingerprint: 96ea7bc5615ce4f0d93ba9603c72facd0c6e67ad794d5db52bd81d32c512f976
- APK Signature Scheme v2 通过；全部包内原生库 16 KB 对齐；16 KMI 与双架构 csuinit/libcsud 同指纹。
- 宿主：脚本审查 54 项、分析器 12 组、只读内核状态 2 项通过；Android cargo check 和格式通过。
- 全仓 Clippy exit 101：177 条既有错误，本次新增行无诊断；不记作全仓 lint 通过。
- 仅独立本地候选；未覆盖稳定别名、未写入 releases 下的 APK、未提交或推送。目标设备未在线，未进行设备安装/刷入/重启或 root 应用端到端验收。
- [完整验收与回滚记录](<E:/ClaudSU/build-1.0.42/VALIDATION.md>)

## LumiSU 1.0.41-test（2026-12-18 管理器进程保护：管理器全部进程不再被脚本审查或行为守卫拦截，并修正系统应用判定）

管理器版本代码 1000041，内核版本代码 32751。

- 修复「严格模式下管理器自身（含安全中心界面）仍被拦截/打不开」：
  - 内核 `kernel/feature/script_guard.c`：`csu_script_guard_exec` 在有效 uid 检查之后、来源判定与排队之前增加管理器来源判定——来源 appid 等于管理器 appid（`is_uid_manager(source_uid)`）时直接放行，不进入等待队列，也不产生 broker 请求。
  - csud `script_review::ask`：管理器来源请求在解析设置后、来源策略与白名单旁路之前直接放行，记为 `manager_protected_handoff_unconfirmed`（管理器受保护），不弹窗、不因显式 `deny` 被拦，管理器的 `am`/`svc`/`appops`/helper 命令不再被阻塞。
  - `security::is_manager` 改为按 uid 判定（经 `/data/system/packages.list` 的管理器条目），不再信任可伪造的进程名/命令行；`ancestor_is_manager` 因此也只认管理器 uid。
  - 行为守卫 `behavior_guard`：管理器祖先链的 `su` 不安装 seccomp 监督；`consent::require` 对管理器祖先链的受限访问直接放行（不弹同意卡）。第三方应用经 `su` 启动的进程仍受运行时守卫监管。
  - `userspace/csud/src/script_review/packages.rs`：系统应用判定改为读取 `/data/system/packages.list` 行末的 `@system`/`@product` 标记（普通系统应用的安装路径在 `/data/app` 下，旧的路径前缀判定认不出它们），同时保留旧路径前缀兼容；新增 `manager_appid_at`；`allow_system` 默认仍为 `true`。
  - `userspace/csud/src/script_review/kernel.rs` 的 limitations 文案补「管理器进程在内核受保护」与「系统应用/白名单自动放行，管理器永不询问」；中英文 `script_review.xml` 的 `script_review_intro`、`script_review_strategy_strict_description` 同步（并把英文串里的撇号按 XML 规则转义为 `\'`，修复 AAPT2 `Invalid unicode escape sequence` 编译失败）。
- 重要：1.0.40 只安装 APK 不会更新内核模块。1.0.41 安装了 APK 之后，需要重新「安装/修补」把 84542913… 指纹的 16 个 KMI 模块刷入并重启，新内核门控与管理器豁免才会生效；否则旧模块和旧 broker 仍按旧行为拦截。
- 验证：Manager 93 suites / 623 tests / 0 failures / 0 errors / 0 skipped（`--rerun`，BUILD SUCCESSFUL in 2m 56s，XML newest 2026-12-17T21:21:56.759Z）；宿主 `scripts/test_script_review.py` 51 passed / 0 failed（新增「严格模式 + 来源 deny 下管理器仍受保护」用例）；`scripts/test_script_analysis.py` 12 groups OK；`cargo ndk check` exit 0；`cargo fmt --all -- --check` exit 0；全 crate clippy 仍 exit 101（178 条均为未改动代码的既有 deny lint，本轮改动文件 0 新增）。
- 重建：16 个 KMI 模块（aarch64/x86_64 各 8）、双架构 `csuinit` 与 `libcsud.so` 全部按新指纹 `84542913e17a41b66ddb2b3ed6a95ee254735775350d9f1198cf664de5294e24` 重编；modinfo 全匹配，provenance `aarch64=8, x86_64=8`；`.so` 与 `csuinit` 均 16 KB 页对齐（四段 PT_LOAD 0x4000）。
- 未验证：真机 GU8LQCD6C6MNCURO 未在线。安装 1.0.41 + 重刷新 LKM + 重启后的端到端验收（严格模式下管理器/安全中心/系统应用/白名单放行、第三方涉 root 执行仍弹窗）尚未实测；宿主测试没有 `/data/system/packages.list`，`@system`/`@product` 判定与管理器 uid 识别由宿主 fixture 覆盖，未在设备验证。

### APK 校验

- 文件：`LumiSU_1.0.41-test_1000041-release.apk`
- size: 11139925
- sha256: 99c7b2914bb6a5c4ba14c4c85536d26ceba6f695216df8a38d0839e5c9d33748
- source_fingerprint: 84542913e17a41b66ddb2b3ed6a95ee254735775350d9f1198cf664de5294e24
- 签名：APK Signature Scheme v2，证书 SHA-256 `edb08b5206b57dc665e8221078b2a93ae3941634a7c8b5580e9b66e158754e49`

## LumiSU 1.0.40-test（已被 1.0.41 取代：严格模式按调用者豁免，但管理器进程仍可能被拦）

管理器版本代码 1000040，内核版本代码 32750。

- 修复「开启严格模式后连管理器都被拦截、普通应用脚本也进审查」：
  - 内核 `kernel/feature/script_guard.c`：`csu_script_guard_exec` 在来源判定之后、排队之前增加有效 uid 检查，只在 `current_euid().val == 0` 时继续审查；普通应用（euid != 0）的脚本/解释器执行立即放行，不进等待队列。
  - csud 设置（settings schema 仍为 2）新增 `allowlist`（第三方 appid 数组，最多 512 项，合法值 2000 或 10000..99999）与 `allow_system`（布尔，默认 `true`）。新增 `userspace/csud/src/script_review/packages.rs`：解析 `/data/system/packages.list`（30 秒缓存），判断包名是否为管理器（`me.weishu.claudsu`）以及安装目录是否位于 `/system`、`/product`、`/vendor`、`/odm`、`/system_ext`；表不可读时不做管理器/系统豁免，`allowlist` 仍生效。
  - `script_review::ask` 在来源 `deny` 策略之后、临时授权复用之前做白名单旁路：`allowlist` 命中（按 appid 匹配，多用户下 10123 与 1010123 视为同一应用）、管理器包或 `allow_system` 下的系统应用直接放行并记为 `whitelist_bypass_handoff_unconfirmed`；显式来源 `deny` 策略仍然优先，不会被白名单绕过。
  - 管理端：Root 授权 → 应用授权页新增「脚本审查白名单」开关（仅第三方应用 appid 10000..99999 显示，可写 `config allowlist=+<appid>` / `-<appid>`）；`ScriptReviewConfig` 新增 `allowlist`、`allowSystem` 与 `whitelists(uid)`；`ScriptReviewRepository` 新增 `whitelistAdd`、`whitelistRemove`、`setAllowSystem`；Material 与 Miuix 两种页面都加开关。
  - 文案与文档：中英文 `script_review.xml` 更新 `script_review_intro`、`script_review_strategy_strict_description`、`script_review_whitelist_description`，新增 `script_review_whitelist`、`script_review_whitelist_description`、`script_review_whitelist_failed`，写明只观察覆盖的涉 root 脚本、管理器/系统应用/白名单豁免、普通应用脚本不拦；`docs/SCRIPT_REVIEW.md` 与 `README.md` 同步。
- 验证：Manager 93 suites / 623 tests / 0 failures / 0 errors / 0 skipped（`--rerun`，BUILD SUCCESSFUL in 3m 16s，XML newest 2026-12-17T18:01:50.862Z）；宿主 `scripts/test_script_review.py` 49 passed / 0 failed（新增 appid 跨用户匹配用例）；`scripts/test_script_analysis.py` 12 groups OK；`cargo ndk check` exit 0；`cargo fmt --all -- --check` exit 0；全 crate clippy 仍 exit 101（178 条均为未改动代码的既有 deny lint，`script_review` 模块内 0 条）。
- 重建：16 个 KMI 模块（aarch64/x86_64 各 8）、双架构 `csuinit` 与 `libcsud.so` 全部按新指纹 `d0e726370085dd95cdc9d67812f5d787980e21d4c312e23e45551e41415649be` 重编；modinfo 全匹配，provenance `aarch64=8, x86_64=8`；`.so` 与 `csuinit` 均 16 KB 页对齐（四段 PT_LOAD 0x4000）。
- 未验证：真机 GU8LQCD6C6MNCURO 未在线。应用授权页白名单开关、严格模式下管理器/系统应用/白名单应用的端到端放行、以及目标设备上 `/data/system/packages.list` 的实际读取结果均未实测；宿主测试没有 `/data/system/packages.list`，系统应用/管理器豁免只由宿主 fixture 与代码路径覆盖，未在设备验证。

### APK 校验

- 文件：`LumiSU_1.0.40-test_1000040-release.apk`
- size: 11138333
- sha256: 6e092d6ad87e38d23c814257731c8a7079154253f7a84211936c32ef6bcdf390
- source_fingerprint: d0e726370085dd95cdc9d67812f5d787980e21d4c312e23e45551e41415649be
- 签名：APK Signature Scheme v2，证书 SHA-256 `edb08b5206b57dc665e8221078b2a93ae3941634a7c8b5580e9b66e158754e49`

## LumiSU 1.0.39-test（已被 1.0.40 取代：分区保护与脚本审查解耦，改为运行时行为守卫）

管理器版本代码 1000039，内核版本代码 32749。同版本号就地更新，替换本目录 APK。

- 修复「关闭脚本审查会连分区保护一起失效」：1.0.36 起 `su.rs` 用 `script_review::before_su_exec` 替换了原有的 `block_guard::inspect` + `consent::require`，脚本审查关闭后 `su` 路径上的分区检查不再执行。1.0.39 在 `su.rs` 恢复一条独立的分区保护路径，脚本审查策略不再决定分区保护是否工作。
- 新增运行时行为守卫（`userspace/csud/src/behavior_guard.rs`）：`su` 子进程在 `exec` 前安装 seccomp user-notification 滤镜，由父进程 `su` 监督。拦截脚本及其子进程对块设备的 `openat`/`openat2`（读与写分别成卡）、破坏性块设备 `ioctl`（BLKDISCARD/BLKSECDISCARD/BLKZEROOUT/BLKFLSBUF/BLKRRPART/BLKPG）、模块加载/卸载与 `reboot`/`kexec`。不再按脚本文本猜测，因此 `sh x.sh`、变量、循环里的分区路径也会在实际打开时被拦下。
- 分区确认卡新增读/写语义：`operation=read|write`、读操作不要求输入目标名、读多个分区不触发批量终止；同时保留写分区的原有严格规则。`consent.xml` 新增读卡标题/超时/通知（英文、简中、繁中）。
- 脚本审查策略语义调整：`smart` 只记录并放行脚本，不再因静态分析风险弹窗或阻止脚本；分区行为交给运行时守卫。`observe` 仍记录放行，`strict` 仍逐次确认。这样智能模式不再误拦正常脚本。
- 界面与文案：脚本审查面板的策略说明、分区保护标题/范围/超时文案改为「读写」与「运行时行为」；`ConsentRequest` 增加 `operation`（缺省 `write`，兼容旧守护）与 `readOnly`，读操作不按 T0 强制输入目标名。
- 验证：Manager 93 suites / 621 tests / 0 failures（`--rerun`，2026-12-16T21:02:10Z 的 XML）；宿主 `test_script_review.py` 43 passed、`test_script_analysis.py` 12 groups OK；Android `cargo ndk check` exit 0；`cargo fmt --all --check` exit 0；WSL root 运行时矩阵（探针同意桩）覆盖读、写、相对路径、`by-name` 链接、`BLKFLSBUF`/`BLKRRPART`、模块加载、`kexec_load`，allow 放行与 deny EPERM 均实测。全crate clippy 仍为既有 178 条 deny lint（本轮新增文件中的 pedantic 风格项未单独清零）。
- 重建：16 个 KMI 模块（aarch64/x86_64 各 8）、双架构 `csuinit` 与 `libcsud.so` 全部带新指纹并 16 KB 对齐；provenance `aarch64=8, x86_64=8`。
- 未验证：真机 GU8LQCD6C6MNCURO 未在线。安装 1.0.39、替换匹配 KMI 的内核模块、在真实 `su` 脚本中触发读/写分区卡片与拒绝的端到端流程尚未实测；旧内核无 seccomp user notification 时只走命令行回退，覆盖范围变小。

### APK 校验

- 文件：`LumiSU_1.0.39-test_1000039-release.apk`
- size: 11127293
- sha256: fdf46ef7fd859640ee4cdb71198f1dd2f2898b7d053fffbf70f8f537f3cb6b73
- source_fingerprint: 6802ae9033cbbc3cd8a47c687c2a2671f60afab6ca568f23ffa87882852807cc
- 签名：APK Signature Scheme v2，证书 SHA-256 `edb08b5206b57dc665e8221078b2a93ae3941634a7c8b5580e9b66e158754e49`

## LumiSU 1.0.38-test（已被 1.0.39 取代：脚本审查弹窗修复）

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
