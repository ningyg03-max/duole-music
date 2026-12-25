#!/bin/sh
# 统一测试入口：把所有测试套件编译并跑一遍。
#
# 为什么需要：build.sh 只做构建和布局自查，从来不跑单测 ——
# 之前的测试都是手动一条条跑的，改完代码很容易忘记跑。
# 这个脚本让"跑一遍全部测试"变成一条命令。
#
# 用法：sh tests/run.sh
#   sh tests/run.sh Analytics   只跑名字含 Analytics 的套件

set -e
cd "$(dirname "$0")/.."

JAVAC=${JAVAC:-/usr/lib/jvm/java-17-openjdk/bin/javac}
JAVA=${JAVA:-/usr/lib/jvm/java-17-openjdk/bin/java}
ANDROID_JAR=/opt/tools/android.jar
# org.json 在 android.jar 里是空桩（调用即抛 Stub!），
# 需要真实实现来测 JSON 序列化。放在 android.jar 前面才生效。
JSON_JAR=/var/minis/shared/dsdash/lib/json.jar

OUT=build/tests
rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/suites"

FILTER="$1"

echo "=========================================="
echo " 编译被测源码"
echo "=========================================="
# 编译"能在 JVM 里跑"的部分。ui 包也编进来 ——
# 部分测试只调用 LyricsView / Fade 的静态方法（纯计算），
# 类加载不碰 View 就不会触发 android.jar 的 Stub!。
# 注意 play 包只挑纯逻辑的类，HiResPlayer/PlayerService 依赖 Android 服务，不编。
ANDROIDX=$(ls work/jars/*.jar 2>/dev/null | tr '\n' ':')
$JAVAC -J-Xmx700m -encoding UTF-8 -nowarn -cp "$ANDROID_JAR:$ANDROIDX" -d "$OUT/classes" \
    app/src/com/minis/music/data/*.java \
    app/src/com/minis/music/play/Queue.java \
    app/src/com/minis/music/play/PcmGain.java \
    app/src/com/minis/music/play/HiResPlayer.java \
    app/src/com/minis/music/ui/LyricsView.java \
    app/src/com/minis/music/ui/Fade.java \
    app/src/com/minis/music/util/*.java \
    app/src/com/minis/music/net/*.java 2>"$OUT/classes.log" || {
        echo "  ✗ 被测源码编译失败"
        head -8 "$OUT/classes.log" | sed 's/^/      /'
        exit 1
    }
echo "  ✓ 编译完成"

echo ""
echo "=========================================="
echo " 运行测试"
echo "=========================================="

TOTAL_PASS=0
TOTAL_FAIL=0
SUITES=0
SKIPPED=0
FAILED_LIST=""

for f in test/*Test.java; do
    name=$(basename "$f" .java)

    if [ -n "$FILTER" ]; then
        case "$name" in
            *"$FILTER"*) ;;
            *) continue ;;
        esac
    fi

    dir="$OUT/suites/$name"
    mkdir -p "$dir"

    if ! $JAVAC -J-Xmx400m -encoding UTF-8 -nowarn \
            -cp "$ANDROID_JAR:$OUT/classes:$JSON_JAR" \
            -d "$dir" "$f" 2>"$dir/compile.log"; then
        echo "  ✗ $name 编译失败"
        head -5 "$dir/compile.log" | sed 's/^/      /'
        TOTAL_FAIL=$((TOTAL_FAIL + 1))
        FAILED_LIST="$FAILED_LIST $name(compile)"
        continue
    fi

    # JSON 库放在 android.jar 前面，否则会用到 stub
    output=$($JAVA -cp "$dir:$JSON_JAR:$OUT/classes:$ANDROID_JAR" "$name" 2>&1) || true
    last=$(echo "$output" | tail -1)

    case "$last" in
        *"跳过"*)
            printf "  - %-22s %s\n" "$name" "$last"
            SKIPPED=$((SKIPPED + 1))
            ;;
        *"失败 0"*)
            pass=$(echo "$last" | sed 's/.*通过 \([0-9]*\).*/\1/')
            TOTAL_PASS=$((TOTAL_PASS + pass))
            printf "  ✓ %-22s %s\n" "$name" "$last"
            ;;
        *)
            TOTAL_FAIL=$((TOTAL_FAIL + 1))
            FAILED_LIST="$FAILED_LIST $name"
            printf "  ✗ %-22s %s\n" "$name" "$last"
            echo "$output" | grep -E '^  X' | head -5 | sed 's/^/      /'
            ;;
    esac
    SUITES=$((SUITES + 1))
done

echo ""
echo "=========================================="
echo " $SUITES 个套件 · 通过 $TOTAL_PASS 项断言 · 失败 $TOTAL_FAIL 个套件 · 跳过 $SKIPPED"
if [ $TOTAL_FAIL -gt 0 ]; then
    echo " 失败:$FAILED_LIST"
    echo "=========================================="
    exit 1
fi
echo "=========================================="
