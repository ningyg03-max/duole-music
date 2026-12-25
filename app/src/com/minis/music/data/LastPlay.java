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
 * 「上次播放到哪」的持久化。
 *
 * 只存三样：队列（路径列表）+ 当前下标 + 播放位置。
 * **不存"是否在播放"** —— 重启后绝不自动播放：
 *   1) 用户说的是"停在那首歌"，不是"一打开就响"
 *   2) Android 也不鼓励后台自动起播
 *
 * 为什么单独一个文件而不是塞进 Prefs：
 *   队列可能有几百条，SharedPreferences 里放长字符串不合适。
 */
public final class LastPlay {

    private static final String FILE = "last_play.json";

    public String path = "";          // 当前曲目路径
    public int index = -1;            // 在队列里的下标
    public int positionMs = 0;        // 播到第几毫秒
    /**
     * 保存时是否正在播放。
     *
     * 用途：进程被系统回收后自动接上。用户主动暂停的不该自动响，
     * 但"正在播的时候被杀掉"应该继续 —— 否则用户看到的就是
     * "音乐突然停了"（真实问题，日志里服务被反复重建）。
     */
    public boolean wasPlaying;
    /** 保存时刻（用于判断这次恢复是不是"刚被杀"） */
    public long savedAt;
    public final List<String> queue = new ArrayList<>();

    private LastPlay() {}

    private static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    /** 保存。队列为空或没有当前曲目时不做任何事。 */
    public static void save(Context c, List<Track> tracks, int idx, int posMs) {
        save(c, tracks, idx, posMs, false);
    }

    public static void save(Context c, List<Track> tracks, int idx, int posMs,
                            boolean wasPlaying) {
        if (tracks == null || tracks.isEmpty()) return;
        if (idx < 0 || idx >= tracks.size()) return;
        try {
            JSONObject root = new JSONObject();
            root.put("idx", idx);
            root.put("pos", posMs);
            root.put("wasPlaying", wasPlaying);
            root.put("savedAt", System.currentTimeMillis());
            root.put("path", tracks.get(idx).path);
            JSONArray arr = new JSONArray();
            for (Track t : tracks) arr.put(t.path);
            root.put("queue", arr);

            File f = file(c);
            File tmp = new File(f.getAbsolutePath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(root.toString().getBytes("UTF-8"));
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

    /** 读取；没有记录返回 null */
    public static LastPlay load(Context c) {
        File f = file(c);
        if (!f.exists()) return null;
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            JSONObject root = new JSONObject(new String(bo.toByteArray(), "UTF-8"));

            LastPlay lp = new LastPlay();
            lp.index = root.optInt("idx", -1);
            lp.positionMs = root.optInt("pos", 0);
            lp.wasPlaying = root.optBoolean("wasPlaying", false);
            lp.savedAt = root.optLong("savedAt", 0);
            lp.path = safe(root, "path");
            JSONArray arr = root.optJSONArray("queue");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String p = arr.optString(i, "");
                    if (p != null && p.length() > 0) lp.queue.add(p);
                }
            }
            if (lp.queue.isEmpty()) return null;
            return lp;
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * 安全取字符串。
     * Android 的 org.json 在值为 JSON null 时会返回字面量 "null"（不是 fallback），
     * 直接拿来当路径会造成"文件打不开"。
     */
    private static String safe(JSONObject o, String key) {
        if (o == null) return "";
        Object v = o.opt(key);
        if (v == null || v == JSONObject.NULL) return "";
        String s = String.valueOf(v);
        return "null".equals(s) ? "" : s;
    }

    public static void clear(Context c) {
        try {
            File f = file(c);
            if (f.exists()) f.delete();
        } catch (Throwable ignored) {
        }
    }
}
