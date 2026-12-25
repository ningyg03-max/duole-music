package com.minis.music.data;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 索引缓存。1240 首全量读标签要几分钟，所以按 (path, mtime, size) 做差量：
 * 只重读变过的文件。缓存格式用「紧凑数组」而不是对象，解析快一个量级。
 */
public final class TrackIndex {

    private static final int VERSION = 3;
    private static final String FILE_NAME = "index.json";

    private TrackIndex() {}

    public static File file(Context c) {
        return new File(c.getFilesDir(), FILE_NAME);
    }

    /** 读缓存，key = path，value = Track */
    public static Map<String, Track> load(Context c) {
        Map<String, Track> map = new HashMap<>();
        File f = file(c);
        if (!f.exists()) return map;
        try {
            String s = readAll(f);
            JSONObject root = new JSONObject(s);
            if (root.optInt("v") != VERSION) return map;
            JSONArray arr = root.optJSONArray("t");
            if (arr == null) return map;
            for (int i = 0; i < arr.length(); i++) {
                JSONArray a = arr.optJSONArray(i);
                if (a == null || a.length() < 15) continue;
                Track t = new Track();
                t.path = a.optString(0);
                t.mtime = a.optLong(1);
                t.size = a.optLong(2);
                t.title = a.optString(3);
                t.artist = a.optString(4);
                t.album = a.optString(5);
                t.albumArtist = a.optString(6);
                t.genre = a.optString(7);
                t.trackNo = a.optInt(8);
                t.year = a.optInt(9);
                t.durationMs = a.optInt(10);
                t.hasArt = a.optInt(11) == 1;
                t.artPath = a.optString(12);
                t.lrcPath = a.optString(13);
                t.relPath = a.optString(14);
                // 旧缓存没有第 16 项（NaN 默认）→ 视为未分析，不会崩，
                // 也不用因此提升 VERSION 让用户全量重扫
                double gain = a.optDouble(15, Double.NaN);
                t.gainDb = Double.isNaN(gain) ? Float.MIN_VALUE : (float) gain;
                if (t.path.length() > 0) map.put(t.path, t);
            }
        } catch (Exception ignored) {
            // 缓存坏了就当没有，自动全量重建
            map.clear();
        }
        return map;
    }

    public static void save(Context c, List<Track> tracks) {
        try {
            JSONArray arr = new JSONArray();
            for (Track t : tracks) {
                JSONArray a = new JSONArray();
                a.put(t.path);
                a.put(t.mtime);
                a.put(t.size);
                a.put(t.title == null ? "" : t.title);
                a.put(t.artist == null ? "" : t.artist);
                a.put(t.album == null ? "" : t.album);
                a.put(t.albumArtist == null ? "" : t.albumArtist);
                a.put(t.genre == null ? "" : t.genre);
                a.put(t.trackNo);
                a.put(t.year);
                a.put(t.durationMs);
                a.put(t.hasArt ? 1 : 0);
                a.put(t.artPath == null ? "" : t.artPath);
                a.put(t.lrcPath == null ? "" : t.lrcPath);
                a.put(t.relPath == null ? "" : t.relPath);
                // 第 16 项：响度增益。用哨兵值表示"未分析"
                a.put(t.hasGain() ? (double) t.gainDb : Double.NaN);
                arr.put(a);
            }
            JSONObject root = new JSONObject();
            root.put("v", VERSION);
            root.put("t", arr);
            writeAll(file(c), root.toString());
        } catch (Exception ignored) {}
    }

    private static String readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream((int) Math.max(1024, f.length()));
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
    }

    private static void writeAll(File f, String s) throws Exception {
        File tmp = new File(f.getAbsolutePath() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            out.write(s.getBytes("UTF-8"));
            out.flush();
        } finally {
            out.close();
        }
        if (f.exists() && !f.delete()) {
            // 删不掉就直接覆盖
        }
        if (!tmp.renameTo(f)) {
            // 极端情况下 rename 失败：直接写目标
            FileOutputStream o2 = new FileOutputStream(f);
            try {
                o2.write(s.getBytes("UTF-8"));
            } finally {
                o2.close();
            }
            tmp.delete();
        }
    }

    public static List<Track> asList(Map<String, Track> map) {
        return new ArrayList<>(map.values());
    }
}
