# kmroot-reference

本目录存放第三方工具 **kmroot 0.9.4** 的参考材料，**仅供阅读，本应用不执行这里的脚本**。

- `trrun.sh`：kmroot 设备端主流程脚本（2719 行）。它是引擎分派、档案匹配、tracefs 准备、
  ksud/模块入口阶梯、持页守卫的**权威调用契约**。本应用的 Kotlin 实现
  （`manager/app/src/main/java/me/weishu/claudsu/ui/temproot/`）复刻了其中的关键逻辑，并将 6.6 的 `KMENGINE_KSUD` 绑定到包内 `libcsud.so`，
  但没有直接调用此脚本。改动临时 Root 行为前请先对照它。

完整 kmroot 工具（其余引擎、`syms/trsyms.txt`、manager/module）在
`E:\ClaudSU\temp-root\kmroot-0.9.4\`，体积大，未随源码包分发。

出处、内嵌文件哈希、调用契约、档案格式、许可注意事项见 `../../docs/kmroot-PROVENANCE.md`。