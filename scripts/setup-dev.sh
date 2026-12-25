#!/bin/sh
# 一次准备本机所需的全部开发依赖（都放在项目内，不改系统环境）。
set -e
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
sh "$ROOT/scripts/setup-android-sdk.sh"
sh "$ROOT/scripts/fetch-test-deps.sh"
sh "$ROOT/scripts/setup-python-deps.sh"
echo "开发环境准备完成。"
