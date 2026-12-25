#!/bin/sh
# 本地音乐 App 构建脚本
#
# 用法: sh build.sh [版本后缀]
#
# 有 libs/*.aar 时自动启用 AndroidX（不需要 Gradle）：
#   libs/ 里的 AAR/JAR 会被展开 → javac classpath → d8 输入
#   库资源与 app 资源一起交给 aapt2 link 合并
#   aapt2 的最终符号表用来生成各库的 R.java（AAR 里不含 R 类）
#
# 没有 libs/ 内容时退化为纯 framework 构建，跟以前一样。
set -e

ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"
SUFFIX="${1:-p9}"
if [ -d "$ROOT/.toolchain/python" ]; then
    PYTHONPATH="$ROOT/.toolchain/python${PYTHONPATH:+:$PYTHONPATH}"
    export PYTHONPATH
fi
APP="$ROOT/app"
OUT="$ROOT/out"
LIBW="$ROOT/work"

# 路径均可由环境变量覆盖；兼容旧 /opt/tools，也支持标准 Android SDK。
. "$ROOT/toolchain.sh"
resolve_java
resolve_android_jar
resolve_build_tools
resolve_signing
APKSIGNER="$APKSIGNER_JAR"
run_aapt2() {
    if [ -n "${AAPT2_PREFIX:-}" ]; then
        "$AAPT2_PREFIX" "$AAPT2_BIN" "$@"
    else
        "$AAPT2_BIN" "$@"
    fi
}

# ---------------------------------------------------------------- 0. 内存预检
#
# 沙箱没有独立内存配额，直接用设备剩余内存。R8 打包要 ~1.2GB，
# 不够时会被系统 OOM killer 杀掉（表现为 "signal 9" 或进程无响应，
# 而不是一条看得懂的报错）。所以先检查、先提示，别硬跑来浪费几分钟。
#
# 需要多少：
#   R8（有 libs 时）：约 1.2GB
#   d8（无 libs）：   约 600MB
NEED_MB=1200
if [ -d "$ROOT/libs" ] && ls "$ROOT/libs"/*.aar >/dev/null 2>&1; then
    NEED_MB=1200
else
    NEED_MB=600
fi

if [ -r /proc/meminfo ]; then
    AVAIL_MB=$(awk '/MemAvailable:/ {printf "%d", $2/1024}' /proc/meminfo 2>/dev/null || echo 0)
    SWAP_USED=$(awk '/SwapTotal:/ {t=$2} /SwapFree:/ {f=$2} END {printf "%d", (t-f)/1024}' /proc/meminfo 2>/dev/null || echo 0)
    echo "[0/7] 内存预检：可用 ${AVAIL_MB}MB / 需要 ${NEED_MB}MB（swap 已用 ${SWAP_USED}MB）"
else
    AVAIL_MB=99999
    SWAP_USED=0
    echo "[0/7] 内存预检：非 Linux 环境，跳过 /proc/meminfo 检查"
fi

if [ "$AVAIL_MB" -lt "$NEED_MB" ]; then
    echo ""
    echo "!! 内存不足，已中止（避免被系统 OOM 杀掉后什么都看不到）。"
    echo "   当前可用 ${AVAIL_MB}MB，本次构建需要 ${NEED_MB}MB。"
    echo ""
    echo "   怎么解决："
    echo "   1. 关掉手机上其他 App（尤其是浏览器、相机、微信这类吃内存的）"
    echo "   2. 等几秒让系统回收，然后重跑本脚本"
    echo "   3. 如果 swap 已用超过 8GB，说明整机内存长期紧张，建议重启手机"
    echo ""
    echo "   只想跳过检查（不推荐，可能被 OOM 杀掉）："
    echo "     SKIP_MEM_CHECK=1 sh build.sh p10"
    echo ""
    if [ "${SKIP_MEM_CHECK:-0}" != "1" ]; then
        exit 1
    fi
    echo "   （已按 SKIP_MEM_CHECK=1 继续）"
fi

USE_LIBS=0
if [ -d "$ROOT/libs" ] && ls "$ROOT/libs"/*.aar >/dev/null 2>&1; then
    USE_LIBS=1
fi

# 库的解压产物与资源 zip 缓存，避免每次重建
LIBJARS="$LIBW/jars"
LIBRES="$ROOT/work/libreszip"

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/res"

# ---------------------------------------------------------------- 1. 库
if [ "$USE_LIBS" = "1" ]; then
    echo "[1/7] 展开 AndroidX 库"
    if [ ! -d "$LIBJARS" ]; then
        sh "$ROOT/extract-libs.sh" > /dev/null 2>&1 || {
            echo "!! extract-libs.sh 失败"; exit 1; }
    fi
    mkdir -p "$LIBRES"
    for d in "$LIBW"/res/*/; do
        [ -d "$d" ] || continue
        name=$(basename "$d")
        target="$LIBRES/$name.zip"
        src="$d/res"
        [ -d "$src" ] || src="$d"
        if [ ! -f "$target" ] || [ -n "$(find "$src" -newer "$target" 2>/dev/null | head -1)" ]; then
            run_aapt2 compile --dir "$src" -o "$target" 2>/dev/null || true
        fi
    done
    # 空壳 jar 检查：Kotlin Multiplatform 版的 androidx 库（如 annotation:1.7.1、
    # collection:1.4.0）jar 里只有 .knm 元数据、一个 .class 都没有。
    # 编译能过（我们没直接引它的类），但运行时 NoClassDefFoundError。
    # 这一步能在构建期就把它们揪出来。
    python3 - "$LIBJARS" <<'PY'
import os, sys, zipfile
d = sys.argv[1]
bad = []
total = 0
for f in sorted(os.listdir(d)):
    if not f.endswith('.jar'):
        continue
    total += 1
    try:
        with zipfile.ZipFile(os.path.join(d, f)) as z:
            n = len([x for x in z.namelist() if x.endswith('.class')])
    except Exception:
        n = 0
    if n == 0:
        bad.append(f)
if bad:
    print('!! 这些 jar 里没有任何 class（多是 Kotlin Multiplatform 版本，请换纯 Java 版）：')
    for b in bad:
        print('     ' + b)
    sys.exit(1)
print('      %d 个 jar 全部有 class' % total)
PY
    [ $? -ne 0 ] && { echo "!! 空壳 jar，已中止"; exit 1; }
    echo "      $(ls "$LIBJARS" | wc -l) 个 jar, $(ls "$LIBRES"/*.zip 2>/dev/null | wc -l) 个资源包"
else
    echo "[1/7] 纯 framework 模式（libs/ 为空）"
fi

# ---------------------------------------------------------------- 2. app 资源
echo "[2/7] aapt2 compile (app)"
run_aapt2 compile --dir "$APP/res" -o "$OUT/res/res.zip"

# ---------------------------------------------------------------- 3. link
echo "[3/7] aapt2 link (+R.java + 符号表)"
if [ "$USE_LIBS" = "1" ]; then
    # --extra-packages:让 aapt2 按最终资源 ID 为每个 AndroidX 包生成 R.java，
    # 包含 styleable 数组（AAR 的 classes.jar 里没有 R 类，必须这样补）。
    # 路径可能含空格，因此用 positional parameters 组装参数，禁止未加引号的 $VAR 拼接。
    EXTRA=$(tr '\n' ':' < "$ROOT/libs/packages.txt" 2>/dev/null | sed 's/::*/:/g; s/:$//; s/^://')
    set -- -o "$OUT/base.apk" \
        -I "$ANDROID_JAR" \
        --manifest "$APP/AndroidManifest.xml" \
        --java "$OUT/gen" \
        --extra-packages "$EXTRA" \
        --output-text-symbols "$OUT/symbols.txt" \
        --min-sdk-version 26 --target-sdk-version 34 \
        --auto-add-overlay \
        "$OUT/res/res.zip"
    for f in "$LIBRES"/*.zip; do
        [ -f "$f" ] && set -- "$@" "$f"
    done
    run_aapt2 link "$@"
else
    run_aapt2 link -o "$OUT/base.apk" \
        -I "$ANDROID_JAR" \
        --manifest "$APP/AndroidManifest.xml" \
        --java "$OUT/gen" \
        --min-sdk-version 26 --target-sdk-version 34 \
        --auto-add-overlay \
        "$OUT/res/res.zip"
fi

# ---------------------------------------------------------------- 4. 库 R 类
echo "[4/7] 库 R 类已由 aapt2 --extra-packages 生成"
find "$OUT/gen" -name 'R.java' | sed 's|.*/gen/|      |'

# ---------------------------------------------------------------- 5. javac
echo "[5/7] javac"
CP=""
if [ "$USE_LIBS" = "1" ]; then
    CP=$(ls "$LIBJARS"/*.jar 2>/dev/null | tr '\n' ':')
fi
python3 - "$APP/src" "$OUT/gen" "$OUT/sources.txt" <<'PY'
import pathlib, sys
paths = []
for root in sys.argv[1:3]:
    paths.extend(str(p) for p in sorted(pathlib.Path(root).rglob('*.java')))
with open(sys.argv[3], 'w', encoding='utf-8') as f:
    for p in paths:
        f.write('"' + p.replace('\\', '\\\\').replace('"', '\\"') + '"\n')
PY
"$JAVAC" -source 8 -target 8 -nowarn -encoding UTF-8 \
    -bootclasspath "$ANDROID_JAR" -cp "$CP" -d "$OUT/classes" @"$OUT/sources.txt" 2>&1 \
    | grep -v "^Note:" || true

if [ ! -f "$OUT/classes/com/minis/music/MainActivity.class" ]; then
    echo "!! javac 失败，检查上面的报错"
    exit 1
fi

# ---------------------------------------------------------------- 6. dex
# 用 R8 而不是 d8：R8 会做 tree-shaking + 混淆，dex 从 1.8MB 压到 ~0.3MB。
# 不用 Gradle 的话没人帮我们写 keep 规则，所以 proguard-rules.txt 里要
# 把 Activity / Service / 自定义 View 全部 keep 住（它们靠 XML 反射实例化）。
# SKIP_R8=1 时用 d8（不裁剪、不混淆），包大 3 倍但快得多，
# 适合"只想快速验证改动"的场景。正式出包仍走 R8。
if [ "$USE_LIBS" = "1" ] && [ "${SKIP_R8:-0}" != "1" ]; then
    echo "[6/7] R8 (shrink + minify) -> classes.dex"
    rm -rf "$OUT/r8out"; mkdir -p "$OUT/r8out"
    python3 - "$ROOT" "$OUT/classes" "$LIBJARS" "$OUT/r8-inputs.txt" <<'PY'
import os, pathlib, sys
root = sys.argv[1]
items = sorted(str(p) for p in pathlib.Path(sys.argv[2]).rglob('*.class'))
items += sorted(str(p) for p in pathlib.Path(sys.argv[3]).glob('*.jar'))
with open(sys.argv[4], 'w', encoding='utf-8') as f:
    for p in items:
        f.write(os.path.relpath(p, root) + '\n')
PY
    "$JAVA" -Xmx1500m -cp "$D8_JAR" com.android.tools.r8.R8 \
        --release --min-api 26 --lib "$ANDROID_JAR" \
        --pg-conf "$ROOT/proguard-rules.txt" \
        --pg-map-output "$OUT/mapping.txt" \
        --output "$OUT/r8out" @"$OUT/r8-inputs.txt" 2>&1 | grep -v 'Warning: Resource' || true
    cp "$OUT/r8out/classes.dex" "$OUT/classes.dex"
else
    echo "[6/7] d8 -> classes.dex$([ "${SKIP_R8:-0}" = "1" ] && echo "（跳过 R8）")"
    # ★ d8 也必须把依赖 jar 一起传进去，否则 androidx.* 不会进 dex，
    #   运行时 XML 里 inflate RecyclerView 会 ClassNotFoundException ——
    #   表现就是"一闪而过"直接闪退（用户装过一次 d8 版就踩到了）。
    python3 - "$ROOT" "$OUT/classes" "$LIBJARS" "$USE_LIBS" "$OUT/d8-inputs.txt" <<'PY'
import os, pathlib, sys
root = sys.argv[1]
items = sorted(str(p) for p in pathlib.Path(sys.argv[2]).rglob('*.class'))
if sys.argv[4] == '1':
    items += sorted(str(p) for p in pathlib.Path(sys.argv[3]).glob('*.jar'))
with open(sys.argv[5], 'w', encoding='utf-8') as f:
    for p in items:
        f.write(os.path.relpath(p, root) + '\n')
PY
    "$JAVA" -Xmx1500m -cp "$D8_JAR" com.android.tools.r8.D8 \
        --min-api 26 --lib "$ANDROID_JAR" --output "$OUT" @"$OUT/d8-inputs.txt"
fi
ls -la "$OUT/classes.dex" | awk '{print "      " $5 " 字节"}'

# ---------------------------------------------------------------- 7. 打包签名
echo "[7/7] 打包 + zipalign + 签名"
python3 - "$OUT" <<'PY'
import sys, zipfile, shutil, os
out = sys.argv[1]
shutil.copy(os.path.join(out, 'base.apk'), os.path.join(out, 'withdex.apk'))
with zipfile.ZipFile(os.path.join(out, 'withdex.apk'), 'a', zipfile.ZIP_DEFLATED) as z:
    z.write(os.path.join(out, 'classes.dex'), 'classes.dex')
PY
if [ -n "${ZIPALIGN_BIN:-}" ]; then
    "$ZIPALIGN_BIN" -f 4 "$OUT/withdex.apk" "$OUT/aligned.apk" > /dev/null
else
    python3 "$ZIPALIGN_PY" "$OUT/withdex.apk" "$OUT/aligned.apk" > /dev/null
fi

NAME="DuoleMusic-${SUFFIX}.apk"
"$JAVA" -jar "$APKSIGNER" sign \
    --ks "$KEYSTORE" --ks-pass pass:$KS_PASS --key-pass pass:$KS_PASS \
    --ks-key-alias $KS_ALIAS \
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
    --out "$OUT/$NAME" "$OUT/aligned.apk"

"$JAVA" -jar "$APKSIGNER" verify "$OUT/$NAME" && echo "签名 OK"

# 产物自检：R8 裁剪后必需功能是否还在（编译期看不出来，只有这一步能抓）
if [ -f "$ROOT/tools/verifyapk.py" ]; then
    echo "--- 产物自检 ---"
    if ! python3 "$ROOT/tools/verifyapk.py" "$OUT/$NAME" "$OUT/mapping.txt" > "$OUT/verify.log"; then
        tail -20 "$OUT/verify.log"
        echo "!! 产物自检失败"
        exit 1
    fi
    tail -4 "$OUT/verify.log"
    # 缺失依赖扫描：手动管依赖时最容易漏库，漏了就是运行时 NoClassDefFoundError。
    echo "--- 缺失依赖 ---"
    if ! python3 "$ROOT/tools/missingdeps.py" "$OUT/$NAME" > "$OUT/missingdeps.log"; then
        tail -20 "$OUT/missingdeps.log"
        echo "!! 缺失依赖检查失败"
        exit 1
    fi
    tail -12 "$OUT/missingdeps.log"

    # 硬检查：dex 里必须真有 androidx 的类。
    # d8 分支曾经漏传依赖 jar，导致包能装、一开就 ClassNotFoundException 闪退。
    #
    # ⚠️ 不能一律按原类名查：R8 会混淆没被 keep 住的类
    #    （SimpleArrayMap → t5）。所以只在没有 mapping.txt（即 d8 未混淆）时
    #    才按名字严格查；R8 版只查被 proguard 规则 keep 住、名字必然保留的类。
    echo "--- 依赖是否真的进包 ---"
    python3 - "$OUT/$NAME" "$OUT/mapping.txt" <<'PY'
import os, sys, zipfile
d = zipfile.ZipFile(sys.argv[1]).read('classes.dex')
minified = os.path.exists(sys.argv[2])
need = [b'Landroidx/recyclerview/widget/RecyclerView;']
if not minified:
    # 未混淆版：连内部实现类也应该在
    need.append(b'Landroidx/collection/SimpleArrayMap;')
missing = [n.decode() for n in need if n not in d]
if missing:
    print('  !! dex 里缺关键类：' + ', '.join(missing))
    print('  !! 说明依赖 jar 没进 dex，装上去会闪退')
    sys.exit(1)
print('  ✓ RecyclerView 已在 dex 中' + ('（R8 混淆版，其余类名已改变）' if minified else ''))
PY

    # 布局自查：把每个 layout 渲染成线框图，检查越界。
    # 这一层的 bug（控件被挤出屏幕、层级遮挡、边距不对）纯逻辑测试测不到，
    # 以前只能靠用户装机反馈。
    echo "--- 布局自查 ---"
    mkdir -p "$OUT/layouts"
    if ! python3 -c 'import PIL' >/dev/null 2>&1; then
        echo "  !! 缺少 Pillow，无法生成布局线框图。运行 sh scripts/setup-python-deps.sh"
        exit 1
    fi
    for f in "$APP"/res/layout/*.xml; do
        n=$(basename "$f" .xml)
        # 布局线框图是启发式检查：列出可疑越界，但不让未经真机验证的估算阻断构建。
        python3 "$ROOT/tools/renderlayout.py" "$f" "$OUT/layouts/$n.png" \
                --width 1080 --height 2340 > "$OUT/layouts/$n.log" 2>&1 || true
        cat "$OUT/layouts/$n.log" | sed "s/^/  [$n] /"
    done
    echo "      线框图: $OUT/layouts/（越界问题会在上面列出）"
fi

ls -la "$OUT/$NAME"
echo
echo "产出: $OUT/$NAME"
