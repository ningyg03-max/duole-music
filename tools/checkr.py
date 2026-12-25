#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
校验生成的 R 类是否覆盖库字节码实际引用的全部资源字段。

为什么必须做：
  AAR 的 classes.jar 是**预编译**的，它引用 `androidx.xxx.R$attr.foo` 这类符号。
  我们不用 Gradle，R 类由 aapt2 --extra-packages 生成。
  如果漏了某个字段，编译期不报错（库已编好），运行时走到那行 → NoSuchFieldError。

实现：直接解析 class 文件常量池，找出所有指向 R$xxx 的 fieldref，
      再与生成的 R.java 对账。比逐个 javap 快两个数量级。
"""
import os
import re
import struct
import sys
import zipfile

CONSTANT_Utf8 = 1
CONSTANT_Integer = 3
CONSTANT_Float = 4
CONSTANT_Long = 5
CONSTANT_Double = 6
CONSTANT_Class = 7
CONSTANT_String = 8
CONSTANT_Fieldref = 9
CONSTANT_Methodref = 10
CONSTANT_InterfaceMethodref = 11
CONSTANT_NameAndType = 12
CONSTANT_MethodHandle = 15
CONSTANT_MethodType = 16
CONSTANT_Dynamic = 17
CONSTANT_InvokeDynamic = 18
CONSTANT_Module = 19
CONSTANT_Package = 20


def parse_class_refs(data):
    """返回 {(class_name, field_name)} —— 所有 fieldref，以及 R$xxx 类出现"""
    try:
        if data[:4] != b'\xca\xfe\xba\xbe':
            return set()
        p = 8
        cp_count = struct.unpack('>H', data[p:p + 2])[0]
        p += 2
        cp = {}
        i = 1
        while i < cp_count:
            tag = data[p]
            p += 1
            if tag == CONSTANT_Utf8:
                ln = struct.unpack('>H', data[p:p + 2])[0]
                p += 2
                cp[i] = ('utf8', data[p:p + ln].decode('utf-8', 'replace'))
                p += ln
            elif tag == CONSTANT_Class:
                cp[i] = ('class', struct.unpack('>H', data[p:p + 2])[0])
                p += 2
            elif tag == CONSTANT_Fieldref or tag == CONSTANT_Methodref \
                    or tag == CONSTANT_InterfaceMethodref:
                c, nt = struct.unpack('>HH', data[p:p + 4])
                cp[i] = ('ref', c, nt, tag)
                p += 4
            elif tag == CONSTANT_NameAndType:
                n, d = struct.unpack('>HH', data[p:p + 4])
                cp[i] = ('nat', n, d)
                p += 4
            elif tag == CONSTANT_String:
                cp[i] = ('str', struct.unpack('>H', data[p:p + 2])[0])
                p += 2
            elif tag in (CONSTANT_Integer, CONSTANT_Float):
                cp[i] = ('num', None)
                p += 4
            elif tag in (CONSTANT_Long, CONSTANT_Double):
                cp[i] = ('num', None)
                p += 8
                i += 1
            elif tag in (CONSTANT_MethodHandle,):
                cp[i] = ('mh', None)
                p += 3
            elif tag in (CONSTANT_MethodType, CONSTANT_Module, CONSTANT_Package):
                cp[i] = ('mt', None)
                p += 2
            elif tag in (CONSTANT_Dynamic, CONSTANT_InvokeDynamic):
                cp[i] = ('dyn', None)
                p += 4
            else:
                return set()
            i += 1

        out = set()
        for k, v in cp.items():
            if v[0] != 'ref' or v[3] != CONSTANT_Fieldref:
                continue
            cls = cp.get(v[1])
            nat = cp.get(v[2])
            if not cls or not nat or cls[0] != 'class' or nat[0] != 'nat':
                continue
            cname = cp.get(cls[1])
            fname = cp.get(nat[1])
            if not cname or not fname:
                continue
            full = cname[1]
            out.add((full, fname[1]))
        return out
    except Exception:
        return set()


RV = re.compile(r'^(androidx/[\w/]*?)/R\$(attr|id|dimen|drawable|color|layout|style'
                r'|styleable|string|anim|integer|bool|array|xml|raw|mipmap)$')


def generated_fields(rjava_path):
    fields = set()
    cur = None
    with open(rjava_path, encoding='utf-8') as f:
        for line in f:
            m = re.search(r'class\s+(\w+)\s*\{', line)
            if m:
                cur = m.group(1)
                continue
            m = re.search(r'\s(?:int|int\[\])\s+(\w+)\s*=', line)
            if m and cur:
                fields.add((cur, m.group(1)))
    return fields


def main():
    root = sys.argv[1] if len(sys.argv) > 1 else '.'
    gen = os.path.join(root, 'out', 'gen')
    jars = os.path.join(root, 'work', 'jars')

    # 从 packages.txt 得到 包名 -> 目录
    pkgs = []
    pfile = os.path.join(root, 'libs', 'packages.txt')
    if os.path.exists(pfile):
        with open(pfile) as f:
            pkgs = [l.strip() for l in f if l.strip()]

    missing_total = 0
    checked = 0
    for jar in sorted(os.listdir(jars)):
        if not jar.endswith('.jar'):
            continue
        path = os.path.join(jars, jar)
        refs = set()
        try:
            with zipfile.ZipFile(path) as z:
                for n in z.namelist():
                    if not n.endswith('.class'):
                        continue
                    for full, field in parse_class_refs(z.read(n)):
                        m = RV.match(full)
                        if m:
                            refs.add((m.group(1).replace('/', '.'), m.group(2), field))
        except Exception:
            continue
        if not refs:
            continue

        # 按包归组
        by_pkg = {}
        for pkg, rtype, field in refs:
            by_pkg.setdefault(pkg, set()).add((rtype, field))

        for pkg, need in sorted(by_pkg.items()):
            rjava = os.path.join(gen, *pkg.split('.'), 'R.java')
            if not os.path.exists(rjava):
                print('✗ %-32s 没有生成 R.java（需加入 libs/packages.txt）' % pkg)
                missing_total += len(need)
                continue
            have = generated_fields(rjava)
            miss = need - have
            checked += 1
            if miss:
                missing_total += len(miss)
                print('✗ %-32s 缺 %d 项：%s' % (
                    pkg, len(miss), ', '.join('%s.%s' % x for x in sorted(miss)[:6])))
            else:
                print('✓ %-32s 引用 %d 项全部覆盖' % (pkg, len(need)))

    print()
    if missing_total:
        print('★ %d 个资源字段缺失 → 运行时会 NoSuchFieldError' % missing_total)
        return 1
    print('检查 %d 个包，全部覆盖' % checked)
    return 0


if __name__ == '__main__':
    sys.exit(main())
