#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
从 aapt2 的符号表为 AndroidX 库生成 R.java。

为什么需要这一步：
  AAR 里的 classes.jar **不含 R 类**，字节码用符号引用
  `androidx/recyclerview.R$attr.recyclerViewStyle`。
  AGP 构建时会按最终合并后的资源 ID 生成这些 R 类，我们不用 Gradle
  就得自己造 —— 否则编译期找不到符号，或者运行时资源 ID 全错。

输入：
  --symbols  symbols.txt   aapt2 link --output-text-symbols 的产物
                          格式：`int attr alpha 0x7f010000`
  --rtext    libs/rv/R.txt  AAR 自带的 R.txt
                          格式：`int attr alpha 0x0`（ID 是占位）
  --package  androidx.recyclerview
  --out      out/gen

输出：<out>/<package 路径>/R.java
"""
import argparse
import os
import sys


def parse_symbols(path):
    """(type, name) -> id(int)"""
    table = {}
    with open(path, encoding='utf-8') as f:
        for line in f:
            parts = line.split()
            if len(parts) < 4 or parts[0] != 'int':
                continue
            rtype, name, val = parts[1], parts[2], parts[3]
            try:
                table[(rtype, name)] = int(val, 16)
            except ValueError:
                continue
    return table


def parse_rtext(path):
    """返回 [(type, name), ...]，保持 AAR 里的出现顺序"""
    out = []
    with open(path, encoding='utf-8') as f:
        for line in f:
            parts = line.split()
            if len(parts) < 3 or parts[0] != 'int':
                continue
            out.append((parts[1], parts[2]))
    return out


def gen(package, entries, out_dir, indent='    '):
    by_type = {}
    for (rtype, name), rid in entries:
        by_type.setdefault(rtype, []).append((name, rid))

    lines = []
    lines.append('/* 由 tools/genr.py 生成，请勿手改 */')
    lines.append('package %s;' % package)
    lines.append('')
    lines.append('public final class R {')
    for rtype in sorted(by_type):
        lines.append('%spublic static final class %s {' % (indent, rtype))
        for name, rid in sorted(by_type[rtype], key=lambda x: x[0]):
            lines.append('%s%spublic static final int %s = 0x%08x;'
                         % (indent, indent, name, rid))
        lines.append('%s}' % indent)
    lines.append('}')

    path = os.path.join(out_dir, *package.split('.'))
    os.makedirs(path, exist_ok=True)
    with open(os.path.join(path, 'R.java'), 'w', encoding='utf-8') as f:
        f.write('\n'.join(lines) + '\n')
    return sum(len(v) for v in by_type.values())


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--symbols', required=True)
    ap.add_argument('--rtext', required=True)
    ap.add_argument('--package', required=True)
    ap.add_argument('--out', required=True)
    a = ap.parse_args()

    sym = parse_symbols(a.symbols)
    wanted = parse_rtext(a.rtext)

    resolved = []
    missing = 0
    for rtype, name in wanted:
        rid = sym.get((rtype, name))
        if rid is None:
            missing += 1
            continue
        resolved.append(((rtype, name), rid))

    if not resolved:
        print('✗ %s 没有找到任何可生成的资源' % a.package)
        return 1

    n = gen(a.package, resolved, a.out)
    print('✓ %-30s %d 项%s' % (a.package, n,
                               ('（%d 项查不到）' % missing) if missing else ''))
    return 0


if __name__ == '__main__':
    sys.exit(main())
