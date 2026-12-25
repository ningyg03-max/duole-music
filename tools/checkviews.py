#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
回归守卫：检查 XML 布局里用到的每个自定义 View 是否提供
    public Xxx(Context c, AttributeSet a)
构造函数。

漏掉它 → LayoutInflater 抛 InstantiationException，App 一启动就闪退，
而且编译、打包、签名全都正常通过，只在真机上炸。P2 就栽在这上面。
"""
import glob
import os
import re
import sys

APP = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'app')
bad = 0
checked = set()

for f in glob.glob(os.path.join(APP, 'res', 'layout', '*.xml')):
    s = open(f, encoding='utf-8').read()
    for tag in re.findall(r'<([a-z0-9_.]*com\.minis\.[A-Za-z0-9_.]+)', s):
        checked.add(tag)

for tag in sorted(checked):
    simple = tag.rsplit('.', 1)[-1]
    # 找到对应的源文件
    matches = glob.glob(os.path.join(APP, 'src', '**', simple + '.java'), recursive=True)
    if not matches:
        print('✗ %-32s 找不到源文件' % simple)
        bad += 1
        continue
    src = open(matches[0], encoding='utf-8').read()
    has2 = re.search(r'public\s+%s\s*\(\s*Context\s+\w+\s*,\s*[^)]*AttributeSet'
                     % re.escape(simple), src)
    is_view = re.search(r'class\s+%s\s+extends\s+(View|ViewGroup|FrameLayout|LinearLayout'
                        r'|RelativeLayout|ImageView|TextView)' % re.escape(simple), src)
    if is_view and not has2:
        print('✗ %-32s 缺 (Context, AttributeSet) 构造 —— XML 里用会闪退' % simple)
        bad += 1
    else:
        print('✓ %-32s %s' % (simple, '(Context, AttributeSet) 存在' if has2 else '（非 View 类，跳过）'))

print()
if bad:
    print('%d 个问题' % bad)
    sys.exit(1)
print('全部通过')
