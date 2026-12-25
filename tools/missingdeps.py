#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
扫描 dex 里所有「引用了但 dex 里没有」的 androidx 类。

为什么需要：
  手动管理 AndroidX 依赖时，漏一个库的后果是**运行时** NoClassDefFoundError，
  而且一次只崩一个（修好 A 又缺 B）。这个脚本一次把所有缺失都列出来。

用法: python3 tools/missingdeps.py <apk 或 dex>
"""
import struct
import sys
import zipfile


def uleb128(data, p):
    r = 0
    s = 0
    while True:
        b = data[p]
        p += 1
        r |= (b & 0x7F) << s
        if not (b & 0x80):
            break
        s += 7
    return r, p


def parse(data):
    """返回 (类定义集合, 引用到的类型集合)"""
    if data[:4] != b'dex\n':
        return set(), set()
    sid_n, sid_off = struct.unpack('<II', data[0x38:0x40])
    tid_n, tid_off = struct.unpack('<II', data[0x40:0x48])
    cdef_n, cdef_off = struct.unpack('<II', data[0x60:0x68])

    strings = []
    for i in range(sid_n):
        off = struct.unpack('<I', data[sid_off + i * 4:sid_off + i * 4 + 4])[0]
        _, p = uleb128(data, off)
        end = data.index(b'\x00', p)
        strings.append(data[p:end].decode('utf-8', 'replace'))

    types = []
    for i in range(tid_n):
        idx = struct.unpack('<I', data[tid_off + i * 4:tid_off + i * 4 + 4])[0]
        types.append(strings[idx] if idx < len(strings) else '')

    defined = set()
    for i in range(cdef_n):
        base = cdef_off + i * 32
        ti = struct.unpack('<I', data[base:base + 4])[0]
        if ti < len(types):
            defined.add(types[ti])

    referenced = set(t for t in types if t.startswith('L') and t.endswith(';'))
    return defined, referenced


def main():
    if len(sys.argv) < 2:
        print('用法: missingdeps.py <apk|dex>')
        return 2
    path = sys.argv[1]
    if path.endswith('.apk'):
        with zipfile.ZipFile(path) as z:
            data = z.read('classes.dex')
    else:
        with open(path, 'rb') as f:
            data = f.read()

    defined, referenced = parse(data)
    # 除了 androidx 自身，还要检查 kotlin 运行时 ——
    # 很多"新版"AndroidX 库是 Kotlin 写的，会引用 kotlin/jvm/internal/Intrinsics 等。
    # 我们没装 kotlin-stdlib（1.67MB / 949 类），所以要显式检查有没有漏。
    watch = ('Landroidx/', 'Lcom/google/android/material/', 'Lkotlin/')

    missing = set()
    for t in referenced:
        if not t.startswith(watch):
            continue
        if t in defined:
            continue
        missing.add(t)

    print('dex 定义类: %d · 引用类型: %d' % (len(defined), len(referenced)))

    # 单独报告 kotlin 运行时（最容易被忽略的一类）
    kotlin_missing = sorted(t for t in missing if t.startswith('Lkotlin/'))
    if kotlin_missing:
        print('\n★ 缺 kotlin 运行时 %d 个类 —— 有库是 Kotlin 写的！' % len(kotlin_missing))
        print('   要么补 kotlin-stdlib（1.67MB），要么把这些库换成纯 Java 老版本')
        for c in kotlin_missing[:6]:
            print('     ' + c[1:-1].replace('/', '.'))

    if not missing:
        print('✓ 没有缺失的类（含 kotlin）')
        return 0

    by_pkg = {}
    for t in missing:
        cls = t[1:-1].replace('/', '.')
        parts = cls.split('.')
        pkg = '.'.join(parts[:2]) if len(parts) >= 2 else cls
        by_pkg.setdefault(pkg, []).append(cls)

    print('\n★ 缺失 %d 个类：' % len(missing))
    for pkg in sorted(by_pkg):
        print('\n  [%s]  %d 个' % (pkg, len(by_pkg[pkg])))
        for c in sorted(by_pkg[pkg])[:8]:
            print('     ' + c)
        if len(by_pkg[pkg]) > 8:
            print('     ... 还有 %d 个' % (len(by_pkg[pkg]) - 8))
    return 1


if __name__ == '__main__':
    sys.exit(main())
