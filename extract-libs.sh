#!/bin/sh
# 把 libs/ 里的 AAR / JAR 展开成可用形态：
#   libs/work/jars/*.jar   —— 编译期 classpath + d8 输入
#   libs/work/res/<name>/  —— 待合并的库资源目录
#
# 为什么不用 Gradle：
#   Gradle + AGP 要 ~1GB 下载、常驻 daemon 吃 1~2GB 内存，
#   在 PRoot 沙箱里构建一次要几分钟且容易被打断。
#   而 AAR 本质就是个 zip，展开后手动喂给 javac / d8 / aapt2 完全可行（已实测）。
set -e
ROOT="$(cd "$(dirname "$0")" && pwd)"
LIB="$ROOT/libs"
[ -d "$LIB" ] || LIB="$ROOT"
WORK="$ROOT/work"

rm -rf "$WORK"
mkdir -p "$WORK/jars" "$WORK/res"

python3 - "$LIB" "$WORK" <<'PY'
import sys, zipfile, os

lib, work = sys.argv[1], sys.argv[2]
aars, jars = [], []
for name in sorted(os.listdir(lib)):
    if name.endswith('.aar'):
        aars.append(name)
    elif name.endswith('.jar'):
        jars.append(name)

# 1) 纯 JAR 直接拷
for j in jars:
    src = os.path.join(lib, j)
    dst = os.path.join(work, 'jars', j)
    with open(src, 'rb') as f, open(dst, 'wb') as g:
        g.write(f.read())
    print('jar  %-32s %d KB' % (j, os.path.getsize(dst) // 1024))

# 2) AAR 里的 classes.jar + res/
for a in aars:
    stem = a[:-4]
    with zipfile.ZipFile(os.path.join(lib, a)) as z:
        names = z.namelist()
        if 'classes.jar' in names:
            data = z.read('classes.jar')
            dst = os.path.join(work, 'jars', stem + '.jar')
            with open(dst, 'wb') as g:
                g.write(data)
            print('aar  %-32s %d KB' % (a, len(data) // 1024))
        res_prefix = 'res/'
        has_res = any(n.startswith(res_prefix) and not n.endswith('/') for n in names)
        if has_res:
            z.extractall(os.path.join(work, 'res', stem),
                         [n for n in names if n.startswith(res_prefix)])
            # 有的 AAR 资源在 <stem>/res/，有的在 <stem>/res 直接下
            print('     res -> %s' % stem)
PY

echo
echo "jars:"; ls "$WORK/jars" | tr '\n' ' '; echo
echo "res:";  ls "$WORK/res" 2>/dev/null | tr '\n' ' '; echo
