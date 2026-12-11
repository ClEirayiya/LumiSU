# 隠し機能

## .csurc

デフォルトでは `/system/bin/sh` は `/system/etc/mkshrc` を読み込みます。

`/data/adb/csu/.csurc` ファイルを作成することで、カスタマイズした rc ファイルを su に読み込ませられます。