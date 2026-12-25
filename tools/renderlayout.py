#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
把 Android layout XML 渲染成线框图 PNG，用于构建期自查。

为什么需要：
  这十几版里用户报的 UI bug 有一半是布局问题（封面贴边、控件被挤出去、
  页面被上层盖住、白板……）。这些纯逻辑测试一个都测不到，
  全靠"发版 → 用户试 → 用户描述 → 我猜"，每次要用户付一次装机成本。

  这个工具让我在出包前自己"看"一眼：谁在谁上面、谁被挤出屏幕、
  边距有没有对齐。

支持：
  - LinearLayout（vertical/horizontal + weight）
  - FrameLayout（层叠 + gravity）
  - 各种 View 的 margin / padding / 固定尺寸 / wrap_content
  - <include> 展开
  - 文本按字号估算高度
  - 背景色

用法: python3 tools/renderlayout.py <layout.xml> <out.png> [--width 1080 --height 2340]
"""
import argparse
import os
import re
import sys
import xml.etree.ElementTree as ET

from PIL import Image, ImageDraw, ImageFont

A = '{http://schemas.android.com/apk/res/android}'

# 粗略的配色（深色主题）
COLORS = {
    'bg': (11, 11, 15),
    'elev': (28, 28, 30),
    'text': (242, 242, 247),
    'text2': (140, 140, 145),
    'accent': (250, 45, 72),
}


MATCH_PARENT = -1
WRAP_CONTENT = -2


def dim(v, density):
    """解析尺寸，返回 (值, 是不是 match_parent)"""
    if v is None:
        return None, False
    v = str(v).strip()
    if v == 'match_parent' or v == 'fill_parent':
        return MATCH_PARENT, True
    if v == 'wrap_content':
        return WRAP_CONTENT, False
    return dp(v, density), False


def dp(v, density):
    if v is None:
        return None
    v = str(v).strip()
    if v in ('match_parent', 'fill_parent', 'wrap_content'):
        return None
    if v.endswith('dp'):
        return int(float(v[:-2]) * density)
    if v.endswith('dip'):
        return int(float(v[:-3]) * density)
    if v.endswith('sp'):
        return int(float(v[:-2]) * density)
    if v.endswith('px'):
        return int(float(v[:-2]))
    try:
        return int(float(v))
    except ValueError:
        return None


def get(e, name, default=None):
    return e.get(A + name, default)


class Renderer:
    def __init__(self, density=2.75, width=1080, height=2340):
        self.d = density
        self.W = width
        self.H = height
        self.boxes = []      # (x1,y1,x2,y2,label,depth)
        self.warnings = []

    def render(self, root):
        self.layout_linear_child(root, 0, 0, self.W, self.H, 0, vertical=True)
        return self.boxes

    def layout_linear_child(self, e, x, y, w, h, depth, vertical=True):
        """把 e 的子元素按 LinearLayout 的规则摆放"""
        children = list(e)
        if not children:
            return

        # padding 先算，后面估算 wrap_content 要用
        padL = dp(get(e, 'paddingStart') or get(e, 'paddingLeft'), self.d) or 0
        padR = dp(get(e, 'paddingEnd') or get(e, 'paddingRight'), self.d) or 0
        padT = dp(get(e, 'paddingTop'), self.d) or 0
        padB = dp(get(e, 'paddingBottom'), self.d) or 0
        cw0 = w - padL - padR
        ch0 = h - padT - padB

        # 先算固定尺寸子项
        sizes = []
        total_fixed = 0
        total_weight = 0.0
        for c in children:
            if get(c, 'visibility') == 'gone':
                sizes.append(None)
                continue
            lw, lwMatch = dim(get(c, 'layout_width'), self.d)
            lh, lhMatch = dim(get(c, 'layout_height'), self.d)
            wt = float(get(c, 'layout_weight', 0) or 0)
            total_weight += wt
            # ★ 关键：weight>0 且尺寸是 0dp / 0px 时，这个 0 是"占位符"，
            #   表示"按 weight 分配"，不能计入固定高度。
            #   不这么判断的话，remain 会把 weight 子项当成 0 高度，
            #   其它固定元素就全挤在顶部，下面空一大片 —— 正是真机上看到的现象。
            is_weight_slot = (wt > 0)
            if vertical:
                if is_weight_slot:
                    sizes.append(0)                     # 稍后按权重分配
                elif lhMatch:
                    sizes.append(ch0)                   # match_parent：吃满可用高度
                else:
                    if lh is not None and lh > 0:
                        est = lh
                    elif lhMatch:
                        est = ch0
                    else:
                        est = self.natural_height(c, cw0)
                    sizes.append(est)
                    total_fixed += est or 0
            else:
                if is_weight_slot:
                    sizes.append(0)
                elif lwMatch:
                    sizes.append(cw0)
                else:
                    est = lw if lw is not None else self.estimate_width(c, ch0)
                    sizes.append(est)
                    total_fixed += est or 0

        cx = x + padL
        cy = y + padT
        cw = w - padL - padR
        ch = h - padT - padB
        # weight 分配前要先扣掉所有子项的 margin（它们也是真实占用的空间）
        total_margin = 0
        for i, c in enumerate(children):
            if sizes[i] is None:
                continue
            if vertical:
                total_margin += (dp(get(c, 'layout_marginTop'), self.d) or 0) \
                              + (dp(get(c, 'layout_marginBottom'), self.d) or 0)
            else:
                total_margin += (dp(get(c, 'layout_marginStart') or get(c, 'layout_marginLeft'), self.d) or 0) \
                              + (dp(get(c, 'layout_marginEnd') or get(c, 'layout_marginRight'), self.d) or 0)
        remain = (ch if vertical else cw) - total_fixed - total_margin

        for i, c in enumerate(children):
            if sizes[i] is None:
                continue
            wt = float(get(c, 'layout_weight', 0) or 0)
            ml = dp(get(c, 'layout_marginStart') or get(c, 'layout_marginLeft'), self.d) or 0
            mr = dp(get(c, 'layout_marginEnd') or get(c, 'layout_marginRight'), self.d) or 0
            mt = dp(get(c, 'layout_marginTop'), self.d) or 0
            mb = dp(get(c, 'layout_marginBottom'), self.d) or 0

            size = sizes[i]
            if wt > 0 and total_weight > 0 and remain > 0:
                size = int(remain * wt / total_weight)

            if vertical:
                cx2 = cx + ml
                cw2 = cw - ml - mr
                cy += mt
                self.place(c, cx2, cy, cw2, size, depth + 1)
                cy += size + mb
            else:
                cy2 = cy + mt
                cx += ml
                self.place(c, cx, cy2, size, ch - mt - mb, depth + 1)
                cx += size + mr

    def natural_height(self, e, availW):
        """算一个容器的"自然高度"（wrap_content 展开后）"""
        tag = e.tag.split('.')[-1]
        lh, lhMatch = dim(get(e, 'layout_height'), self.d)
        if lhMatch:
            return 0     # match_parent 在 ScrollView 里没有意义，当 0 让调用方决定
        if lh is not None and lh > 0:
            return lh
        if tag in ('TextView', 'EditText', 'Button'):
            return self.estimate_height(e, availW)
        padT = dp(get(e, 'paddingTop'), self.d) or 0
        padB = dp(get(e, 'paddingBottom'), self.d) or 0
        kids = list(e)
        if not kids:
            return self.estimate_height(e, availW)
        vertical = (get(e, 'orientation', 'vertical') != 'horizontal')
        total = padT + padB
        if vertical:
            for c in kids:
                if get(c, 'visibility') == 'gone':
                    continue
                mt = dp(get(c, 'layout_marginTop'), self.d) or 0
                mb = dp(get(c, 'layout_marginBottom'), self.d) or 0
                total += mt + mb + self.natural_height(c, availW)
        else:
            mx = 0
            for c in kids:
                if get(c, 'visibility') == 'gone':
                    continue
                mx = max(mx, self.natural_height(c, availW))
            total += mx
        return max(total, int(8 * self.d))

    def estimate_height(self, e, availW):
        """wrap_content 的高度估算"""
        tag = e.tag.split('.')[-1]
        if tag in ('TextView', 'EditText'):
            sp = dp(get(e, 'textSize'), self.d) or int(14 * self.d)
            txt = get(e, 'text', '') or ''
            # 粗略：一行 = 字号 * 1.35，按可用宽度换行
            per_line = max(1, int((availW - 40) / max(1, sp)))
            lines = max(1, (len(txt) + per_line - 1) // per_line)
            return int(sp * 1.35 * lines)
        if tag in ('View', 'ImageView', 'Space'):
            return 0
        return int(20 * self.d)

    def estimate_width(self, e, availH):
        tag = e.tag.split('.')[-1]
        if tag in ('TextView', 'EditText'):
            sp = dp(get(e, 'textSize'), self.d) or int(14 * self.d)
            return int(len(get(e, 'text', '') or '  ') * sp * 0.6)
        return int(20 * self.d)

    def place(self, e, x, y, w, h, depth):
        tag = e.tag.split('.')[-1]
        if w <= 0 or h <= 0:
            return

        # 越界检查
        if x < 0 or y < 0 or x + w > self.W + 1 or y + h > self.H + 1:
            self.warnings.append(
                '越界: %s  (%d,%d)-(%d,%d)  屏幕 %dx%d'
                % (tag, x, y, x + w, y + h, self.W, self.H))

        label = tag
        if tag in ('TextView', 'EditText'):
            txt = get(e, 'text', '')
            if txt:
                label = '%s "%s"' % (tag, txt[:12])
        elif get(e, 'id'):
            label = '%s #%s' % (tag, get(e, 'id').replace('@+id/', ''))

        self.boxes.append((x, y, x + w, y + h, label, depth, get(e, 'textSize'),
                           get(e, 'visibility')))

        # 容器：继续排子元素
        kids = list(e)
        if not kids:
            return

        if tag == 'LinearLayout':
            vertical = (get(e, 'orientation', 'vertical') != 'horizontal')
            self.layout_linear_child(e, x, y, w, h, depth, vertical)

        elif tag == 'ScrollView':
            # ScrollView 只有一个内容子元素，高度按"内部自然高度"算。
            # 走 estimate_height 会得出极小的值，整块内容被压扁到 1px。
            content = kids[0]
            natural = self.natural_height(content, w)
            lw2, lwMatch2 = dim(get(content, 'layout_width'), self.d)
            cw2 = w if (lwMatch2 or lw2 is None) else max(1, lw2)
            self.place(content, x, y, cw2, natural, depth + 1)

        else:
            # FrameLayout / 自定义容器：层叠，每个子元素占满或按 gravity
            for c in kids:
                if get(c, 'visibility') == 'gone':
                    continue
                lw, lwMatch = dim(get(c, 'layout_width'), self.d)
                lh, lhMatch = dim(get(c, 'layout_height'), self.d)
                cw = w if (lwMatch or lw is None) else max(1, lw)
                ch = h if (lhMatch or lh is None) else max(1, lh)
                g = get(c, 'layout_gravity', '') or ''
                px, py = x, y
                if 'center' in g:
                    px = x + (w - cw) // 2
                    py = y + (h - ch) // 2
                self.place(c, px, py, cw, ch, depth + 1)


def expand_includes(root, res_dir, depth=0):
    """把 <include layout="@layout/x"> 原地替换成被引入文件的根元素"""
    if depth > 6:
        return root
    for parent in list(root.iter()):
        for child in list(parent):
            if child.tag.split('.')[-1] != 'include':
                continue
            layout = get(child, 'layout') or ''
            m = re.match(r'@layout/(\w+)', layout)
            if not m:
                continue
            path = os.path.join(res_dir, 'layout', m.group(1) + '.xml')
            if not os.path.exists(path):
                parent.remove(child)
                continue
            sub = ET.parse(path).getroot()
            expand_includes(sub, res_dir, depth + 1)
            for k, v in child.attrib.items():
                sub.set(k, v)
            idx = list(parent).index(child)
            parent.remove(child)
            parent.insert(idx, sub)
    return root


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('layout')
    ap.add_argument('out')
    ap.add_argument('--width', type=int, default=1080)
    ap.add_argument('--height', type=int, default=2340)
    ap.add_argument('--density', type=float, default=2.75)
    ap.add_argument('--res-dir', default=None, help='用于展开 <include>')
    a = ap.parse_args()

    tree = ET.parse(a.layout)
    root = tree.getroot()
    res_dir = a.res_dir or os.path.join(os.path.dirname(os.path.dirname(a.layout)), '')
    res_dir = os.path.dirname(res_dir) if os.path.basename(res_dir) == 'layout' else res_dir
    if os.path.isdir(os.path.join(res_dir, 'layout')):
        expand_includes(root, res_dir)
    tag = root.tag.split('.')[-1]
    # <merge> 直接展开
    node = root

    r = Renderer(a.density, a.width, a.height)
    if tag == 'merge':
        # <merge> 是为 FrameLayout 准备的：所有子元素从同一原点叠层
        for c in node:
            if get(c, 'visibility') == 'gone':
                continue
            lw, lwMatch = dim(get(c, 'layout_width'), r.d)
            lh, lhMatch = dim(get(c, 'layout_height'), r.d)
            cw = a.width if (lwMatch or lw is None) else max(1, lw)
            ch = a.height if (lhMatch or lh is None) else max(1, lh)
            r.place(c, 0, 0, cw, ch, 0)
    else:
        lw = dp(get(root, 'layout_width'), r.d)
        lh = dp(get(root, 'layout_height'), r.d)
        r.place(node, 0, 0, a.width if lw in (None, -1) else lw,
                a.height if lh in (None, -1) else lh, 0)

    img = Image.new('RGB', (a.width, a.height), COLORS['bg'])
    dr = ImageDraw.Draw(img)

    # 画屏幕边界
    dr.rectangle([0, 0, a.width - 1, a.height - 1], outline=(80, 80, 90))

    for (x1, y1, x2, y2, label, depth, textsize, vis) in r.boxes:
        if vis == 'gone':
            continue
        # 按深度换色，方便看清层级
        palette = [(250, 45, 72), (120, 200, 255), (255, 200, 80),
                   (150, 255, 150), (200, 150, 255)]
        col = palette[depth % len(palette)]
        dr.rectangle([x1, y1, x2, y2], outline=col)
        if (y2 - y1) > 14:
            dr.text((x1 + 3, y1 + 1), label, fill=col)

    out = a.out
    img.save(out)
    print('已渲染:', out)
    if r.warnings:
        print('\n★ 问题:')
        for w in r.warnings:
            print('  -', w)
        return 1
    print('无越界问题')
    return 0


if __name__ == '__main__':
    sys.exit(main())
