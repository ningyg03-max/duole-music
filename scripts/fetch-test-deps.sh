#!/bin/sh
# 下载单元测试专用依赖（不会进入 APK）。
# 固定版本，避免测试行为随 org.json 更新漂移。
set -e
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$ROOT/test/lib/json.jar"
URL="https://repo1.maven.org/maven2/org/json/json/20240303/json-20240303.jar"
mkdir -p "$(dirname "$DEST")"
if [ -f "$DEST" ] && [ "$(wc -c < "$DEST")" -gt 10000 ]; then
    echo "已存在: $DEST"
    exit 0
fi
TMP="$DEST.tmp"
echo "下载 org.json 20240303..."
curl --fail --location --http1.1 --retry 3 --connect-timeout 15 \
    "$URL" -o "$TMP"
mv "$TMP" "$DEST"
echo "完成: $DEST"
