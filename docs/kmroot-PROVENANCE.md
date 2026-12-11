# kmroot 引擎与档案：出处、契约与许可注意

本文件记录临时 Root 特性所用第三方引擎/档案的来源、调用契约与 redistribution 注意事项。
功能实现见 `../TEMP-ROOT.md`，选型经过见 `../MONTH-RAIN-ROUTE.md`。

## 一、来源

- 工具：**kmroot 0.9.4**（Android 包名 `com.km.kmroot`，versionCode 216，minSdk 30 / targetSdk 34）。
- 本机参考材完整目录：`E:\ClaudSU\temp-root\kmroot-0.9.4\`
  - `engines/`：15 个预编译引擎（约 10 MB）。
  - `profiles/`：21 份档案（`prof_00..prof_18.txt` + `trprofile_pkh110/pkj110.txt`）。
  - `syms/`：`trsyms.txt`（本机 kallsyms，110,445 行，约 15 MB）等。
  - `scripts/`：`trrun.sh`（设备端主流程，2719 行，权威调用契约）+ `trslide.sh` + 备份。该脚本原始变量名仍称 `KSUD`，但本应用在 6.6 路径把它绑定到 ClaudSU 的 `libcsud.so`。
  - `manager/`、`module/`：kmroot 自己的管理器与模块。
- 月虹 1.7.0 参考材（另一条链，已弃用）：`E:\ClaudSU\temp-root\yuehong-1.7.0\`。

> 源码交接包**只内嵌了构建必需的 3 个引擎 + 19 份档案 + `trrun.sh` 参考**（见下）。
> 完整 kmroot 工具（其余引擎、`syms/`、manager/module）体积大，未随源码包分发，按上述路径取用。

## 二、已内嵌进本仓库的文件（构建输入）

`manager/app/src/main/jniLibs/arm64-v8a/`：

| 文件 | 字节 | SHA-256 | 用途 |
|---|---|---|---|
| `libkmfast.so` | 299728 | `B7113F6AA0FF0FAC1623F9337DE0FA982F31ED6EFA8170A20B4FF5BAD6FE7F8A` | 6.6 快速引擎 |
| `libkmfast61.so` | 310160 | `7AFF7283D3DBA3CB09A7EF1C003B7ADCF95948ABCA6DC69D7C3A0DC8FCF8936B` | 6.1 快速引擎 |
| `libkm612n.so` | 442120 | `D9AD79AA2D45432C8D6F2CFF85CA5555E7F64DC1B00441251409DA4DC9AD7899` | 6.12+ 引擎 |

`manager/app/src/main/assets/temproot/profiles/`：19 份 `prof_00.txt … prof_18.txt`（kmroot 原样复制）。

`third_party/kmroot-reference/trrun.sh`（153048 B，SHA-256
`BE0463D06A8FBB625164DEEA43827151A7B2650C7F49BB07391A7490E11440A3`）：
kmroot 设备端主流程脚本，**仅作调用契约参考**，本应用不执行它（应用用 Kotlin 复刻了其中的分派/守卫逻辑）。

> 注：APK 打包时 Gradle 会 strip 这些 `.so`（如 `libkm612n.so` 在 APK 内为 442112 B），
> 上表是 jniLibs 里未 strip 的原始字节与哈希。

## 三、许可 / redistribution 注意（务必先确认）

- kmroot 是**第三方工具**，其引擎是**无源码的预编译二进制**。本仓库内嵌它们是为了让管理器能离线构建/运行，
  **但 kmroot 本身的 redistribution 许可未在参考材中明确**。对外分发本源码包或 APK 前，
  请先确认 kmroot 作者是否允许再分发这些二进制；若不允许，应改为运行时由用户自行放置引擎，
  或取得授权。档案（`prof_*.txt`）是数据文件，`trrun.sh` 是脚本，同样按 kmroot 的许可对待。
- 本仓库其余部分 fork 自 KernelSU（GPL-2.0），许可与署名见 `../CLAUDSU_CUSTOMIZATIONS.md` 与 `../LICENSE`。
  内嵌的第三方二进制不改变 KernelSU 部分的许可，但整体分发需同时满足两者。

## 四、调用契约（与 `trrun.sh` 一致）

第一个参数是**模式名** `fake`（不是命令）。环境变量按内核版本不同：

| 内核 | 引擎 | profile | ksud | 包名 | kmi | 钉核 |
|---|---|---|---|---|---|---|
| 6.6 | kmfast | `KMENGINE_PROFILE` | `KMENGINE_KSUD=libcsud.so` | `KMENGINE_KSU_PKG=me.weishu.claudsu` | — | 自钉核 |
| 6.1 | kmfast61 | `TIMEROOT_PROFILE` | `TIMEROOT_KSUD` | `TIMEROOT_KSU_PKG` | — | 自钉核 |
| 6.12+ | km612n | —（自带机型表） | `KM612N_KSUD` | `KM612N_MANAGER_PKG` | `KM612N_KMI` | `taskset 4` |

- `KMENGINE_NOSEL` / `TIMEROOT_NOSEL`：置 1 跳过 selinux 阶段；kmroot 仅在 `/sdcard/kmroot-nosel`
  存在时设，本实现默认不设。
- `fake` 模式必须给档案（6.6/6.1），否则 `fake cred write failed -- parking without reap`。
  裸调用（无参数）自带内建表但只给 real uid=0、euid 仍 2000、无能力，**不是可用 root**，本实现不用。
- `fake` 模式本质是一次性 root 命令执行器：内嵌 `ksu_stage.sh` 用 `$KSUD` 跑
  `late-load --kmi <kmi> --allow-shell --package-name <pkg>`。本实现把 `KMENGINE_KSUD` 指向包内 ClaudSU `libcsud.so`，而不是通用 kmroot `libksud.so`；后者绑定上游 `me.weishu.kernelsu`，不能让 `me.weishu.claudsu` 管理器接管。`libcsud.so` 内嵌对应 KMI 的 `{kmi}_claudsu.ko`。
- 成功/失败都以 `parking without reap (zombie held)` / `fake cred page held` 收尾 → 应用脱管，**绝不 kill**。

## 五、档案格式

扁平 `key=value`，首行 `release=`，次行 `model=`（可选），其余为 hex 偏移：

```
release=<uname -r>
model=<机型列表，逗号分隔>
timer_link=0x…      cred_link=0x…      selinux_link=0x…
user_ns=0x…         root_user=0x…      groups=0x…        ucounts=0x…
task_cred=0x820     cred_ucounts=0x90  kitimer_node=0x78 task_alloc=0x12c0
page_offset=0x…
```

- **没有 `task_link`**：kmfast 靠 `cred_link` 低位（`site_low`）反查分配调用点。
  （`task_link` 是已弃用的月虹 cve98260 framed-blob 的字段，不要混用。）
- `prof_11` 另含 `init_cred`。`trprofile_pkh110/pkj110.txt` 是**慢链**格式（`=` 两侧有空格），本实现未采用。
- 应用只允许**精确匹配**（release 全等或 git commit 前 10 位相同）执行；同版本不同 commit 显示但拦下。

## 六、为未知构建生成档案（可推广方法）

8 个字段可表述成「锚点符号 + 固定偏移」，偏移是结构体字段差、跨构建稳定（详见 `../MONTH-RAIN-ROUTE.md` 第四节）：

| 字段 | anchor | 偏移 |
|---|---|---|
| timer_link | `do_timer_create` | +0xa8 |
| cred_link | `prepare_creds` | +0x24 |
| selinux_link | `selinux_state` | +0x0 |
| user_ns | `init_user_ns` | +0x0 |
| root_user | `root_user` | +0x0 |
| groups | `init_groups` | +0x0 |
| ucounts | `init_ucounts` | +0x0 |
| （月虹 blob 的 task_link） | `copy_process` | +0x140 |

`page_offset` 由引擎自校准实测；`task_cred`/`task_alloc`/`kitimer_node`/`cred_ucounts` 是结构体偏移，同 KMI 恒定。

**前提是该构建的 kallsyms**。本机 `/proc/kallsyms` 对 shell 和 root 都返回全 0
（`kptr_restrict` 连 root 读都 Permission denied），运行期读不到。唯一无 root 来源是固件
`boot.img`/`init_boot.img`：月虹的 `libextract.so` 能从内核镜像恢复 kallsyms（本机恢复 110,445 个符号，
与 kmroot `syms/trsyms.txt` 逐位一致）。要给新构建补档案：取该构建 boot.img → 恢复 kallsyms →
按上表 anchor 算偏移 → 写成 `prof_NN.txt` 放进 assets。`trsyms.txt` 在
`E:\ClaudSU\temp-root\kmroot-0.9.4\syms\trsyms.txt`（本机这份，约 15 MB，未随源码包分发）。