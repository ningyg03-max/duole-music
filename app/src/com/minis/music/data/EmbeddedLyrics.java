package com.minis.music.data;

import java.io.File;
import java.io.FileInputStream;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;

/**
 * 从音频文件里读内嵌歌词。Android 的 MediaMetadataRetriever 没有歌词的 key，
 * 所以只能自己解析容器。
 *
 * 支持:
 *   FLAC   —— VORBIS_COMMENT 块里的 LYRICS / UNSYNCEDLYRICS / LYRIC
 *   MP3    —— ID3v2 的 USLT 帧（未同步歌词）
 *   M4A/MP4 —— ©lyr atom
 *
 * 全部只读，不修改文件。任何异常都当成"没有歌词"，不影响播放。
 */
public final class EmbeddedLyrics {

    private static final int MAX_TAG_BYTES = 4 * 1024 * 1024;   // 标签区上限，防坏文件读爆内存

    private EmbeddedLyrics() {}

    /** 读内嵌歌词；没有返回 null */
    public static String read(String path) {
        if (path == null) return null;
        String lower = path.toLowerCase();
        try {
            if (lower.endsWith(".flac")) {
                return fromFlac(path);
            } else if (lower.endsWith(".mp3")) {
                return fromMp3(path);
            } else if (lower.endsWith(".m4a") || lower.endsWith(".mp4")
                    || lower.endsWith(".aac")) {
                return fromMp4(path);
            }
        } catch (Throwable ignored) {
            // 坏文件 / 格式不符，都当没有歌词
        }
        return null;
    }

    /**
     * SAF 版：从 content:// 读内嵌歌词。
     *
     * 原有实现用 RandomAccessFile 任意 seek —— SAF 只能拿流，不能随机访问。
     * 但 FLAC 的 VORBIS_COMMENT 和 MP3 的 ID3v2 都在文件**头部**，
     * 顺序读前若干 MB 就够（ID3 也可能在尾部，这里取头部即可覆盖绝大多数）。
     */
    public static String readSaf(android.content.Context ctx, String uri) {
        if (uri == null || uri.length() == 0) return null;
        byte[] head = com.minis.music.util.SafFs.readAll(ctx, uri, 4 * 1024 * 1024);
        if (head == null || head.length < 8) return null;
        try {
            if (head[0] == 'f' && head[1] == 'L' && head[2] == 'a' && head[3] == 'C') {
                return flacFromBytes(head);
            }
            if (head[0] == 'I' && head[1] == 'D' && head[2] == '3') {
                return id3FromBytes(head);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 顺序解析 FLAC 元数据块（在内存里走，不需要 seek） */
    private static String flacFromBytes(byte[] d) {
        int pos = 4;
        while (pos + 4 <= d.length) {
            int header = d[pos] & 0xFF;
            boolean last = (header & 0x80) != 0;
            int type = header & 0x7F;
            int size = ((d[pos + 1] & 0xFF) << 16)
                    | ((d[pos + 2] & 0xFF) << 8) | (d[pos + 3] & 0xFF);
            int body = pos + 4;
            if (body + size > d.length) break;
            if (type == 4) {          // VORBIS_COMMENT
                byte[] block = new byte[size];
                System.arraycopy(d, body, block, 0, size);
                String r = parseVorbisComment(block);
                if (r != null) return r;
            }
            pos = body + size;
            if (last) break;
        }
        return null;
    }

    /** 顺序解析 ID3v2 帧（在内存里走） */
    private static String id3FromBytes(byte[] d) {
        int major = d[3] & 0xFF;
        int size = ((d[6] & 0x7F) << 21) | ((d[7] & 0x7F) << 14)
                | ((d[8] & 0x7F) << 7) | (d[9] & 0x7F);
        int start = 10;
        if ((d[5] & 0x40) != 0 && d.length > 10) {
            // 有扩展头，跳过
            int ext = ((d[10] & 0x7F) << 21) | ((d[11] & 0x7F) << 14)
                    | ((d[12] & 0x7F) << 7) | (d[13] & 0x7F);
            start += 4 + ext;
        }
        int end = Math.min(d.length, 10 + size);
        int pos = start;
        while (pos + 10 <= end) {
            String id = new String(d, pos, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
            if (id.charAt(0) == 0) break;
            int fsize;
            if (major >= 4) {
                fsize = ((d[pos + 4] & 0x7F) << 21) | ((d[pos + 5] & 0x7F) << 14)
                        | ((d[pos + 6] & 0x7F) << 7) | (d[pos + 7] & 0x7F);
            } else {
                fsize = ((d[pos + 4] & 0xFF) << 24) | ((d[pos + 5] & 0xFF) << 16)
                        | ((d[pos + 6] & 0xFF) << 8) | (d[pos + 7] & 0xFF);
            }
            int body = pos + 10;
            if (body + fsize > end || fsize <= 0) break;
            if ("USLT".equals(id) || "ULT".equals(id)) {
                String r = decodeLyricFrame(d, body, fsize);
                if (r != null) return r;
            }
            pos = body + fsize;
        }
        return null;
    }

    // ---------------------------------------------------------------- FLAC
    private static String fromFlac(String path) throws Exception {
        RandomAccessFile raf = new RandomAccessFile(path, "r");
        try {
            byte[] magic = new byte[4];
            raf.readFully(magic);
            if (magic[0] != 'f' || magic[1] != 'L' || magic[2] != 'a' || magic[3] != 'C') {
                return null;
            }
            long pos = 4;
            long len = raf.length();
            while (pos + 4 <= len) {
                raf.seek(pos);
                int header = raf.readUnsignedByte();
                boolean last = (header & 0x80) != 0;
                int type = header & 0x7F;
                int size = (raf.readUnsignedByte() << 16)
                        | (raf.readUnsignedByte() << 8)
                        | raf.readUnsignedByte();
                long bodyPos = pos + 4;
                if (type == 4 && size > 0 && size <= MAX_TAG_BYTES) {
                    byte[] body = new byte[size];
                    raf.seek(bodyPos);
                    raf.readFully(body);
                    String text = parseVorbisComment(body);
                    if (text != null) return text;
                }
                if (last) break;
                pos = bodyPos + size;
            }
        } finally {
            raf.close();
        }
        return null;
    }

    /** Vorbis comment: vendor_length(u32 LE) + vendor + count(u32 LE) + count × (len + "KEY=value") */
    private static String parseVorbisComment(byte[] b) {
        int p = 0;
        if (b.length < 8) return null;
        int vendorLen = le32(b, p);
        p += 4;
        if (vendorLen < 0 || p + vendorLen + 4 > b.length) return null;
        p += vendorLen;
        int count = le32(b, p);
        p += 4;
        if (count < 0 || count > 500) return null;

        String fallback = null;
        for (int i = 0; i < count; i++) {
            if (p + 4 > b.length) break;
            int len = le32(b, p);
            p += 4;
            if (len < 0 || p + len > b.length) break;
            String entry = new String(b, p, len, Charset.forName("UTF-8"));
            p += len;

            int eq = entry.indexOf('=');
            if (eq <= 0) continue;
            String key = entry.substring(0, eq).toUpperCase();
            String val = entry.substring(eq + 1);
            if (val.trim().length() == 0) continue;
            if (key.equals("LYRICS") || key.equals("UNSYNCEDLYRICS")
                    || key.equals("UNSYNCED LYRICS")) {
                return val;
            }
            if (key.equals("LYRIC")) fallback = val;
        }
        return fallback;
    }

    private static int le32(byte[] b, int p) {
        if (p + 4 > b.length) return -1;
        return (b[p] & 0xFF) | ((b[p + 1] & 0xFF) << 8)
                | ((b[p + 2] & 0xFF) << 16) | ((b[p + 3] & 0xFF) << 24);
    }

    // ---------------------------------------------------------------- MP3
    private static String fromMp3(String path) throws Exception {
        byte[] head = readHead(path, 10);
        if (head == null || head.length < 10) return null;
        if (head[0] != 'I' || head[1] != 'D' || head[2] != '3') return null;

        int version = (head[3] >> 3) & 0x03;    // 3=v2.3, 4=v2.4, 2=v2.2
        int tagSize = ((head[6] & 0x7F) << 21) | ((head[7] & 0x7F) << 14)
                | ((head[8] & 0x7F) << 7) | (head[9] & 0x7F);
        if (tagSize <= 0 || tagSize > MAX_TAG_BYTES) return null;

        byte[] tag = new byte[tagSize];
        FileInputStream in = new FileInputStream(path);
        try {
            long skip = 10;
            while (skip > 0) {
                long s = in.skip(skip);
                if (s <= 0) break;
                skip -= s;
            }
            int read = 0;
            while (read < tagSize) {
                int n = in.read(tag, read, tagSize - read);
                if (n <= 0) break;
                read += n;
            }
            if (read < 16) return null;
            return parseId3(tag, read, version);
        } finally {
            in.close();
        }
    }

    private static String parseId3(byte[] b, int len, int version) {
        int p = 0;
        if (version == 2) {
            // ID3v2.2：帧头 6 字节（3 字符 id + 3 字节长度）
            while (p + 6 <= len) {
                String id = new String(b, p, 3, Charset.forName("ISO-8859-1"));
                if (id.charAt(0) == 0) break;
                int size = ((b[p + 3] & 0xFF) << 16) | ((b[p + 4] & 0xFF) << 8)
                        | (b[p + 5] & 0xFF);
                p += 6;
                if (size <= 0 || p + size > len) break;
                if (id.equals("ULT")) return decodeLyricFrame(b, p, size);
                p += size;
            }
            return null;
        }

        // ID3v2.3 / 2.4：帧头 10 字节
        boolean v24 = version == 4;
        while (p + 10 <= len) {
            String id = new String(b, p, 4, Charset.forName("ISO-8859-1"));
            if (id.charAt(0) == 0) break;
            int size;
            if (v24) {
                size = ((b[p + 4] & 0x7F) << 21) | ((b[p + 5] & 0x7F) << 14)
                        | ((b[p + 6] & 0x7F) << 7) | (b[p + 7] & 0x7F);
            } else {
                size = ((b[p + 4] & 0xFF) << 24) | ((b[p + 5] & 0xFF) << 16)
                        | ((b[p + 6] & 0xFF) << 8) | (b[p + 7] & 0xFF);
            }
            p += 10;
            if (size <= 0 || p + size > len) break;
            if (id.equals("USLT")) return decodeLyricFrame(b, p, size);
            p += size;
        }
        return null;
    }

    /** USLT 帧：encoding(1) + language(3) + descriptor(NUL 结尾) + 歌词正文 */
    private static String decodeLyricFrame(byte[] b, int off, int size) {
        if (size < 5) return null;
        int enc = b[off] & 0xFF;
        int p = off + 4;                    // 跳过 encoding + language
        int end = off + size;

        // 跳过 descriptor
        if (enc == 0 || enc == 3) {
            while (p < end && b[p] != 0) p++;
            p++;
        } else {
            while (p + 1 < end && !(b[p] == 0 && b[p + 1] == 0)) p += 2;
            p += 2;
        }
        if (p >= end) return null;

        Charset cs;
        if (enc == 0) cs = Charset.forName("ISO-8859-1");
        else if (enc == 1) cs = Charset.forName("UTF-16");
        else if (enc == 2) cs = Charset.forName("UTF-16BE");
        else cs = Charset.forName("UTF-8");
        try {
            String s = new String(b, p, end - p, cs);
            s = s.replace("\u0000", "").trim();
            return s.length() > 0 ? s : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] readHead(String path, int n) {
        try {
            FileInputStream in = new FileInputStream(path);
            try {
                byte[] buf = new byte[n];
                int read = 0;
                while (read < n) {
                    int r = in.read(buf, read, n - read);
                    if (r <= 0) break;
                    read += r;
                }
                return read == n ? buf : null;
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- MP4
    private static String fromMp4(String path) throws Exception {
        RandomAccessFile raf = new RandomAccessFile(path, "r");
        try {
            String got = findAtom(raf, 0, raf.length(), 0, "©lyr");
            return got;
        } finally {
            raf.close();
        }
    }

    private static String findAtom(RandomAccessFile raf, long start, long end,
                                   int depth, String want) throws Exception {
        if (depth > 6) return null;
        long p = start;
        while (p + 8 <= end) {
            raf.seek(p);
            long size = raf.readInt() & 0xFFFFFFFFL;
            byte[] nameBytes = new byte[4];
            raf.readFully(nameBytes);
            String name = new String(nameBytes, Charset.forName("ISO-8859-1"));
            long headerLen = 8;
            if (size == 1) {
                size = raf.readLong();
                headerLen = 16;
            } else if (size == 0) {
                size = end - p;
            }
            if (size < headerLen || p + size > end) break;

            if (name.equals(want)) {
                int len = (int) Math.min(size - headerLen, MAX_TAG_BYTES);
                if (len > 8) {
                    byte[] body = new byte[len];
                    raf.seek(p + headerLen);
                    raf.readFully(body);
                    // ©lyr 内容是 data atom: size(4) + 'data'(4) + type(4) + locale(4) + text
                    String text = extractDataAtom(body);
                    if (text != null) return text;
                }
            }
            // 容器 atom 递归
            if (name.equals("moov") || name.equals("udta") || name.equals("meta")
                    || name.equals("ilst") || name.equals("trak") || name.equals("mdia")) {
                long inner = p + headerLen;
                if (name.equals("meta")) inner += 4;    // meta 多一个 version/flags
                String got = findAtom(raf, inner, p + size, depth + 1, want);
                if (got != null) return got;
            }
            p += size;
        }
        return null;
    }

    private static String extractDataAtom(byte[] b) {
        int p = 0;
        while (p + 8 <= b.length) {
            int size = ((b[p] & 0xFF) << 24) | ((b[p + 1] & 0xFF) << 16)
                    | ((b[p + 2] & 0xFF) << 8) | (b[p + 3] & 0xFF);
            String name = new String(b, p + 4, 4, Charset.forName("ISO-8859-1"));
            if (size <= 0 || p + size > b.length) break;
            if (name.equals("data") && size > 16) {
                String text = new String(b, p + 16, size - 16, Charset.forName("UTF-8"));
                text = text.replace("\u0000", "").trim();
                if (text.length() > 0) return text;
            }
            p += size;
        }
        return null;
    }
}
