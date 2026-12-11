# 月虹「适配大部分机型」到底是什么机制

本轮在本机（OnePlus PLC110 / 一加 Ace 5 至尊版，`6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k`）
上把月虹 1.7.0 的引擎逐个跑了一遍，结论如下。全部是设备实测，不是推断。

## 一、机制不是「运行期自动适配」，是「按构建预置档案」

月虹里两个引擎是两条**不同 CVE** 的链：

| 引擎 | CVE | 依赖 | 本机可行性 |
|---|---|---|---|
| `libghostlock.so` | **CVE-2026-43499**（rtmutex UAF） | 每个内核**构建**一份 profile | **不可用**（见下） |
| `libcve98260.so` | **CVE-2026-98260**（k_itimer UAF） | 每个内核**构建**一份 profile | **可用**（已在本机拿到 uid=0） |

`profiles/ghostlock/` 78 份 + `profiles/ghostkey/` 14 份，一律按 `uname -r` 精确命名。
同一 KMI（`6.6.118-android15-8`）下，`task_struct` 结构偏移跨构建完全一致，但**内核符号偏移逐构建不同**：

```
g93e223c276e7 / gc44b714366cc / g2e6b9c3812c5 / gebdfad32d749
pi_lock     2316  2316  2316  2316     ← 结构偏移，稳定
init_task   34858880 34857664 34726528 34726528   ← 符号偏移，逐构建不同
slide_boot_id 37339672 37335920 37199576 37199576
```

所以「适配大部分机型」= 厂商为每个量产构建各打一份档案，共 92 份。不是运行期算出来的。

## 二、`libextract` 是档案的生产工具，不是运行期适配器

`libextract.so`（2,455,768 B）usage：

```
Extract GhostLock kernel offsets from boot.img / arm64 Image / payload.bin / OTA URL
  --format conf     output flattened GLK profile HOCON
  --analysis        analyse the kernel (family, waiter layout, primitive, route) …
When --kallsyms is omitted, the embedded kallsyms table is recovered from the kernel image itself
```

它从**内核镜像里恢复 kallsyms**。本机实测：

```
$ su -c 'dd if=/dev/block/by-name/boot_a of=boot_a.img bs=1M'   # 67,108,864 B
$ ./extract boot_a.img --analysis
info: kallsyms layout 6.4+ recovered (110445 symbols)
release                 6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k   ← 完全正确
kernel_major            6.6
kernel_family           STRUCT_OFFSETS_6_6 (verified Android family)
kernel_phys_load        0x80000000 (MediaTek DRAM base)
rt_mutex_waiter         lock=0x58 pi_tree=0x28 task=0x50 tree=0x0 wake_state=0x60 ww_ctx=0x68 size=0x70
primitive               unavailable: kernel already fixed the vulnerability:
                        remove_waiter()@0x107b90c never reads current (no mrs sp_el0)
suggested route         select_stack (high)
```

**恢复出来的 110,445 个符号，与 KMRoot 自带的 `syms/trsyms.txt` 行数完全相同（110,445）**，
逐个抽查地址也完全一致：

```
futex_wait             ffffffc0801b6054
core_sys_select        ffffffc0803f786c
tcp_zerocopy_receive   ffffffc080ec5780
ip_mc_source           ffffffc080f0548c
remove_waiter          ffffffc08107b90c   (= _text + 0x107b90c，即 extract 打印的那个地址)
```

→ KMRoot 的 `trsyms.txt` 就是本机这份 kallsyms。两条链的「适配」都是同一件事：
**拿到这台机器内核的符号表，再按 anchor 算偏移。**

## 三、本机为什么跑不了 ghostlock

`extract` 判定 `primitive unavailable`，原因是它反汇编了
`remove_waiter()@_text+0x107b90c`，发现该函数**不再读 `current`（没有 `mrs sp_el0`）**，
即 rtmutex UAF 的修复（CVE-2026-43499）已在本机构建里。这是月虹**自己的工具**给出的结论，
不是我的猜测。`--allow-missing` 也绕不过这道门（照样 exit 1，不产出 conf）。

所以「照搬幽灵锁」在这台机器上做不到 —— 不是缺档案，是漏洞本身已经修了。

## 四、98260 这条链的偏移可以从符号表推导（关键，可推广）

把随包档案的 14 个数逐个对回 `trsyms.txt`，每一个都能表述成「某个符号 + 固定偏移」，
且**偏移是结构体字段差，跨构建稳定**：

| 档案字段 | anchor 符号 | 偏移 | 本机核对 |
|---|---|---|---|
| `timer_link` | `do_timer_create` | `+0xa8` | ✓ |
| `cred_link` | `prepare_creds` | `+0x24` | ✓ |
| `task_link`（blob `+0x100`） | `copy_process` | `+0x140` | ✓ |
| `selinux_link` | `selinux_state` | `+0x0` | ✓ |
| `user_ns` | `init_user_ns` | `+0x0` | ✓ |
| `root_user` | `root_user` | `+0x0` | ✓ |
| `groups` | `init_groups` | `+0x0` | ✓ |
| `ucounts` | `init_ucounts` | `+0x0` | ✓ |

（`page_offset` 由 `calibrate-b` 实测得到，`task_cred` / `task_struct_size` / `cred_uid` /
`kitimer_node` / `kitimer_size` 是结构体偏移，同 KMI 恒定。）

含义：**只要拿到这台机器内核的符号表，就能为任何构建生成 98260 档案** ——
这正是月虹那 92 份预置档案的生成方式，也是「适配大部分机型」的真正可移植部分。

障碍：本机 `/proc/kallsyms` 对 shell 和 root 都返回全 0（`kptr_restrict` 连 root 读都
`Permission denied`），所以**运行期读不到符号表**。唯一无 root 的符号来源是固件里的
`boot.img` / `init_boot.img`（即月虹 UI 的「本地镜像解析」）。

## 五、落地建议（历史记录；最终选择见第六节）

- **A. 先收尾 98260 端到端**：校准已在本机成功（`slide=0x26ca800000`、
  `page_offset=0xffffff7f80000000`、score 126–127/133），提权也曾拿到 `uid=0` 并 fork 出 rootd；
  未验证的只剩「让 ClaudSU 模块接管管理器」。风险：这条链成功后会故意押住被释放的 `k_itimer` slab 页，
  已实测导致过一次内核 panic（`rb_next ← timerqueue_del ← posix_cpu_timers_exit`）。
- **B. 移植「从 boot.img 生成档案」**：在 App 内实现 Android boot 头解析 + 内核解压 +
  kallsyms 表恢复 + 上面 8 个 anchor 的查表，用户选自己固件里的 `boot.img` 即可支持未知构建。
  这是月虹适配机制的真实形态，但 kallsyms 恢复（token 表/markers/relative_base 全套启发式）
  是数百行的独立工作量。
- **C. 折中**：保留 13 份预置档案，增加「导入 `.conf`」入口，让用户自己补构建；
  成本最低，但需要外部有人产出档案。

## 六、最终选择：kmroot 快速引擎（已真机端到端验证）

第五节的 A/B/C 是当时的待定项。**实际落地走了另一条更稳的路**：用户指出「kmroot 可以直接成功」，
实测确认后，临时 Root 页改用 **kmroot 0.9.4 的快速引擎**（`kmfast` 系列），不再用月虹 `libcve98260.so`。

为什么换：

- **同一个漏洞，更安全的生命周期**。kmroot 与月虹 cve98260 利用的都是 CVE-2026-98260（k_itimer UAF），
  但月虹链成功后会 `wait4` 回收子进程，而 `wait4 → release_task → posix_cpu_timers_exit → rb_next`
  会踩到被污染的红黑树 → 内核 panic（本机实测**三次**，签名完全相同，第一次喷洒就能触发）。
  kmroot 的规避方式是**成功/失败都停车、不回收僵尸**（`parking without reap (zombie held)`）。
- **一次点击完成**。`kmfast fake` 自己校准 slide / page_offset、夺 cred 到 `uid=0 euid=0`（全能力）、
  fork worker 跑包内 ClaudSU `csud late-load`，无需单独的 calibrate / exploit / module-takeover 三步。
- **本机 4KB 页**（`getconf PAGESIZE=4096`），kmroot 的 4KB 对齐引擎可直接 exec（此前误判为 16KB 而否掉，已纠正）。

真机结果（2026-11-20，经应用 UI、用包内引擎与包内 `libcsud.so`）：
`prof_13.txt` 精确匹配 → `slide=0x1404c00000` → `child report uid=0 euid=0 … resuid=0/0/0`、
`CapEff=000001ffffffffff` → `late-load rc=0` → 持页停车 → 应用脱管并写 boot_id 守卫。
**临时 root 本体真实成功**；本机已有 ace5u 的上游 `kernelsu`，ClaudSU 模块名是独立的 `claudsu`，应用只按 `^claudsu ` 增量判定。随包 `android15-6.6_claudsu.ko` 的 vermagic 与本机 `6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k` 不匹配，因此精确 ClaudSU 模块接管仍待匹配 LKM。

实现细节、引擎分派契约、档案格式、持页守卫与 panic 机理见 `TEMP-ROOT.md`；
引擎/档案出处与许可注意事项见 `docs/kmroot-PROVENANCE.md`；权威调用脚本参考见 `third_party/kmroot-reference/trrun.sh`。

**第四节的 anchor 推导法仍然有效且可推广**：它是「为未知构建生成档案」的通用方法，
kmroot 的 19 份 `prof_*.txt` 与月虹的 92 份预置档案本质都是这么来的。要给新构建补档案，
仍需该构建的 kallsyms（运行期读不到，只能从固件 `boot.img` 恢复，即 `libextract` 做的事）。