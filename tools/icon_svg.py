#!/usr/bin/env python3
"""
把 Android VectorDrawable 转成 SVG，再用 ImageMagick 渲染成 PNG 看效果。

为什么需要：tools/rendericon.py 渲染出来的图标是残缺的
（连已上线、真机显示正常的 ic_tab_search 都渲染成半个圆），
不能用来判断图标对不对。这个脚本走标准 SVG 路径，
ImageMagick 的渲染结果是可信的。

只支持 pathData 的 M / L / H / V / C / S / Q / A / Z 及相对形式，
够画我们这几个图标用。
"""
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

ANDROID = '{http://schemas.android.com/apk/res/android}'


def parse_paths(xml_path):
    """返回 [(d, stroke, strokeWidth, fill, lineCap)]"""
    tree = ET.parse(xml_path)
    root = tree.getroot()
    out = []
    for p in root.iter('path'):
        d = p.get(ANDROID + 'pathData', '')
        stroke = p.get(ANDROID + 'strokeColor', 'none')
        fill = p.get(ANDROID + 'fillColor', 'none')
        sw = p.get(ANDROID + 'strokeWidth', '0')
        cap = p.get(ANDROID + 'strokeLineCap', 'butt')
        if not d:
            continue
        out.append({
            'd': d,
            'stroke': 'none' if stroke in (None, '#00000000') else stroke,
            'fill': 'none' if fill in (None, '#00000000') else fill,
            'sw': sw,
            'cap': cap,
        })
    return out


def pathdata_to_svg_d(d):
    """
    Android pathData 与 SVG path 的 d 语法基本一致：
    M/L/H/V/C/S/Q/T/A/Z 及其小写（相对）形式通用。
    需要处理的差异：
      - Android 允许逗号与空格混用（SVG 也允许）
      - 有些图标用 "0.001,0" 这种近似闭合的写法（SVG 同样接受）
    所以这里基本是原样传递，只做一次格式清理。
    """
    d = d.replace('\n', ' ').replace('\t', ' ')
    d = re.sub(r'\s+', ' ', d).strip()
    # 在命令字母两侧补空格，避免 "M4,20L7,13" 这种黏连被某些解析器误读
    d = re.sub(r'([MLHVCSQTAZmlhvcsqtaz])', r' \1 ', d)
    d = re.sub(r'\s+', ' ', d).strip()
    return d


def to_svg(icon_path, size=432):
    paths = parse_paths(icon_path)
    parts = [
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" '
        f'viewBox="0 0 24 24">',
        # 深色底，方便看白色描边（App 是深色主题）
        '<rect width="24" height="24" fill="#1C1C1E"/>',
    ]
    for p in paths:
        d = pathdata_to_svg_d(p['d'])
        attrs = [f'd="{d}"']
        attrs.append(f'stroke="{p["stroke"]}"')
        attrs.append(f'fill="{p["fill"]}"')
        if p['stroke'] != 'none':
            attrs.append(f'stroke-width="{p["sw"]}"')
            attrs.append(f'stroke-linecap="{p["cap"]}"')
            attrs.append('stroke-linejoin="round"')
        parts.append('<path ' + ' '.join(attrs) + '/>')
    parts.append('</svg>')
    return '\n'.join(parts)


def main():
    if len(sys.argv) < 2:
        print('用法: python3 tools/icon_svg.py <drawable.xml> [out.png]')
        return 1
    icon = sys.argv[1]
    out = sys.argv[2] if len(sys.argv) > 2 else '/tmp/icon_check.png'
    svg = to_svg(icon)
    svg_path = '/tmp/_icon_check.svg'
    with open(svg_path, 'w', encoding='utf-8') as f:
        f.write(svg)
    r = subprocess.run(['convert', '-background', 'none', svg_path, out],
                       capture_output=True, text=True)
    if r.returncode != 0:
        print('渲染失败:', r.stderr[:400])
        print('--- SVG ---')
        print(svg[:1200])
        return 1
    print('已渲染:', out)
    return 0


if __name__ == '__main__':
    sys.exit(main())
