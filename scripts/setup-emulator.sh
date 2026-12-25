#!/bin/sh
# 安装 Codex / 本机无界面模拟测试所需的 Android Emulator 和完整 AOSP 镜像。
# 注意：模拟器用于应用逻辑与生命周期验证，不能替代三星 S26 Ultra 的音频硬件测试。
set -e
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK="$ROOT/.toolchain/android-sdk"
CMDLINE="$SDK/cmdline-tools/latest"
if [ ! -x "$SDK/platform-tools/adb" ]; then
    echo "请先运行 sh scripts/setup-dev.sh" >&2
    exit 1
fi
case "$(uname -m)" in
    arm64|aarch64) ABI=arm64-v8a ;;
    x86_64|amd64) ABI=x86_64 ;;
    *) echo "未支持的 CPU 架构：$(uname -m)" >&2; exit 1 ;;
esac
JAVA_BIN="${JAVA:-$(command -v java)}"
sdkmanager() {
    "$JAVA_BIN" -Dcom.android.sdklib.toolsdir="$CMDLINE" \
        -cp "$CMDLINE/lib/sdkmanager-classpath.jar" \
        com.android.sdklib.tool.sdkmanager.SdkManagerCli "$@"
}
avdmanager() {
    "$JAVA_BIN" -Dcom.android.sdkmanager.toolsdir="$CMDLINE" \
        -cp "$CMDLINE/lib/avdmanager-classpath.jar" \
        com.android.sdklib.tool.AvdManagerCli "$@"
}
yes | sdkmanager --sdk_root="$SDK" --licenses >/dev/null || true
sdkmanager --sdk_root="$SDK" "emulator" "system-images;android-35;default;$ABI"
AVD_NAME=duole_api35_full
export ANDROID_AVD_HOME="$ROOT/.toolchain/avd"
mkdir -p "$ANDROID_AVD_HOME"
if ! avdmanager list avd | grep -q "Name: $AVD_NAME"; then
    printf 'no\n' | avdmanager create avd -n "$AVD_NAME" \
        -k "system-images;android-35;default;$ABI" --force
fi
echo "完成。启动命令："
echo "  ANDROID_AVD_HOME=\"$ANDROID_AVD_HOME\" \"$SDK/emulator/emulator\" -avd $AVD_NAME -no-window -no-audio -no-snapshot -gpu swiftshader_indirect"
