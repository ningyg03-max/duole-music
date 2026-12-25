package com.minis.music.data;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 播放次数统计。
 *
 * 为什么不塞进 TrackIndex：
 *   索引是"扫描结果"的缓存，播放次数会随每次播放变化。
 *   混在一起每次播放都要重写整个索引（75 首约 30KB），
 *   而且会让"文件变了要重扫"的判断复杂化。
 *   单独一个 play_stats.json，结构简单、写入频繁也无所谓。
 *
 * 数据格式：{ "路径": [次数, 最后播放时间], ... }
 * 用数组而不是对象，省一半体积。
 */
public final class PlayStats {

    private static final String FILE = "play_stats.json";

    private PlayStats() {}

    private static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    /** 从磁盘读，并应用到曲目列表上 */
    public static void load(Context c, List<Track> tracks) {
        Map<String, long[]> stats = read(c);
        for (Track t : tracks) {
            long[] v = stats.get(t.path);
            if (v != null) {
                t.playCount = (int) v[0];
                t.lastPlayedAt = v[1];
            }
        }
    }

    /**
     * 把曲目列表里的计数写回磁盘。
     *
     * ★ 必须是「读-改-写」的合并，不能覆盖：
     *   调用方通常只传当前队列（可能就一首歌），
     *   直接覆盖会把之前所有歌的记录全抹掉 ——
     *   表现就是"听一首歌，上一首的记录消失了"。
     */
    public static void save(Context c, List<Track> tracks) {
        try {
            // 先读现有数据，再叠加本次的
            Map<String, long[]> all = read(c);
            for (Track t : tracks) {
                if (t.playCount <= 0) continue;
                all.put(t.path, new long[]{t.playCount, t.lastPlayedAt});
            }
            JSONObject root = new JSONObject();
            for (Map.Entry<String, long[]> e : all.entrySet()) {
                JSONArray a = new JSONArray();
                a.put(e.getValue()[0]);
                a.put(e.getValue()[1]);
                root.put(e.getKey(), a);
            }
            File f = file(c);
            File tmp = new File(f.getAbsolutePath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(root.toString().getBytes("UTF-8"));
            } finally {
                out.close();
            }
            // 先写临时文件再 rename，避免写到一半被杀留下坏文件
            if (!tmp.renameTo(f)) {
                f.delete();
                tmp.renameTo(f);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 记一次播放（调用方负责判断"是否算听过"） */
    public static void bump(Track t) {
        if (t == null) return;
        t.playCount++;
        t.lastPlayedAt = System.currentTimeMillis();
    }

    private static Map<String, long[]> read(Context c) {
        Map<String, long[]> map = new HashMap<>();
        File f = file(c);
        if (!f.isFile() || f.length() == 0) return map;
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            byte[] buf = new byte[(int) Math.min(f.length(), 4 * 1024 * 1024)];
            int n = in.read(buf);
            if (n <= 0) return map;
            JSONObject root = new JSONObject(new String(buf, 0, n, "UTF-8"));
            java.util.Iterator<String> it = root.keys();
            while (it.hasNext()) {
                String key = it.next();
                JSONArray a = root.optJSONArray(key);
                if (a == null || a.length() < 2) continue;
                map.put(key, new long[]{a.optLong(0), a.optLong(1)});
            }
        } catch (Throwable ignored) {
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
        return map;
    }
}
