#!/bin/sh
# 安装项目自带的轻量 Android 构建/调试工具链到 .toolchain/android-sdk。
# 只包含本仓库需要的 platform/build-tools/platform-tools，不安装 Android Studio。
set -e
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK="$ROOT/.toolchain/android-sdk"
CMDLINE="$SDK/cmdline-tools/latest"
VERSION="${ANDROID_CMDLINE_TOOLS_VERSION:-13114758}"
case "$(uname -s)-$(uname -m)" in
    Darwin-arm64) ZIP="commandlinetools-mac-${VERSION}_latest.zip" ;;
    Darwin-x86_64) ZIP="commandlinetools-mac-${VERSION}_latest.zip" ;;
    Linux-x86_64) ZIP="commandlinetools-linux-${VERSION}_latest.zip" ;;
    *) echo "✗ 未支持的平台：$(uname -s) $(uname -m)" >&2; exit 1 ;;
esac
URL="https://dl.google.com/android/repository/$ZIP"
TMP="$ROOT/.toolchain/sdk-tools.zip"
mkdir -p "$ROOT/.toolchain"
if [ ! -x "$CMDLINE/bin/sdkmanager" ]; then
    echo "下载 Android command-line tools ($ZIP)..."
    curl --fail --location --http1.1 --retry 3 --connect-timeout 20 "$URL" -o "$TMP"
    rm -rf "$SDK/cmdline-tools"
    mkdir -p "$SDK/cmdline-tools"
    unzip -q "$TMP" -d "$SDK/cmdline-tools"
    rm -f "$TMP"
    mv "$SDK/cmdline-tools/cmdline-tools" "$CMDLINE"
fi
JAVA_BIN="${JAVA:-$(command -v java)}"
sdkmanager() {
    "$JAVA_BIN" -Dcom.android.sdklib.toolsdir="$CMDLINE" \
        -cp "$CMDLINE/lib/sdkmanager-classpath.jar" \
        com.android.sdklib.tool.sdkmanager.SdkManagerCli "$@"
}
echo "安装 Android 35 platform / build-tools / platform-tools..."
yes | sdkmanager --sdk_root="$SDK" --licenses >/dev/null || true
sdkmanager --sdk_root="$SDK" \
    "platforms;android-35" "build-tools;35.0.0" "platform-tools"
echo "完成：$SDK"
