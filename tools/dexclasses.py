#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
列出 dex 里的所有类名（含 R8 混淆后的短名）。

用途：验证某个类是否**真的存在于 dex**。
R8 混淆后类名会变，所以不能拿"类全名在不在字节流里"判断是否被裁 ——
必须解析 dex 的 class_def 表，拿到实际的类名列表。
"""
import struct
import sys
import zipfile


def uleb128(data, p):
    result = 0
    shift = 0
    while True:
        b = data[p]
        p += 1
        result |= (b & 0x7F) << shift
        if not (b & 0x80):
            break
        shift += 7
    return result, p


def dex_classes(data):
    if data[:4] != b'dex\n':
        return []
    string_ids_size, string_ids_off = struct.unpack('<II', data[0x38:0x40])
    type_ids_size, type_ids_off = struct.unpack('<II', data[0x40:0x48])
    class_defs_size, class_defs_off = struct.unpack('<II', data[0x60:0x68])

    # string table
    strings = []
    for i in range(string_ids_size):
        off = struct.unpack('<I', data[string_ids_off + i * 4:
                                     string_ids_off + i * 4 + 4])[0]
        p = off
        _, p = uleb128(data, p)          # utf16 length
        end = data.index(b'\x00', p)
        strings.append(data[p:end].decode('utf-8', 'replace'))

    # type ids
    types = []
    for i in range(type_ids_size):
        idx = struct.unpack('<I', data[type_ids_off + i * 4:
                                     type_ids_off + i * 4 + 4])[0]
        types.append(strings[idx] if idx < len(strings) else '')

    # class defs
    out = []
    for i in range(class_defs_size):
        base = class_defs_off + i * 32
        type_idx = struct.unpack('<I', data[base:base + 4])[0]
        if type_idx < len(types):
            out.append(types[type_idx])
    return out


def main():
    path = sys.argv[1]
    if path.endswith('.apk'):
        with zipfile.ZipFile(path) as z:
            data = z.read('classes.dex')
    else:
        with open(path, 'rb') as f:
            data = f.read()

    classes = dex_classes(data)
    print('dex 内类总数: %d' % len(classes))

    if len(sys.argv) > 2:
        for kw in sys.argv[2:]:
            hits = [c for c in classes if kw in c]
            print('\n匹配 "%s" 的类 %d 个:' % (kw, len(hits)))
            for h in sorted(hits)[:40]:
                print('  ' + h)
    else:
        for c in sorted(classes)[:60]:
            print('  ' + c)


if __name__ == '__main__':
    main()
