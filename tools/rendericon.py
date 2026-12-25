#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
把 vector drawable 里用到的 path 渲染成 PNG 预览。

只支持本图标用到的指令（M/L/C/Q/A/Z + m/a 相对写法不处理），
够用来在打包前肉眼检查形状有没有歪。
"""
import re
import sys
from PIL import Image, ImageDraw


def parse_path(d):
    """把 pathData 拆成 [(cmd, [args]), ...]"""
    tokens = re.findall(r'([MLCQAZmlcqaz])|(-?\d*\.?\d+)', d)
    out = []
    for cmd, num in tokens:
        if cmd:
            out.append([cmd, []])
        elif num and out:
            out[-1][1].append(float(num))
    return out


def arc_points(x0, y0, rx, ry, args):
    """标准 SVG 端点椭圆弧：把 (x0,y0)→(x1,y1) 的弧转成采样点。

    之前用的是"圆心取端点之一"的土办法，只在 90° 圆角处勉强对，
    画正圆时会算成菱形。这里按 SVG 规范算真正的圆心。
    """
    import math
    large, sweep, x1, y1 = args[0], args[1], args[2], args[3]
    if rx == 0 or ry == 0:
        return [(x1, y1)]

    # 端点半径化（规范 F.6.6）
    rx, ry = abs(rx), abs(ry)
    dx2 = (x0 - x1) / 2.0
    dy2 = (y0 - y1) / 2.0
    lam = (dx2 * dx2) / (rx * rx) + (dy2 * dy2) / (ry * ry)
    if lam > 1:
        k = math.sqrt(lam)
        rx *= k
        ry *= k

    num = rx * rx * ry * ry - rx * rx * dy2 * dy2 - ry * ry * dx2 * dx2
    den = rx * rx * dy2 * dy2 + ry * ry * dx2 * dx2
    co = math.sqrt(max(0.0, num / den)) if den != 0 else 0.0
    if large == sweep:
        co = -co
    cxp = co * (rx * dy2 / ry)
    cyp = co * -(ry * dx2 / rx)
    cx = cxp + (x0 + x1) / 2.0
    cy = cyp + (y0 + y1) / 2.0

    def ang(ux, uy, vx, vy):
        dot = ux * vx + uy * vy
        n = math.hypot(ux, uy) * math.hypot(vx, vy)
        if n == 0:
            return 0.0
        a = math.acos(max(-1.0, min(1.0, dot / n)))
        return -a if (ux * vy - uy * vx) < 0 else a

    t1 = ang(1, 0, (dx2 - cxp) / rx, (dy2 - cyp) / ry)
    dt = ang((dx2 - cxp) / rx, (dy2 - cyp) / ry,
             (-dx2 - cxp) / rx, (-dy2 - cyp) / ry)
    if not sweep and dt > 0:
        dt -= 2 * math.pi
    elif sweep and dt < 0:
        dt += 2 * math.pi

    steps = max(10, int(abs(dt) / (math.pi / 24)))
    pts = []
    for i in range(steps + 1):
        a = t1 + dt * i / steps
        pts.append((cx + rx * math.cos(a), cy + ry * math.sin(a)))
    return pts


def render(pathdata, color, stroke=None, stroke_w=0, scale=4):
    """返回 108*scale 尺寸的 RGBA 图层"""
    size = int(108 * scale)
    img = Image.new('RGBA', (size, size), (0, 0, 0, 0))
    dr = ImageDraw.Draw(img)

    subpaths = []
    cur = []
    x = y = 0.0
    start = None
    for cmd, args in parse_path(pathdata):
        c = cmd.upper()
        if c == 'M':
            if cur:
                subpaths.append(cur)
            x, y = args[0], args[1]
            start = (x, y)
            cur = [(x * scale, y * scale)]
        elif c == 'L':
            x, y = args[0], args[1]
            cur.append((x * scale, y * scale))
        elif c == 'C':
            # 三次贝塞尔：采样成折线
            x1, y1, x2, y2, x3, y3 = args
            for i in range(1, 13):
                t = i / 12
                mt = 1 - t
                px = (mt**3 * x + 3*mt**2*t*x1 + 3*mt*t*t*x2 + t**3*x3)
                py = (mt**3 * y + 3*mt**2*t*y1 + 3*mt*t*t*y2 + t**3*y3)
                cur.append((px * scale, py * scale))
            x, y = x3, y3
        elif c == 'Q':
            x1, y1, x2, y2 = args
            for i in range(1, 13):
                t = i / 12
                mt = 1 - t
                px = mt*mt*x + 2*mt*t*x1 + t*t*x2
                py = mt*mt*y + 2*mt*t*y1 + t*t*y2
                cur.append((px * scale, py * scale))
            x, y = x2, y2
        elif c == 'A':
            rx, ry, rot, large, sweep = args[0], args[1], args[2], args[3], args[4]
            x1, y1 = args[5], args[6]
            pts = arc_points(x, y, rx, ry, [large, sweep, x1, y1])
            for p in pts:
                cur.append((p[0] * scale, p[1] * scale))
            x, y = x1, y1
        elif c == 'Z':
            if start:
                cur.append((start[0] * scale, start[1] * scale))
                subpaths.append(cur)
                cur = []
    if cur:
        subpaths.append(cur)

    for sp in subpaths:
        if len(sp) < 3:
            continue
        if stroke:
            dr.line(sp, fill=stroke, width=max(1, int(stroke_w * scale)), joint='curve')
        else:
            dr.polygon(sp, fill=color)
    return img


def render_gradient(pathdata, c0, c1, scale):
    """垂直渐变填充：先画形状做遮罩，再叠渐变"""
    size = int(108 * scale)
    mask = render(pathdata, (255, 255, 255, 255), None, 0, scale)
    grad = Image.new('RGBA', (size, size), (0, 0, 0, 0))
    px = grad.load()
    for y in range(size):
        t = y / max(1, size - 1)
        col = tuple(int(c0[i] + (c1[i] - c0[i]) * t) for i in range(3)) + (255,)
        for x in range(size):
            px[x, y] = col
    out = Image.new('RGBA', (size, size), (0, 0, 0, 0))
    out.paste(grad, (0, 0), mask)
    return out


def hex2rgba(h):
    h = h.lstrip('#')
    if len(h) == 8:
        return tuple(int(h[i:i+2], 16) for i in (2, 4, 6)) + (int(h[0:2], 16),)
    return tuple(int(h[i:i+2], 16) for i in (0, 2, 4)) + (255,)


def main():
    xml = open(sys.argv[1], encoding='utf-8').read()
    # 按文档顺序取出所有 path
    paths = []
    # 按 <path 切块：到下一个 <path 或 </vector> 为止。
    # 不能用 (.*?)(?:/>|</path>) —— 那会被 <aapt:attr .../> 的自闭合斜杠提前截断，
    # 导致 gradient 落在块外（这个坑我踩过）。
    starts = [m.start() for m in re.finditer(r'<path\b', xml)]
    starts.append(xml.rfind('</vector>'))
    for i in range(len(starts) - 1):
        block = xml[starts[i]:starts[i + 1]]
        attrs = dict(re.findall(r'android:(\w+)="([^"]+)"', block))
        gm = re.search(r'<gradient.*?</gradient>', block, re.S)
        if gm:
            cols = re.findall(r'android:color="#([0-9A-Fa-f]{6,8})"', gm.group(0))
            if len(cols) >= 2:
                attrs['gradient'] = cols[0] + ':' + cols[-1]
        if attrs.get('pathData'):
            paths.append(attrs)

    S = 4
    base = Image.new('RGBA', (108 * S, 108 * S), (0, 0, 0, 0))
    for a in paths:
        d = a.get('pathData')
        if not d:
            continue
        fill = a.get('fillColor')
        stroke = a.get('strokeColor')
        sw = float(a.get('strokeWidth', 0))
        layer = None
        if stroke and stroke != '#00000000':
            layer = render(d, None, hex2rgba(stroke), sw, S)
        if attrs_gradient := a.get('gradient'):
            c0, c1 = attrs_gradient.split(':')
            f = render_gradient(d, hex2rgba('#' + c0), hex2rgba('#' + c1), S)
            layer = f if layer is None else Image.alpha_composite(layer, f)
        elif fill and fill != '#00000000':
            f = render(d, hex2rgba(fill), None, 0, S)
            layer = f if layer is None else Image.alpha_composite(layer, f)
        if layer is not None:
            base = Image.alpha_composite(base, layer)

    out = sys.argv[2] if len(sys.argv) > 2 else '/tmp/icon.png'
    base.resize((432, 432), Image.LANCZOS).save(out)
    print('已渲染:', out)


if __name__ == '__main__':
    main()
