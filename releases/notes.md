## LumiSU 1.0.33-test

版本代号 1000033，内核版本代码 32743。本次改动：修复所有模块的 WebUI 都打不开、只报 Module asset not found 的问题——
路径包含检查不再用管理器自己的 UID 去 realpath 只有 root 才能遍历的 /data/adb/modules/<id>/webroot，改由 root shell 解析并校验真实路径，目录穿越与指向外部的符号链接仍被拒绝；
同时补上经真实资源路由的回归测试。内核模块与守护进程随新源码指纹重编，管理器测试 71 个 suite / 449 个用例全部通过。

### 校验

version_code: 1000033
sha256: 255a653e91e65ffc8df90a69ec731ab409ced4a2b6f03c0a0d11cfcb20eafe42
size: 10563609
