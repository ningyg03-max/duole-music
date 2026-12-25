package com.minis.music.data;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 听歌事件流。
 *
 * 为什么要单独一个文件：PlayStats 只存「次数 + 最后一次时间」，
 * 那个结构回答不了「我几点听歌」「哪些歌我总切掉」。
 * 要回答这类问题必须有**每次播放的流水账**，只留汇总数是算不出来的。
 *
 * 一条记录：{p: 路径, t: 时间戳, d: 实际听了多久, dur: 歌曲总长}
 *   t   → 小时/星期分布
 *   d   → 听完率（d/dur 很小的说明用户不爱听，总是切掉）
 *   dur → 判断"听完"还是"中途切了"
 *
 * 用数组存（不是对象），省一半体积。每条约 100 字节，
 * 3000 条约 300KB —— 够存一年，读写在后台线程做。
 */
public final class ListenLog {

    private static final String FILE = "listen_log.json";

    /** 保留条数上限。约一年，超出按时间滚动删除最旧的 */
    public static final int MAX_EVENTS = 3000;

    private ListenLog() {}

    /** 一次收听事件 */
    public static final class Event {
        public String path = "";
        /** 播放时间（毫秒时间戳） */
        public long time;
        /** 实际听了多久（毫秒） */
        public long listenedMs;
        /** 歌曲总长（毫秒） */
        public long durationMs;

        public Event() {}

        public Event(String path, long time, long listenedMs, long durationMs) {
            this.path = path;
            this.time = time;
            this.listenedMs = listenedMs;
            this.durationMs = durationMs;
        }

        /** 听完率 0..1；时长未知时返回 -1 表示不可判 */
        public float completion() {
            if (durationMs <= 0) return -1f;
            float r = (float) listenedMs / durationMs;
            return r > 1f ? 1f : r;
        }

        /** 本地小时 0..23 */
        public int hour() {
            return Analytics.hourOf(time);
        }

        /** 星期：1=周一 … 7=周日 */
        public int weekday() {
            return Analytics.weekdayOf(time);
        }
    }

    private static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    // ---------------------------------------------------------------- 写

    /**
     * 追加一条事件并落盘。
     *
     * 走「读-改-写」而不是直接 append 文本：
     * 文件是 JSON 数组，直接 append 会破坏结构。
     * 3000 条约 300KB，每次读写在后台线程，代价可接受。
     */
    public static void append(Context c, Event e) {
        if (e == null || e.path == null || e.path.length() == 0) return;
        List<Event> all = read(c);
        all.add(e);
        // 滚动删除：只保留最近的
        if (all.size() > MAX_EVENTS) {
            all = new ArrayList<>(all.subList(all.size() - MAX_EVENTS, all.size()));
        }
        write(c, all);
    }

    /** 全部事件（按时间先后） */
    public static List<Event> load(Context c) {
        return read(c);
    }

    private static List<Event> read(Context c) {
        List<Event> out = new ArrayList<>();
        File f = file(c);
        if (!f.isFile() || f.length() == 0) return out;
        try {
            String s = readAll(f);
            if (s == null || s.length() < 3) return out;
            JSONArray arr = new JSONArray(s);
            for (int i = 0; i < arr.length(); i++) {
                JSONArray a = arr.optJSONArray(i);
                if (a == null || a.length() < 3) continue;
                Event e = new Event();
                e.path = safeString(a.optString(0, ""));
                e.time = a.optLong(1, 0);
                e.listenedMs = a.optLong(2, 0);
                e.durationMs = a.optLong(3, 0);
                if (e.path.length() > 0) out.add(e);
            }
        } catch (Throwable ignored) {
            // 文件坏了就当没有，下次播放会重新积累，不能让分析页崩
        }
        return out;
    }

    private static void write(Context c, List<Event> all) {
        try {
            JSONArray arr = new JSONArray();
            for (Event e : all) {
                JSONArray a = new JSONArray();
                a.put(e.path);
                a.put(e.time);
                a.put(e.listenedMs);
                a.put(e.durationMs);
                arr.put(a);
            }
            File f = file(c);
            File tmp = new File(f.getAbsolutePath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(arr.toString().getBytes("UTF-8"));
                out.flush();
            } finally {
                out.close();
            }
            if (!tmp.renameTo(f)) {
                f.delete();
                tmp.renameTo(f);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void clear(Context c) {
        try {
            File f = file(c);
            if (f.exists()) f.delete();
        } catch (Throwable ignored) {}
    }

    // ---------------------------------------------------------------- IO

    private static String readAll(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream((int) Math.max(1024, f.length()));
            try {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            } finally {
                in.close();
            }
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * Android org.json 的 optString 在值为 JSON null 时返回字面量 "null"，
     * 会把非法路径存进数据里。统一挡掉。
     */
    private static String safeString(String s) {
        if (s == null || "null".equals(s)) return "";
        return s;
    }

    /** 给备份用：外壳里只存原始 JSON 文本 */
    public static String rawJson(Context c) {
        File f = file(c);
        String s = readAll(f);
        return s == null ? "" : s;
    }

    static boolean isEmptyJson(JSONObject o) {
        return o == null || o.length() == 0;
    }
}
