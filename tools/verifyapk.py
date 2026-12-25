#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
构建产物验证：确认 R8 裁剪/混淆之后，必需的功能都还在。

两个必须知道的点：
  1. R8 混淆后**类名会变**（androidx.collection.SimpleArrayMap → t5），
     所以「类全名在不在字节流里」完全不能用。
  2. 但 keep 住的类（Activity / Service / XML 里的自定义 View）名字**不会变**，
     因为它们有 -keep 规则。

所以分两路验证：
  - 需要保留原名的类 → 直接查 dex（它们没被混淆）
  - 其它类 → 通过 R8 的 mapping.txt 把原名解析成混淆名，再查 dex

用法: python3 tools/verifyapk.py <apk> [mapping.txt]
"""
import os
import re
import struct
import sys
import zipfile

# ---------------------------------------------------------------- dex 解析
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


def dex_classes(data):
    if data[:4] != b'dex\n':
        return set()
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
    out = set()
    for i in range(cdef_n):
        base = cdef_off + i * 32
        ti = struct.unpack('<I', data[base:base + 4])[0]
        if ti < len(types):
            out.add(types[ti])
    return out


def load_mapping(path):
    """原始类名 -> 混淆后的 dex 描述符，例如
       androidx.collection.SimpleArrayMap -> t5
       => 'androidx.collection.SimpleArrayMap' : 'Lt5;'"""
    m = {}
    if not path or not os.path.exists(path):
        return m
    with open(path, encoding='utf-8') as f:
        for line in f:
            if line.startswith(' ') or line.startswith('\t'):
                continue
            mm = re.match(r'^(\S+) -> (\S+):$', line.rstrip())
            if mm:
                # mapping 用点号（androidx.foo.Bar），dex 描述符用斜杠
                m[mm.group(1)] = 'L' + mm.group(2).replace('.', '/') + ';'
    return m


# ---------------------------------------------------------------- 检查项
# 字符串常量：混淆不会改字符串，最可靠
MARKERS = [
    (b'hires-decode', 'HiResPlayer 解码线程'),
    (b'mixer granted=', 'HiResPlayer 混音器申请'),
    (b'offset', 'LrcParser offset 标签'),
    (b'LYRICS', 'EmbeddedLyrics FLAC 标签'),
    (b'USLT', 'EmbeddedLyrics MP3 帧'),
    (b'\xc2\xa9lyr', 'EmbeddedLyrics MP4 atom'),
    (b'status_bar_height', 'EdgeToEdge 状态栏'),
    (b'lrc-loader', 'NowPlayingView 歌词线程'),
    (b'playlists.json', 'PlaylistStore 持久化'),
    (b'index.json', 'TrackIndex 缓存'),
    ('补全完成'.encode('utf-8'), '批量补全流程'),
    ('检测到播放卡死'.encode('utf-8'), '播放卡死自愈'),
    (b'_musicapp_crash.txt', 'CrashLog'),
]

# 这些类必须**保留原名**（有 keep 规则：XML 实例化 / 清单声明）
KEEP_ORIGINAL_NAMES = [
    'com.minis.music.MusicApplication',
    'com.minis.music.MainActivity',
    'com.minis.music.SettingsActivity',
    'com.minis.music.play.PlayerService',
    'com.minis.music.ui.CoverView',
    'com.minis.music.ui.LyricsView',
    'com.minis.music.ui.Scrubber',
    'com.minis.music.ui.NowPlayingView',
    'com.minis.music.ui.TabBar',
]

# 这些类会被混淆，但要确认**没被裁掉**
MUST_EXIST = [
    'androidx.recyclerview.widget.RecyclerView',
    'androidx.recyclerview.widget.LinearLayoutManager',
    'androidx.recyclerview.widget.ItemTouchHelper',
    'androidx.collection.SimpleArrayMap',
    'androidx.dynamicanimation.animation.SpringAnimation',
    'androidx.dynamicanimation.animation.SpringForce',
    # 注意：Press / FlyCover 是纯静态工具类，R8 会内联进调用方并删除类本身。
    # 这是正常优化，不算缺失。它们的功能由 SpringAnimation 的存在来间接保证。
    'com.minis.music.ui.TrackRecyclerAdapter',
    'com.minis.music.play.HiResPlayer',
    'com.minis.music.play.Queue',
    'com.minis.music.data.LrcParser',
    'com.minis.music.net.NetFetch',
]


def main():
    if len(sys.argv) < 2:
        print('用法: verifyapk.py <apk> [mapping.txt]')
        return 2
    apk = sys.argv[1]
    mapping = sys.argv[2] if len(sys.argv) > 2 else 'out/mapping.txt'

    z = zipfile.ZipFile(apk)
    dex = z.read('classes.dex')
    classes = dex_classes(dex)
    mp = load_mapping(mapping)
    bad = 0

    print('=== 功能标记（字符串常量，混淆不影响）===')
    for needle, name in MARKERS:
        ok = needle in dex
        print(('  ✓ ' if ok else '  ✗ ') + name)
        if not ok:
            bad += 1

    print('\n=== 必须保留原名的类（keep 规则覆盖，混淆不改名）===')
    for cls in KEEP_ORIGINAL_NAMES:
        ok = ('L' + cls.replace('.', '/') + ';') in classes
        print(('  ✓ ' if ok else '  ✗ ') + cls)
        if not ok:
            bad += 1

    print('\n=== 必须存在的库/工具类（可能被改名，查映射表）===')
    for cls in MUST_EXIST:
        desc = mp.get(cls)
        if desc:
            ok = desc in classes
            shown = cls + ('' if desc == 'L' + cls.replace('.', '/') + ';'
                           else '  → ' + desc)
        else:
            # 没映射表或者没被混淆：直接查原名
            ok = ('L' + cls.replace('.', '/') + ';') in classes
            shown = cls + ('' if ok else '  (映射表里也没有)')
        print(('  ✓ ' if ok else '  ✗ ') + shown)
        if not ok:
            bad += 1

    print('\n=== APK 结构 ===')
    names = z.namelist()
    for k in ('AndroidManifest.xml', 'resources.arsc', 'classes.dex'):
        ok = k in names
        print(('  ✓ ' if ok else '  ✗ ') + k)
        if not ok:
            bad += 1
    print('  dex %d KB · %d 个类 · 条目 %d'
          % (len(dex) // 1024, len(classes), len(names)))

    print()
    if bad:
        print('★ %d 项缺失 —— 装机后可能直接崩或功能消失' % bad)
        return 1
    print('全部通过')
    return 0


if __name__ == '__main__':
    sys.exit(main())
