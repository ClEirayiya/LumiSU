# 临时 Root（kmroot 引擎）——实现与真机验证

最后更新：2026-11-20
验证设备：OnePlus PLC110 / 一加 Ace 5 至尊版，Android 17（SDK 37），
内核 `6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k`，`PAGESIZE = 4096`（4KB 页）。

> 本特性当前使用 **kmroot 0.9.4 的快速引擎**（`kmfast` 系列），不再使用月虹的
> `libcve98260.so`。两者利用的是同一个内核漏洞（CVE-2026-98260，k_itimer UAF），
> 但 kmroot 的进程生命周期更安全（见第五节）。选型经过见 `MONTH-RAIN-ROUTE.md`。

---

## 一、这条链是什么

入口是管理器「安装中心 → 临时 Root」页（`WorkspaceTempRoot.kt`）。**一次点击完成全部步骤**：

1. 按 `uname -r` 选引擎与偏移档案（只有精确匹配才允许执行）。
2. 把档案原文部署到 shell 可读路径，设好引擎环境变量。
3. 以 `fake` 模式启动引擎。引擎**自己校准** KASLR slide 与 direct-map `page_offset`，
   喷洒、夺取 cred 到 `uid=0 euid=0`（带全部能力），再 fork 一个 worker 以 root 跑
   `csud late-load`，把 ClaudSU 模块装进运行中的内核，让管理器接管 root。
4. 引擎**持页停车、永不退出**；应用检测到停车标志行后**脱管**（detach），写 boot_id 守卫标记。

`fake` 模式本质是「一次性 root 命令执行器」：引擎内嵌的 `ksu_stage.sh` 会用
`KMENGINE_KSUD` 指向的可执行文件跑 `late-load --kmi <kmi> --allow-shell --package-name <pkg>`。
这里必须把 `KMENGINE_KSUD` 指向**本应用包内的 ClaudSU `libcsud.so`**，`KMENGINE_KSU_PKG` 设为 `me.weishu.claudsu`；通用 kmroot `libksud.so` 绑定的是上游 `me.weishu.kernelsu`，不能让 ClaudSU 管理器接管。

**与旧 cve98260 链的关键区别**：旧链成功后 fork 一个只持 socket 的 rootd 并 `wait4` 回收子进程，
而 `wait4 → release_task → posix_cpu_timers_exit` 会踩到被污染的红黑树 → 内核 panic（实测三次）。
kmroot 的规避方式是**成功/失败都停车、不回收僵尸**（`parking without reap (zombie held)`），
所以应用必须在停车行脱管，**绝不能 kill 引擎进程**。

---

## 二、真机端到端验证（2026-11-20，经应用 UI 触发）

| 环节 | 实测 |
|---|---|
| 档案匹配 | `prof_13.txt`，**精确匹配**，12 字段，机型行正确显示 |
| 引擎分派 | 6.6 → `kmfast` |
| 自校准 | `slide=0x1404c00000`，`base=0xffffff7f80000000` |
| **凭据夺取** | `child report uid=0 euid=0 setuid(0)=0 resuid=0/0/0`，`CapEff=000001ffffffffff`，`Seccomp=0` |
| late-load | 使用包内 `libcsud.so`，`late-load rc=0`；对应 `android15-6.6_claudsu.ko` |
| 收尾 | `fake cred page held; … parking without reap (zombie held)` → 应用脱管 → 写守卫标记 |

引擎日志原文（节选）：

```
[+] plant1 V=0xffffff801bcb3de8 A=0xffffff801bcb3e60 pfn=0x9bcb3 slab=0x9bcb2 slide=0x1404c00000 recs=4096 slab_own=31/32 base=0xffffff7f80000000
[+] plant1 target=19646 etid=19655 zombie code=2 status=9
[T] plant_uid=804ms
[+] cred writes landed, waking child
[child] woke uid=0 euid=0
[fake] child uid=0 euid=0; forking worker
[+] child report uid=0 euid=0 setuid(0)=0 errno=0 resuid=0/0/0
[ksu] start uid=0 selinux=Permissive
CapEff: 000001ffffffffff
Seccomp: 0
[ksu] ksud=/data/app/~~…/me.weishu.claudsu-…/lib/arm64/libcsud.so
[ksu] late-load rc=0
KSU_LOADED
[fake] worker exit=0
[+] child exit status=0
[!] fake cred page held; reboot to clean -- parking without reap (zombie held)
[i] terminal signals ignored; safe to close this terminal now
```

应用侧汇总：`cred 夺取：成功（uid=0 euid=0）`。

**模块判定**：本机 `/proc/modules` 里开机就有用户自己的上游 `kernelsu`（来自 ace5u 模块），
而 ClaudSU 模块名是独立的 `claudsu`。引擎内嵌脚本的 `KSU_LOADED` 只反映它自己的通用字符串判据，
不能拿来证明 ClaudSU 已载入。应用改用运行前后 `/proc/modules` 中 `^claudsu ` 的计数差：
增量为 1 才显示「ClaudSU 模块：本次新载入，管理器可接管 root」；若本 boot 已有 `claudsu` 则显示已存在。
临时 root 本体（uid=0 全能力）与 ClaudSU 模块状态分开报告。

---

## 三、引擎分派与调用契约

`TempRootEngine.engineFor(release)` 按内核版本分派（与 kmroot `trrun.sh` 一致）：

| 内核 | 引擎（jniLibs） | profile env | ksud env | pkg env | kmi env | 钉核 |
|---|---|---|---|---|---|---|
| `6.6.*` | `libkmfast.so` | `KMENGINE_PROFILE` | `KMENGINE_KSUD=libcsud.so` | `KMENGINE_KSU_PKG=me.weishu.claudsu` | — | 自钉核 |
| `6.1.*` | `libkmfast61.so` | `TIMEROOT_PROFILE` | `TIMEROOT_KSUD` | `TIMEROOT_KSU_PKG` | — | 自钉核 |
| `6.12+` | `libkm612n.so` | —（自带机型表） | `KM612N_KSUD` | `KM612N_MANAGER_PKG` | `KM612N_KMI` | `taskset 4` |

- 调用形态：`<引擎> fake`（第一个参数是**模式名**，不是命令）。
- `kmfast`/`kmfast61` 自己 `sched_setaffinity` 钉核；`km612n` 不钉核，应用按 `trrun.sh`
  用 `taskset 4`（CPU2，掩码 `1<<2`）包裹，使 plant 子进程落在引擎读取的那个 per_cpu trace 缓冲的核上。
- `KMENGINE_NOSEL` / `TIMEROOT_NOSEL` 默认**不设**（selinux 阶段照跑）；kmroot 仅在存在
  `/sdcard/kmroot-nosel` 时才设，本实现未引入该开关。
- 引擎可从**只读目录** exec（实测 `chmod 555` 目录、`cwd=/` 仍成功），所以直接从 APK 的
  `nativeLibraryDir` 跑即可，无需先复制到可写目录。

---

## 四、偏移档案

`assets/temproot/profiles/` 里 **19 份 `prof_00.txt … prof_18.txt`**，来自 kmroot 0.9.4，
覆盖 5.15 / 6.1 / 6.6 / 6.12 / 6.18。**扁平 `key=value` 格式**（首行 `release=`，次行 `model=`），
引擎自己解析文件，应用**不再编码 blob**（旧 cve98260 的 framed-blob 编码已整体移除）。

`prof_13.txt`（本机精确匹配）：

```
release=6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k
model=Find X8 Ultra 卫星通信版, Find X8s, Find X8s+, 一加 Ace 6
timer_link=0xffffffc0801a4dfc
cred_link=0xffffffc0800e4074
selinux_link=0xffffffc08239c620
user_ns=0xffffffc08216f450
root_user=0xffffffc08216f6e0
groups=0xffffffc082170c40
ucounts=0xffffffc0821711b0
task_cred=0x820
cred_ucounts=0x90
kitimer_node=0x78
task_alloc=0x12c0
page_offset=0xffffff7f80000000
```

匹配与门禁（`TempRootProfiles.kt`）：

- `pick(release, dir)` 扫所有 `*.txt` 读 `release=`：精确相等或 git commit 前 10 位相同 → tier 3；
  仅版本头（`-g` 之前）相同 → tier 2。
- `usable = matchTier >= 3 && CRITICAL 全部非零`。**只有精确匹配（tier 3）才允许执行**；
  tier 2（同版本不同 commit）会显示但被拦下——因为 `timer_link`/`cred_link` 是随构建变化的
  调用点地址，用错等于野写。这与 kmroot `trrun.sh` 的 `FAST_GATE`（无匹配档案拒跑）一致。
- `CRITICAL = timer_link, cred_link, selinux_link, user_ns, root_user, groups, ucounts,
  task_cred, task_alloc, page_offset, kitimer_node`。
- `ensureExtracted` 用**所有 asset 文件名 + 内容的 SHA-256 摘要**做 stamp（改了 assets 自动重解包，
  不依赖 `VERSION_CODE`）。档案**原文逐字**经 stdin 部署到 `$HOME/prof.txt`。
- 注意：kmroot 格式**没有 `task_link`**；kmfast 靠 `cred_link` 低位（`site_low`）反查分配调用点，
  不需要绝对 `task_link`（那是旧 cve98260 blob 的字段）。

**为未知构建生成档案**：8 个字段可表述成「锚点符号 + 固定偏移」（跨构建稳定），只要拿到该构建的
kallsyms 即可推导。详见 `MONTH-RAIN-ROUTE.md` 第四节与 `docs/kmroot-PROVENANCE.md`。

---

## 五、持页守卫与 panic 机理（务必遵守）

成功（或失败）后引擎**故意押住**被释放的 `k_itimer` slab 页来维持 uid=0。该页同时
「可被分配器再分配」和「仍在定时器红黑树里被引用」。任何进程退出都走
`posix_cpu_timers_exit → timerqueue_del → rb_next`，一旦 timer 落在那页附近，就顺着被覆盖的
指针遍历 → 单次 translation fault → panic。ramoops 实证签名（三次完全相同）：

```
Unable to handle kernel paging request at virtual address …
pc : rb_next+0x24/0x54
lr : timerqueue_del+0x38/0x74
x26: dead000000000122                ← LIST_POISON 残留
调用链 rb_next ← timerqueue_del ← posix_cpu_timers_exit ← release_task ← do_wait
```

- **kmroot 的规避**：成功/失败都停车、**不回收僵尸**（`parking without reap`）。旧 cve98260 链
  会 `wait4` 回收子进程，所以即使本 boot 第一次喷洒也会 panic（实测三次）。
- **绝不能 kill 停车的引擎进程**——kill 会触发上述回收路径 → panic。只能**重启设备**清理。
- **每次开机只允许喷洒一次**：`TempRootEngine.alreadySprayed()` / `markSprayed()` 对照
  `/proc/sys/kernel/random/boot_id`，标记写 `/data/local/tmp/claudsu-temproot-held`（+ `.alt` 双份）。
  同时检查旧标记 `/data/local/tmp/cve98260-held`（同一 k_itimer 原语，旧链喷洒过也算）。
  标记放 `/data/local/tmp` 而非 app 私有目录，因为**重装 APK 不等于重启**，页仍被押着。
- 页面：已喷洒时显示「本次开机已注入」Pill + 红色提示，执行按钮锁死为「已拦下：本次开机注入过」。
  「重新检查状态」按钮只重查守卫/模块/Shizuku，**不喷洒**。

---

## 六、应用侧关键实现

`TempRootEngine.run()`（`TempRootEngine.kt`）：

- **脱管（detach）**：`stopsWhen` 命中停车标志行（`parking without reap` / `fake cred page held` /
  `KSU_LOADED` / `KSU_MISSING`）即置 `detached=true`、`keepAlive=true`，返回 `Reply(0,…,detached=true)`，
  `finally` 不 `destroy`（否则会杀掉刚脱管的引擎）。`Reply.ok = (code==0 || detached) && killedBy==null`。
- **独立轮询超时**：两个 daemon 读线程 + 一个 `waitFor` 线程，主协程只轮询 `timeoutMs`/`silenceMs`。
  超时判断**不能**放在 `forEachLine` 回调里——引擎停车后不再输出但子进程仍持管道写端，
  `readLine()` 永不返回，回调里的 deadline 永不触发（旧版页面卡死的根因）。
- **NPE 防护**：`svc.newProcess(...)` 返回 null 时 `runCatching{…}.getOrNull() ?: return Reply(-1,…)`，
  读线程体各再包一层 `runCatching`（平台类型 null 漏到读线程会杀整个进程）。
- **工作目录**：每次执行前 `mkdir -p '$HOME'`（`HOME=/data/local/tmp/claudsu-temproot`），
  重启后该目录被清空，不先创建会让 `newProcess` 拒绝并返回 null。
- **档案部署**：`run(cmd = sh -c "cat > '$HOME/prof.txt'", stdin = profile.text)`，写完即关 stdin。

`WorkspaceTempRoot.kt`：单按钮「一键提权并载入 ClaudSU」，`enabled = busy.isBlank() && shizukuReady
&& canRun && !held`；`onLine` 里 `child report uid=0 euid=0` → `rootOk=true`；停车 → `markSprayed()`；
ClaudSU 用运行前后 `/proc/modules` 中 `^claudsu ` 的增量判定，避免把 ace5u 的上游 `kernelsu` 当成接管成功。

---

## 七、执行前提：Shizuku（shell uid）

引擎必须跑在 **shell uid（2000）**：在应用进程里会落在 `untrusted_app` 域并带 seccomp 过滤，
它需要的内核原语会被直接拒绝。所以经 Shizuku 的 `IShizukuService.newProcess` 执行。

- `isShizukuReady() = Shizuku.pingBinder() && checkSelfPermission()==GRANTED`。
- 本机没有 `moe.shizuku.privileged.api`，但有一个 **root 模式的 Shizuku 兼容服务 `stellar_server`
  （uid 0）**提供 binder，所以引擎经它以 **root** 身份跑通（`kmfast fake` 从 root 起步同样成功）。
  标准 adb 模式 Shizuku 则以 shell uid 2000 起步（kmroot 原版测试路径），两者都可。
- 无 Shizuku 时页面显示「Shizuku 不可用」并禁用执行按钮。

---

## 八、已知问题（非阻塞）

1. **16KB 对齐提示**：`libkmfast.so`/`libkmfast61.so` 是 4KB 对齐（`p_align=0x1000`，kmroot 预编译
   引擎的固有属性，无源码可重编）；`libkm612n/libksud/libcsud` 已是 16KB 对齐（`0x4000`）。
   本机 4KB 页，照常运行；Android 对可调试应用弹的「16KB 对齐兼容性」是**提示不是错误**。
   只有将来上 16KB 页设备才需要 kmroot 提供 16KB 对齐引擎。
2. **`getenforce` cosmetic**：引擎内嵌 `ksu_stage.sh` 末尾在 root worker 里调 `getenforce` 报
   `inaccessible or not found`（worker 自身 PATH 问题），只影响最后一行日志；SELinux 已由引擎
   selinux 阶段置 Permissive，`echo 1 > /sys/fs/selinux/enforce` 是直接写、不依赖 getenforce。
3. **ClaudSU 模块接管**：本机已有 ace5u 的上游 `kernelsu`，与 ClaudSU 的 `claudsu` 是两个不同模块名；当前 APK 已把 late-load 入口改为包内 `libcsud.so`，它内嵌 `android15-6.6_claudsu.ko`，应用按 `^claudsu ` 增量判断接管状态。随包模块 vermagic 是 `6.6.111-4k-ge148935a1d48-dirty`，与验证设备 `6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k` 不匹配；获得 OnePlus 对应 kernel build tree、`.config`、headers、`Module.symvers`、`vmlinux` 前，不能把 `late-load rc=0` 当成本机 `claudsu.ko` 已载入。
4. **当前 LKM 构建阻塞**：项目 `kernel/` 是 ClaudSU 模块源，不是 OnePlus OEM 内核树；工作区没有目标构建所需的 `KDIR`、`.config`、headers、`Module.symvers` 或 `vmlinux`。需要先取得与 `6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k` 对应的 OEM kernel source/build artifacts，再运行 `make -C <KDIR> M=<repo>/kernel`，由 `csud` 的 verified-LKM 流程更新嵌入 hash 后重编 APK。
   在干净设备上，匹配的 `claudsu.ko` late-load 成功会显示「ClaudSU 模块：本次新载入（+1）」。

---

## 九、构建

```powershell
$env:JAVA_HOME='C:\Program Files\Microsoft\jdk-21.0.9.10-hotspot'
$env:ANDROID_HOME='C:\Users\User\AppData\Local\Android\Sdk'
cd E:\ClaudSU\full\ClaudSU\manager      # settings.gradle.kts 在这里，不在上一级
& 'D:\gradle-9.6.1\bin\gradle.bat' --no-daemon '-PcsuSkipProvenance' ':app:assembleDebug'
```

`-PcsuSkipProvenance` 跳过 `verifyClaudSuLkm`（内嵌 `libcsud.so` 未做 provenance 校验，
只影响「模块与源码一一对应」的证明，不影响功能）。

产物：`manager\app\build\outputs\apk\debug\ClaudSU_3.6.0-builtin-zygisk.1_32738-debug.apk`。
本次验证对应交付副本 `ClaudSU-3.6.0-temproot-kmroot.apk`，
sha256 `61AAD4FE9924E966AE7B1611C51CA5B600A99E40AB7830FAE96A05733F727DBD`（45,950,530 B）。

通用构建前提（x86-64 主机、`csud` JNI 准备）见 `AGENTS.md` 与 `CLAUDSU_CUSTOMIZATIONS.md`。