#!/bin/sh
# 安装布局自查所需 Pillow 到项目内 .toolchain/python（不污染系统 Python）。
set -e
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TARGET="$ROOT/.toolchain/python"
mkdir -p "$TARGET"
python3 -m pip install --disable-pip-version-check --no-input --upgrade \
    --target "$TARGET" "Pillow==11.3.0"
echo "完成：$TARGET"
