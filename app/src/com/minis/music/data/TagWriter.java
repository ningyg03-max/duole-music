package com.minis.music.data;

import android.graphics.Bitmap;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/**
 * 把元信息写回音频文件。
 *
 * 谨慎原则：
 *  - 只写标签，不动音频数据流
 *  - 写之前记下原文件长度，写完如果长度异常就报错
 *  - 支持 FLAC（Vorbis comment）和 MP3（ID3v2.3），其它格式返回失败不硬来
 *  - 封面写成同名 .jpg 旁挂文件（比塞进标签安全得多，也不会让文件变大几十 MB）
 *
 * 为什么封面不写进标签：一张 800×800 的图约 100~200KB，塞进 259MB 的 FLAC 还行，
 * 但写标签要重写整个文件尾部，风险比旁挂文件高得多。旁挂文件播放器一样认。
 */
public final class TagWriter {

    public static class Result {
        public boolean ok;
        public String message = "";
        public List<String> written = new ArrayList<>();
        /** 写成功后的实际文件路径（封面/歌词用，方便调用方更新索引） */
        public String savedPath = "";
    }

    private TagWriter() {}

    public static Result writeTrack(File audio, Track t) {
        Result r = new Result();
        String lower = audio.getName().toLowerCase();
        try {
            if (lower.endsWith(".flac")) {
                return writeFlac(audio, t);
            } else if (lower.endsWith(".mp3")) {
                return writeMp3(audio, t);
            }
            r.message = "暂不支持写这种格式的标签（只支持 flac / mp3）";
            return r;
        } catch (Throwable e) {
            r.message = "写入失败：" + e.getMessage();
            return r;
        }
    }

    /** 封面写成同名 jpg（与音频同目录，同文件名） */
    public static Result writeCover(File audio, Bitmap bmp) {
        Result r = new Result();
        if (bmp == null) {
            r.message = "没有封面数据";
            return r;
        }
        try {
            String base = audio.getAbsolutePath();
            int dot = base.lastIndexOf('.');
            if (dot > 0) base = base.substring(0, dot);
            File target = new File(base + ".jpg");
            if (target.exists() && !target.canWrite()) {
                r.message = "同名封面已存在且不可写";
                return r;
            }
            if (target.exists()) {
                r.savedPath = target.getAbsolutePath();
            }
            FileOutputStream out = new FileOutputStream(target);
            try {
                bmp.compress(Bitmap.CompressFormat.JPEG, 92, out);
            } finally {
                out.close();
            }
            r.ok = true;
            r.written.add(target.getName());
            r.savedPath = target.getAbsolutePath();
            r.message = "封面已保存为 " + target.getName();
            return r;
        } catch (Throwable e) {
            r.message = "封面保存失败：" + e.getMessage();
            return r;
        }
    }

    /** 歌词写成同名 lrc（UTF-8，带 BOM 会干扰解析，所以不加） */
    public static Result writeLyrics(File audio, String lrc) {
        Result r = new Result();
        if (lrc == null || lrc.trim().length() == 0) {
            r.message = "没有歌词内容";
            return r;
        }
        try {
            String base = audio.getAbsolutePath();
            int dot = base.lastIndexOf('.');
            if (dot > 0) base = base.substring(0, dot);
            File target = new File(base + ".lrc");
            r.savedPath = target.getAbsolutePath();
            FileOutputStream out = new FileOutputStream(target);
            try {
                out.write(lrc.getBytes("UTF-8"));
            } finally {
                out.close();
            }
            r.ok = true;
            r.written.add(target.getName());
            r.message = "歌词已保存为 " + target.getName();
            return r;
        } catch (Throwable e) {
            r.message = "歌词保存失败：" + e.getMessage();
            return r;
        }
    }

    // ================================================================ FLAC
    /**
     * FLAC 写 Vorbis comment。
     *
     * 做法：读出第一个元数据块（STREAMINFO）之后的所有块，重建 VORBIS_COMMENT 块（type=4），
     * 其余块原样保留，最后拼上音频数据。STREAMINFO 必须留在最前面。
     */
    private static Result writeFlac(File f, Track t) throws Exception {
        Result r = new Result();
        RandomAccessFile raf = new RandomAccessFile(f, "rw");
        try {
            byte[] magic = new byte[4];
            raf.readFully(magic);
            if (magic[0] != 'f' || magic[1] != 'L' || magic[2] != 'a' || magic[3] != 'C') {
                r.message = "不是有效的 FLAC 文件";
                return r;
            }

            long pos = 4;
            List<Block> blocks = new ArrayList<>();
            byte[] streamInfo = null;
            boolean streamInfoLast = false;

            while (true) {
                raf.seek(pos);
                int header = raf.readUnsignedByte();
                boolean last = (header & 0x80) != 0;
                int type = header & 0x7F;
                int size = (raf.readUnsignedByte() << 16)
                        | (raf.readUnsignedByte() << 8)
                        | raf.readUnsignedByte();
                byte[] body = new byte[size];
                raf.seek(pos + 4);
                if (size > 0) raf.readFully(body);

                if (type == 0 && streamInfo == null) {
                    streamInfo = body;
                    streamInfoLast = last;
                } else if (type == 4) {
                    // 旧的 VORBIS_COMMENT 丢掉，稍后用新的替换
                } else {
                    blocks.add(new Block(type, body));
                }
                pos = pos + 4 + size;
                if (last) break;
                if (pos > 32 * 1024 * 1024) {
                    r.message = "元数据区异常，已中止（为安全起见没有修改文件）";
                    return r;
                }
            }
            if (streamInfo == null) {
                r.message = "找不到 STREAMINFO，文件可能已损坏";
                return r;
            }

            long audioStart = pos;
            // 音频数据之后的部分全部保留
            raf.seek(audioStart);
            long audioLen = raf.length() - audioStart;
            byte[] audio = new byte[(int) Math.min(audioLen, 512L * 1024 * 1024)];
            int read = 0;
            while (read < audio.length) {
                int n = raf.read(audio, read, audio.length - read);
                if (n <= 0) break;
                read += n;
            }

            // 重建 VORBIS_COMMENT
            byte[] vorbis = buildVorbis(t);

            // 组装新文件
            java.io.File tmp = new java.io.File(f.getAbsolutePath() + ".tagtmp");
            RandomAccessFile out = new RandomAccessFile(tmp, "rw");
            try {
                out.setLength(0);
                out.write(new byte[]{'f', 'L', 'a', 'C'});
                // STREAMINFO 必须是最前，且不能标 last（后面还有块）
                writeBlockHeader(out, 0, streamInfo.length, false);
                out.write(streamInfo);

                // 原来的其它块
                for (Block b : blocks) {
                    writeBlockHeader(out, b.type, b.body.length, false);
                    out.write(b.body);
                }

                // 新的 VORBIS_COMMENT 放在最后，标 last
                writeBlockHeader(out, 4, vorbis.length, true);
                out.write(vorbis);

                out.write(audio, 0, read);
            } finally {
                out.close();
            }

            // 安全替换（绝不先删原文件）
            Result rep = safeReplace(f, tmp);
            if (!rep.ok) {
                r.message = rep.message;
                return r;
            }

            r.ok = true;
            r.written.add("title");
            r.written.add("artist");
            r.written.add("album");
            r.written.add("tracknumber");
            r.message = "已写入 FLAC 标签";
            return r;
        } finally {
            raf.close();
        }
    }

    /**
     * 安全地用一个新文件替换原文件。
     *
     * 绝对不能写成「先 delete 原文件，再 rename 新文件」——
     * 如果 delete 成功而 rename 失败，原文件就永久没了（这是我踩过的真事故）。
     *
     * 正确顺序：
     *   1. 原文件改名成 .bak（保证不丢）
     *   2. 新文件改名成原名
     *   3. 成功后删掉 .bak；任一步失败都回滚
     */
    private static Result safeReplace(File original, File fresh) {
        Result r = new Result();
        File bak = new File(original.getAbsolutePath() + ".bak");

        // 清掉可能存在的旧备份
        if (bak.exists() && !bak.delete()) {
            r.message = "无法清理旧备份文件，为安全起见没有修改";
            fresh.delete();
            return r;
        }

        // 1) 原文件 → .bak
        if (!original.renameTo(bak)) {
            r.message = "无法重命名原文件（可能被占用），没有做任何修改";
            fresh.delete();
            return r;
        }

        // 2) 先校验新文件：长度合理才算写成功
        long oldLen = original.length();
        long newLen = fresh.length();
        if (newLen < oldLen * 0.95) {
            // 新文件明显短于原文件 → 多半写坏了，回滚
            bak.renameTo(original);
            fresh.delete();
            r.message = "写入结果异常（文件变小了），已回滚，原文件未受影响";
            return r;
        }

        // 3) 新文件 → 原路径
        if (!fresh.renameTo(original)) {
            // 回滚
            bak.renameTo(original);
            fresh.delete();
            r.message = "替换失败，已回滚（原文件未受影响）";
            return r;
        }

        // 4) 成功，删备份
        bak.delete();

        r.ok = true;
        return r;
    }

    private static void writeBlockHeader(RandomAccessFile out, int type, int size,
                                         boolean last) throws Exception {
        out.write((last ? 0x80 : 0) | (type & 0x7F));
        out.write((size >> 16) & 0xFF);
        out.write((size >> 8) & 0xFF);
        out.write(size & 0xFF);
    }

    private static byte[] buildVorbis(Track t) throws Exception {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        List<String> tags = new ArrayList<>();
        if (notEmpty(t.title)) tags.add("TITLE=" + t.title);
        if (notEmpty(t.artist)) tags.add("ARTIST=" + t.artist);
        if (notEmpty(t.album)) tags.add("ALBUM=" + t.album);
        if (notEmpty(t.albumArtist)) tags.add("ALBUMARTIST=" + t.albumArtist);
        if (t.trackNo > 0) tags.add("TRACKNUMBER=" + t.trackNo);
        if (t.year > 0) tags.add("DATE=" + t.year);
        if (notEmpty(t.genre)) tags.add("GENRE=" + t.genre);

        byte[] vendor = "LocalMusic".getBytes("UTF-8");
        writeLE32(bo, vendor.length);
        bo.write(vendor);
        writeLE32(bo, tags.size());
        for (String s : tags) {
            byte[] b = s.getBytes("UTF-8");
            writeLE32(bo, b.length);
            bo.write(b);
        }
        return bo.toByteArray();
    }

    private static void writeLE32(java.io.ByteArrayOutputStream o, int v) {
        o.write(v & 0xFF);
        o.write((v >> 8) & 0xFF);
        o.write((v >> 16) & 0xFF);
        o.write((v >> 24) & 0xFF);
    }

    private static boolean notEmpty(String s) {
        return s != null && s.trim().length() > 0;
    }

    private static class Block {
        final int type;
        final byte[] body;

        Block(int type, byte[] body) {
            this.type = type;
            this.body = body;
        }
    }

    // ================================================================ MP3
    /** MP3 写 ID3v2.3：保留原有帧里我们不改的，替换 TIT2/TPE1/TALB/TRCK/TDRC */
    private static Result writeMp3(File f, Track t) throws Exception {
        Result r = new Result();
        RandomAccessFile raf = new RandomAccessFile(f, "r");
        byte[] oldTag = null;
        int audioOffset = 0;
        try {
            byte[] head = new byte[10];
            if (raf.length() >= 10) {
                raf.readFully(head);
                if (head[0] == 'I' && head[1] == 'D' && head[2] == '3') {
                    int tagSize = ((head[6] & 0x7F) << 21) | ((head[7] & 0x7F) << 14)
                            | ((head[8] & 0x7F) << 7) | (head[9] & 0x7F);
                    audioOffset = 10 + tagSize;
                    if (head[5] != 0) audioOffset += 10;      // footer
                    if (tagSize > 0 && tagSize < 64 * 1024 * 1024) {
                        oldTag = new byte[tagSize];
                        raf.seek(10);
                        raf.readFully(oldTag);
                    }
                }
            }
            raf.seek(audioOffset);
            byte[] audio = new byte[(int) Math.min(raf.length() - audioOffset,
                    512L * 1024 * 1024)];
            int read = 0;
            while (read < audio.length) {
                int n = raf.read(audio, read, audio.length - read);
                if (n <= 0) break;
                read += n;
            }

            byte[] newTag = buildId3(oldTag, t);

            java.io.File tmp = new java.io.File(f.getAbsolutePath() + ".tagtmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(newTag);
                out.write(audio, 0, read);
            } finally {
                out.close();
            }

            Result rep = safeReplace(f, tmp);
            if (!rep.ok) {
                r.message = rep.message;
                return r;
            }
            r.ok = true;
            r.written.add("TIT2");
            r.written.add("TPE1");
            r.written.add("TALB");
            r.message = "已写入 MP3 标签";
            return r;
        } finally {
            raf.close();
        }
    }

    /** 保留不认识的帧，替换我们管理的几个 */
    private static byte[] buildId3(byte[] oldTag, Track t) throws Exception {
        java.io.ByteArrayOutputStream frames = new java.io.ByteArrayOutputStream();

        // 先拷旧帧（跳过要被替换的）
        if (oldTag != null) {
            int p = 0;
            while (p + 10 <= oldTag.length) {
                String id = new String(oldTag, p, 4, Charset.forName("ISO-8859-1"));
                if (id.charAt(0) == 0) break;
                int size = ((oldTag[p + 4] & 0xFF) << 24) | ((oldTag[p + 5] & 0xFF) << 16)
                        | ((oldTag[p + 6] & 0xFF) << 8) | (oldTag[p + 7] & 0xFF);
                if (size <= 0 || p + 10 + size > oldTag.length) break;
                boolean replace = id.equals("TIT2") || id.equals("TPE1")
                        || id.equals("TALB") || id.equals("TRCK") || id.equals("TDRC")
                        || id.equals("TPE2");
                if (!replace) {
                    frames.write(oldTag, p, 10 + size);
                }
                p += 10 + size;
            }
        }

        if (notEmpty(t.title)) frames.write(textFrame("TIT2", t.title));
        if (notEmpty(t.artist)) frames.write(textFrame("TPE1", t.artist));
        if (notEmpty(t.albumArtist)) frames.write(textFrame("TPE2", t.albumArtist));
        if (notEmpty(t.album)) frames.write(textFrame("TALB", t.album));
        if (t.trackNo > 0) frames.write(textFrame("TRCK", String.valueOf(t.trackNo)));
        if (t.year > 0) frames.write(textFrame("TDRC", String.valueOf(t.year)));

        byte[] body = frames.toByteArray();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        out.write('I');
        out.write('D');
        out.write('3');
        out.write(3);          // v2.3
        out.write(0);          // revision
        out.write(0);          // flags
        int size = body.length;
        out.write((size >> 21) & 0x7F);
        out.write((size >> 14) & 0x7F);
        out.write((size >> 7) & 0x7F);
        out.write(size & 0x7F);
        out.write(body);
        return out.toByteArray();
    }

    /** ID3v2.3 文本帧：encoding=1(UTF-16 with BOM) + BOM + 内容 */
    private static byte[] textFrame(String id, String text) throws Exception {
        byte[] content = text.getBytes("UTF-16");   // Java 会自动加 BOM
        int size = 1 + content.length;
        byte[] out = new byte[10 + size];
        System.arraycopy(id.getBytes(Charset.forName("ISO-8859-1")), 0, out, 0, 4);
        out[4] = (byte) ((size >> 24) & 0xFF);
        out[5] = (byte) ((size >> 16) & 0xFF);
        out[6] = (byte) ((size >> 8) & 0xFF);
        out[7] = (byte) (size & 0xFF);
        out[8] = 0;
        out[9] = 0;
        out[10] = 1;                                 // UTF-16
        System.arraycopy(content, 0, out, 11, content.length);
        return out;
    }
}
