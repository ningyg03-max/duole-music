#!/bin/sh
# 跨机器工具链探测。由 build.sh / tests/run.sh 通过 `. "$ROOT/toolchain.sh"` 引入。
#
# 所有路径都可显式覆盖；未覆盖时优先兼容旧环境 /opt/tools，再查找
# ANDROID_SDK_ROOT / ANDROID_HOME / macOS 默认 Android SDK / 项目内 .toolchain。

if [ -z "${ROOT:-}" ]; then
    ROOT="$(cd "$(dirname "$0")" && pwd)"
fi

_toolchain_fail() {
    echo "✗ $1" >&2
    exit 1
}

_latest_path() {
    python3 - "$@" <<'PY'
import glob, re, sys
items = []
for pat in sys.argv[1:]:
    items.extend(glob.glob(pat))
if not items:
    raise SystemExit(1)
def key(s):
    return [int(x) if x.isdigit() else x.lower() for x in re.split(r'(\d+)', s)]
print(max(items, key=key))
PY
}

resolve_java() {
    if [ -n "${JAVA:-}" ] && [ -n "${JAVAC:-}" ]; then
        [ -x "$JAVA" ] || _toolchain_fail "JAVA 不可执行：$JAVA"
        [ -x "$JAVAC" ] || _toolchain_fail "JAVAC 不可执行：$JAVAC"
    elif [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
        JAVA="$JAVA_HOME/bin/java"
        JAVAC="$JAVA_HOME/bin/javac"
    elif [ -x /usr/lib/jvm/java-17-openjdk/bin/java ]; then
        JAVA=/usr/lib/jvm/java-17-openjdk/bin/java
        JAVAC=/usr/lib/jvm/java-17-openjdk/bin/javac
    elif command -v java >/dev/null 2>&1 && command -v javac >/dev/null 2>&1; then
        JAVA="$(command -v java)"
        JAVAC="$(command -v javac)"
    else
        _toolchain_fail "找不到 Java。请设置 JAVA_HOME，或把 java/javac 加入 PATH"
    fi
    if [ -z "${KEYTOOL:-}" ]; then
        _java_dir=$(dirname "$JAVA")
        if [ -x "$_java_dir/keytool" ]; then
            KEYTOOL="$_java_dir/keytool"
        elif command -v keytool >/dev/null 2>&1; then
            KEYTOOL="$(command -v keytool)"
        fi
    fi
    export JAVA JAVAC KEYTOOL
}

resolve_android_sdk() {
    if [ -n "${ANDROID_SDK_ROOT:-}" ] && [ -d "$ANDROID_SDK_ROOT" ]; then
        SDK="$ANDROID_SDK_ROOT"
    elif [ -n "${ANDROID_HOME:-}" ] && [ -d "$ANDROID_HOME" ]; then
        SDK="$ANDROID_HOME"
    elif [ -d "$ROOT/.toolchain/android-sdk" ]; then
        SDK="$ROOT/.toolchain/android-sdk"
    elif [ -d "$HOME/Library/Android/sdk" ]; then
        SDK="$HOME/Library/Android/sdk"
    elif [ -d "/opt/android-sdk" ]; then
        SDK=/opt/android-sdk
    else
        SDK=""
    fi
    export SDK
}

resolve_android_jar() {
    if [ -n "${ANDROID_JAR:-}" ]; then
        [ -f "$ANDROID_JAR" ] || _toolchain_fail "ANDROID_JAR 不存在：$ANDROID_JAR"
        export ANDROID_JAR
        return 0
    fi
    if [ -f /opt/tools/android.jar ]; then
        ANDROID_JAR=/opt/tools/android.jar
    else
        resolve_android_sdk
        if [ -n "$SDK" ]; then
            ANDROID_JAR=$(_latest_path "$SDK/platforms/android-*/android.jar" || true)
        fi
    fi
    [ -n "${ANDROID_JAR:-}" ] && [ -f "$ANDROID_JAR" ] || \
        _toolchain_fail "找不到 android.jar。请设置 ANDROID_JAR 或 ANDROID_SDK_ROOT"
    export ANDROID_JAR
}

resolve_build_tools() {
    AAPT2_BIN="${AAPT2_BIN:-}"
    AAPT2_PREFIX="${AAPT2_PREFIX:-}"
    if [ -z "$AAPT2_BIN" ] && [ -n "${AAPT2:-}" ]; then
        AAPT2_BIN="$AAPT2"
    fi
    if [ -z "$AAPT2_BIN" ]; then
        if [ -x /opt/tools/aapt2_x86_64 ] && [ -x /usr/bin/qemu-x86_64 ]; then
            AAPT2_PREFIX=/usr/bin/qemu-x86_64
            AAPT2_BIN=/opt/tools/aapt2_x86_64
        else
            resolve_android_sdk
            if [ -n "$SDK" ]; then
                AAPT2_BIN=$(_latest_path "$SDK/build-tools/*/aapt2" || true)
            fi
            if [ -z "$AAPT2_BIN" ] && command -v aapt2 >/dev/null 2>&1; then
                AAPT2_BIN="$(command -v aapt2)"
            fi
        fi
    fi
    if [ -z "${D8_JAR:-}" ]; then
        if [ -f /opt/tools/d8/d8.jar ]; then
            D8_JAR=/opt/tools/d8/d8.jar
        else
            resolve_android_sdk
            if [ -n "$SDK" ]; then D8_JAR=$(_latest_path "$SDK/build-tools/*/lib/d8.jar" || true); fi
        fi
    fi
    if [ -z "${APKSIGNER_JAR:-}" ]; then
        if [ -f /opt/tools/apksigner.jar ]; then
            APKSIGNER_JAR=/opt/tools/apksigner.jar
        else
            resolve_android_sdk
            if [ -n "$SDK" ]; then APKSIGNER_JAR=$(_latest_path "$SDK/build-tools/*/lib/apksigner.jar" || true); fi
        fi
    fi
    if [ -z "${ZIPALIGN_BIN:-}" ]; then
        if [ -z "${ZIPALIGN_PY:-}" ] && [ -f /opt/tools/zipalign.py ]; then
            ZIPALIGN_PY=/opt/tools/zipalign.py
        fi
        if [ -z "${ZIPALIGN_PY:-}" ]; then
            resolve_android_sdk
            if [ -n "$SDK" ]; then ZIPALIGN_BIN=$(_latest_path "$SDK/build-tools/*/zipalign" || true); fi
        fi
    fi
    [ -n "${AAPT2_BIN:-}" ] || _toolchain_fail "找不到 aapt2。请设置 AAPT2_BIN 或安装 Android SDK build-tools"
    if [ -z "${D8_JAR:-}" ] || [ ! -f "$D8_JAR" ]; then _toolchain_fail "找不到 d8.jar。请设置 D8_JAR 或安装 Android SDK build-tools"; fi
    if [ -z "${APKSIGNER_JAR:-}" ] || [ ! -f "$APKSIGNER_JAR" ]; then _toolchain_fail "找不到 apksigner.jar。请设置 APKSIGNER_JAR 或安装 Android SDK build-tools"; fi
    if { [ -z "${ZIPALIGN_BIN:-}" ] || [ ! -x "$ZIPALIGN_BIN" ]; } && { [ -z "${ZIPALIGN_PY:-}" ] || [ ! -f "$ZIPALIGN_PY" ]; }; then
        _toolchain_fail "找不到 zipalign。请设置 ZIPALIGN_BIN 或 ZIPALIGN_PY"
    fi
    export AAPT2_BIN AAPT2_PREFIX D8_JAR APKSIGNER_JAR ZIPALIGN_BIN ZIPALIGN_PY
}

resolve_signing() {
    KS_ALIAS="${DOULE_KS_ALIAS:-}"
    KS_PASS="${DOULE_KS_PASS:-}"
    if [ -n "${DOULE_KEYSTORE:-}" ]; then
        KEYSTORE="$DOULE_KEYSTORE"
        [ -f "$KEYSTORE" ] || _toolchain_fail "DOULE_KEYSTORE 不存在：$KEYSTORE"
        KS_ALIAS="${KS_ALIAS:-duolemusic}"
    elif [ -f /opt/tools/duole.keystore ]; then
        KEYSTORE=/opt/tools/duole.keystore
        KS_ALIAS="${KS_ALIAS:-duolemusic}"
    else
        KEYSTORE="$ROOT/.toolchain/debug.keystore"
        KS_ALIAS="${KS_ALIAS:-androiddebugkey}"
        KS_PASS="${KS_PASS:-android}"
    fi
    if [ -z "$KS_PASS" ] && [ -f "$ROOT/.kspass" ]; then
        KS_PASS=$(cat "$ROOT/.kspass")
    fi
    if [ -z "$KS_PASS" ]; then
        _toolchain_fail "缺少签名密码：设置 DOULE_KS_PASS，或在项目根放 .kspass"
    fi
    if [ ! -f "$KEYSTORE" ]; then
        [ -n "${KEYTOOL:-}" ] || _toolchain_fail "需要 keytool 来生成本地开发签名"
        mkdir -p "$(dirname "$KEYSTORE")"
        "$KEYTOOL" -genkeypair -keystore "$KEYSTORE" -storepass "$KS_PASS" \
            -keypass "$KS_PASS" -alias "$KS_ALIAS" -keyalg RSA -keysize 2048 \
            -validity 10000 -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1 || \
            _toolchain_fail "生成本地开发签名失败：$KEYSTORE"
    fi
    export KEYSTORE KS_ALIAS KS_PASS
}

resolve_test_json() {
    if [ -n "${JSON_JAR:-}" ]; then
        [ -f "$JSON_JAR" ] || _toolchain_fail "JSON_JAR 不存在：$JSON_JAR"
    elif [ -f /var/minis/shared/dsdash/lib/json.jar ]; then
        JSON_JAR=/var/minis/shared/dsdash/lib/json.jar
    elif [ -f "$ROOT/test/lib/json.jar" ]; then
        JSON_JAR="$ROOT/test/lib/json.jar"
    elif [ -f "$HOME/.m2/repository/org/json/json/20240303/json-20240303.jar" ]; then
        JSON_JAR="$HOME/.m2/repository/org/json/json/20240303/json-20240303.jar"
    else
        _toolchain_fail "找不到测试用 org.json jar。运行 sh scripts/fetch-test-deps.sh，或设置 JSON_JAR"
    fi
    export JSON_JAR
}

resolve_androidx_jars() {
    if [ -n "${ANDROIDX_JARS:-}" ]; then
        [ -d "$ANDROIDX_JARS" ] || _toolchain_fail "ANDROIDX_JARS 不存在：$ANDROIDX_JARS"
        return 0
    fi
    ANDROIDX_JARS="$ROOT/work/jars"
    if [ ! -d "$ANDROIDX_JARS" ] || ! ls "$ANDROIDX_JARS"/*.jar >/dev/null 2>&1; then
        sh "$ROOT/extract-libs.sh" >/dev/null 2>&1 || _toolchain_fail "展开 libs/*.aar 失败"
    fi
    export ANDROIDX_JARS
}
