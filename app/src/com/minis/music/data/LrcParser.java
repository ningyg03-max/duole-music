package com.minis.music.data;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LRC 歌词解析与查找。纯逻辑，可在 JVM 单测（不碰 Android 类）。
 *
 * 支持:
 *   [mm:ss.xx] / [mm:ss.xxx] / [mm:ss:xx] / [mm:ss]
 *   一行多时间标签：[00:10][01:20]副歌
 *   全局偏移：[offset:+300]（毫秒）
 *   元信息头：[ti:][ar:][al:][by:]
 */
public final class LrcParser {

    /** 一行歌词 */
    public static final class Line {
        public final int timeMs;
        public final String text;
        /**
         * 逐字时间轴（Enhanced LRC 的 {字|时间} 或 <mm:ss.xx> 写法）。
         * 每个元素 = {字符起始下标, 该字的开始时间 ms}。
         * 空数组表示这一行只有行级时间，靠线性插值近似。
         */
        public final int[][] wordTimes;

        public Line(int timeMs, String text) {
            this(timeMs, text, null);
        }

        public Line(int timeMs, String text, int[][] wordTimes) {
            this.timeMs = timeMs;
            this.text = text;
            this.wordTimes = wordTimes;
        }

        public boolean hasWordTiming() {
            return wordTimes != null && wordTimes.length > 0;
        }

        /**
         * 按时间取"已经唱到第几个字符"。
         * 有逐字时间轴就精确查，没有就线性插值。
         */
        public float progressAt(int ms) {
            if (!hasWordTiming()) {
                return -1f;      // 交给上层做行内插值
            }
            int n = wordTimes.length;
            int textLen = Math.max(1, text.length());
            if (ms <= wordTimes[0][1]) {
                return wordTimes[0][0] / (float) textLen;
            }
            for (int i = 0; i < n - 1; i++) {
                int t0 = wordTimes[i][1];
                int t1 = wordTimes[i + 1][1];
                if (ms < t1) {
                    int charEnd = Math.min(text.length(), wordTimes[i + 1][0]);
                    float within = t1 > t0 ? (ms - t0) / (float) (t1 - t0) : 1f;
                    return (wordTimes[i][0] + within * (charEnd - wordTimes[i][0]))
                            / (float) textLen;
                }
            }
            // ★ 走完最后一个标记点后，应该停在最后一个字的位置，
            //   而不是立刻跳到 1.0 —— 否则最后一段歌词会"瞬间全亮"，
            //   看起来像卡了一下。用最后一个字到行尾的插值补齐。
            int lastStart = wordTimes[n - 1][1];
            int lastChar = Math.min(text.length() - 1, wordTimes[n - 1][0]);
            // 假设最后一个字占用和前面相近的时长
            int avg = n >= 2 ? Math.max(120, (wordTimes[n - 1][1] - wordTimes[0][1]) / (n - 1))
                    : 400;
            float tail = Math.min(1f, (ms - lastStart) / (float) avg);
            return (lastChar + tail * (textLen - lastChar)) / (float) textLen;
        }
    }

    /** 解析结果 */
    public static final class Lrc {
        public final List<Line> lines = new ArrayList<>();
        public String title = "";
        public String artist = "";
        public String album = "";
        public int offsetMs = 0;
        /** true 表示原文件没有时间轴，时间是我按行均分猜的 */
        public boolean estimated = false;

        public boolean isEmpty() {
            return lines.isEmpty();
        }

        /**
         * 二分查找：返回当前时间对应的行下标，找不到返回 -1。
         *
         * 关于 offset：LRC 的 [offset:+500] 表示「歌词整体提前 500ms」，
         * 也就是这一行该在播放到 (行时间 - 500) 时就显示。
         * 因此比较时用 ms + offset，而不是减去。
         */
        public int indexAt(int ms) {
            int t = ms + offsetMs;
            int lo = 0, hi = lines.size() - 1, ans = -1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                if (lines.get(mid).timeMs <= t) {
                    ans = mid;
                    lo = mid + 1;
                } else {
                    hi = mid - 1;
                }
            }
            return ans;
        }

        public Line lineAt(int i) {
            return (i >= 0 && i < lines.size()) ? lines.get(i) : null;
        }
    }

    private static final Pattern TAG = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
    /** Enhanced LRC 的逐字时间：<mm:ss.xx> */
    private static final Pattern WORD_TAG = Pattern.compile("<(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?>");
    private static final Pattern META = Pattern.compile("^\\[([a-zA-Z#]+):(.*)\\]$");

    private LrcParser() {}

    // ---------------------------------------------------------------- 解析
    public static Lrc parse(String text) {
        Lrc out = new Lrc();
        if (text == null || text.length() == 0) return out;

        // 去 BOM
        if (text.charAt(0) == '\uFEFF') text = text.substring(1);

        List<Line> raw = new ArrayList<>();
        String[] rows = text.split("\r\n|\r|\n");
        for (String row : rows) {
            String line = row.trim();
            if (line.length() == 0) continue;

            // 元信息
            Matcher m = META.matcher(line);
            if (m.matches()) {
                String key = m.group(1).toLowerCase();
                String val = m.group(2).trim();
                if ("ti".equals(key)) out.title = val;
                else if ("ar".equals(key)) out.artist = val;
                else if ("al".equals(key)) out.album = val;
                else if ("offset".equals(key)) {
                    try {
                        out.offsetMs = Integer.parseInt(val.replace("+", ""));
                    } catch (Exception ignored) {}
                }
                if (!key.equals("offset") && !key.equals("by") && !key.equals("length")
                        && !key.equals("re") && !key.equals("ve") && !key.equals("id")) {
                    continue;   // 其他元信息跳过
                }
                if (!key.equals("offset")) continue;
            }

            // 收集这一行前面的所有时间标签
            List<Integer> times = new ArrayList<>();
            int cursor = 0;
            Matcher tm = TAG.matcher(line);
            while (tm.find()) {
                if (tm.start() != cursor) break;     // 只认开头的连续标签
                times.add(toMs(tm.group(1), tm.group(2), tm.group(3)));
                cursor = tm.end();
            }
            if (times.isEmpty()) continue;

            String body = line.substring(cursor).trim();
            // 提取增强标签 <mm:ss.xx>，同时把标签本身从文本里剔掉
            String plain = body;
            int[][] wordTimes = null;
            Matcher wm = WORD_TAG.matcher(body);
            if (wm.find()) {
                java.util.List<int[]> marks = new java.util.ArrayList<>();
                StringBuilder sb = new StringBuilder();
                int last = 0;
                wm.reset();
                while (wm.find()) {
                    sb.append(body, last, wm.start());
                    marks.add(new int[]{sb.length(), toMs(wm.group(1), wm.group(2),
                            wm.group(3))});
                    last = wm.end();
                }
                sb.append(body.substring(last));
                plain = sb.toString();
                if (!marks.isEmpty()) {
                    wordTimes = marks.toArray(new int[0][]);
                }
            }
            for (int t : times) raw.add(new Line(t, plain, wordTimes));
        }

        Collections.sort(raw, new Comparator<Line>() {
            @Override
            public int compare(Line a, Line b) {
                return a.timeMs - b.timeMs;
            }
        });
        out.lines.addAll(raw);
        return out;
    }

    /**
     * 纯文本歌词（不带任何时间标签）—— 内嵌标签里很常见，比如晴天.flac 自带的那份。
     *
     * 直接丢掉太可惜，所以按行数把总时长均分，生成一条伪时间轴。
     * 明确标记 estimated = true，界面上要提示用户"未同步"，不能假装精确。
     */
    public static Lrc parsePlain(String text, int durationMs) {
        Lrc out = new Lrc();
        if (text == null) return out;
        if (text.length() > 0 && text.charAt(0) == '\uFEFF') text = text.substring(1);

        List<String> rows = new ArrayList<>();
        for (String row : text.split("\r\n|\r|\n")) {
            String t = row.trim();
            if (t.length() > 0) rows.add(t);
        }
        if (rows.isEmpty()) return out;
        if (durationMs <= 0) durationMs = rows.size() * 5000;

        int per = Math.max(1200, durationMs / rows.size());
        for (int i = 0; i < rows.size(); i++) {
            out.lines.add(new Line(i * per, rows.get(i)));
        }
        out.estimated = true;
        return out;
    }

    private static int toMs(String mm, String ss, String frac) {
        int m = 0, s = 0, f = 0;
        try {
            m = Integer.parseInt(mm);
        } catch (Exception ignored) {}
        try {
            s = Integer.parseInt(ss);
        } catch (Exception ignored) {}
        if (frac != null) {
            try {
                // 1 位是十分之一秒，2 位是百分之一秒，3 位才是毫秒
                f = Integer.parseInt(frac);
                if (frac.length() == 1) f *= 100;
                else if (frac.length() == 2) f *= 10;
            } catch (Exception ignored) {}
        }
        return (m * 60 + s) * 1000 + f;
    }

    // ---------------------------------------------------------------- 查找文件
    /** 歌词文件候选：同名 .lrc */
    public static File sidecarOf(String audioPath) {
        int dot = audioPath.lastIndexOf('.');
        String base = dot > 0 ? audioPath.substring(0, dot) : audioPath;
        File f = new File(base + ".lrc");
        if (f.isFile() && f.length() > 0) return f;
        File up = new File(base + ".LRC");
        if (up.isFile() && up.length() > 0) return up;
        return null;
    }

    /**
     * 读文本文件，自动嗅探编码。
     * 顺序：BOM → UTF-8 严格校验 → GBK。
     * 歌词文件有大量 GBK 的（国内播放器导出），硬当 UTF-8 读会全是乱码。
     */
    public static String readText(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream((int) Math.max(256, f.length()));
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return decode(bo.toByteArray());
        } catch (Exception e) {
            return null;
        }
    }

    public static String decode(byte[] data) {
        if (data == null || data.length == 0) return "";
        // UTF-8 BOM
        if (data.length >= 3 && (data[0] & 0xFF) == 0xEF
                && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            return new String(data, 3, data.length - 3, Charset.forName("UTF-8"));
        }
        // 严格 UTF-8 试探
        try {
            return Charset.forName("UTF-8").newDecoder()
                    .decode(java.nio.ByteBuffer.wrap(data)).toString();
        } catch (Exception ignored) {}
        // 退回 GBK
        try {
            return new String(data, Charset.forName("GBK"));
        } catch (Exception e) {
            return new String(data, Charset.forName("ISO-8859-1"));
        }
    }

    /**
     * 加载歌词。优先级：
     *   1. 同目录同名 .lrc（最常见的旁挂文件）
     *   2. 音频内嵌标签（FLAC LYRICS / MP3 USLT / M4A ©lyr）
     * 两者都没有返回 null。
     */
    public static Lrc load(String audioPath) {
        return load(audioPath, 0);
    }

    /**
     * SAF 版：歌词用 Track.lrcPath（content:// URI）读，内嵌标签走 URI 数据源。
     */
    public static Lrc loadSaf(android.content.Context ctx, Track t) {
        String plainCandidate = null;

        if (t.lrcPath != null && t.lrcPath.length() > 0) {
            byte[] data = com.minis.music.util.SafFs.readAll(ctx, t.lrcPath, 512 * 1024);
            if (data != null && data.length > 0) {
                String text = decode(data);
                if (text != null && text.trim().length() > 0) {
                    Lrc lrc = parse(text);
                    if (!lrc.isEmpty()) return lrc;
                    plainCandidate = text;
                }
            }
        }

        String embedded = EmbeddedLyrics.readSaf(ctx, t.path);
        if (embedded != null && embedded.trim().length() > 0) {
            Lrc lrc = parse(embedded);
            if (!lrc.isEmpty()) return lrc;
            if (plainCandidate == null) plainCandidate = embedded;
        }

        if (plainCandidate != null) {
            Lrc lrc = parsePlain(plainCandidate, t.durationMs);
            if (!lrc.isEmpty()) return lrc;
        }
        return null;
    }

    public static Lrc load(String audioPath, int durationMs) {
        String plainCandidate = null;

        File f = sidecarOf(audioPath);
        if (f != null) {
            String text = readText(f);
            if (text != null && text.trim().length() > 0) {
                Lrc lrc = parse(text);
                if (!lrc.isEmpty()) return lrc;
                plainCandidate = text;          // 有内容但没时间轴，先记着
            }
        }
        // 退回内嵌标签
        String embedded = EmbeddedLyrics.read(audioPath);
        if (embedded != null && embedded.trim().length() > 0) {
            Lrc lrc = parse(embedded);
            if (!lrc.isEmpty()) return lrc;
            if (plainCandidate == null) plainCandidate = embedded;
        }
        // 两者都只有纯文本 → 按行均分，并标记 estimated
        if (plainCandidate != null) {
            Lrc lrc = parsePlain(plainCandidate, durationMs);
            if (!lrc.isEmpty()) return lrc;
        }
        return null;
    }

    /** 是否只有纯文本歌词（内嵌常见，没有时间轴，不能滚动） */
    public static boolean isPlainText(String text) {
        if (text == null) return true;
        return !TAG.matcher(text).find();
    }
}
