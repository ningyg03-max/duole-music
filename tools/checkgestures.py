#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
回归守卫：检查 GestureDetector 的接法是否正确。

踩过的坑：把 gd.onTouchEvent(e) 的返回值直接当 OnTouchListener 的返回值。
ACTION_DOWN 时 GestureDetector 返回 false（因为 onDown 默认返回 false 且
我们没有覆盖它），View 就收不到后续事件 —— 单击、双击、滑动全部失效，
而且不报任何错。

规则：OnTouchListener 里调用 GestureDetector 后必须无条件 return true。
"""
import glob
import os
import re
import sys

APP = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'app')
bad = 0
found = 0

for f in glob.glob(os.path.join(APP, 'src', '**', '*.java'), recursive=True):
    src = open(f, encoding='utf-8').read()
    if 'GestureDetector' not in src:
        continue
    found += 1
    name = os.path.basename(f)

    # 找 "return xxx.onTouchEvent(e);" 这种写法
    for m in re.finditer(r'return\s+(\w+)\.onTouchEvent\(\s*\w+\s*\)\s*;', src):
        print('✗ %-24s 第 %d 行：OnTouchListener 直接 return %s.onTouchEvent()'
              % (name, src[:m.start()].count('\n') + 1, m.group(1)))
        print('   → ACTION_DOWN 会返回 false，后续事件全丢，手势失效。必须无条件 return true')
        bad += 1

    # 检查是否有 setOnTouchListener 却没有无条件 return true
    for m in re.finditer(r'setOnTouchListener\(', src):
        tail = src[m.start():m.start() + 900]
        if not re.search(r'return\s+true\s*;', tail):
            print('✗ %-24s setOnTouchListener 里没看到 return true'
                  % name)
            bad += 1

    if bad == 0:
        print('✓ %-24s 手势接法正常' % name)

print()
if found == 0:
    print('没有找到 GestureDetector 用法')
if bad:
    print('%d 个问题' % bad)
    sys.exit(1)
print('全部通过')
