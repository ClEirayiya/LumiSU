---
description: Lesser-known ClaudSU features, such as loading a custom shell rc file for su from /data/adb/csu/.csurc.
---

# Hidden features

## .csurc

By default, `/system/bin/sh` loads `/system/etc/mkshrc`.

You can make su load customized rc file by creating a `/data/adb/csu/.csurc` file.
