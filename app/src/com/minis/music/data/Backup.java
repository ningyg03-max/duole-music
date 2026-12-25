package com.minis.music.data;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 资料库数据备份（导出 / 导入）。
 *
 * 备份的是「用户攒出来的东西」，不是能重新扫描出来的东西：
 *   播放次数、自建播放列表、「我喜欢」、上次播放位置。
 * 换手机、重装、清数据，这些一丢就找不回来了。
 *
 * 设计选择：**把内部 JSON 文件原样嵌进一个外壳里**，不重新组织成新结构。
 *   好处：导入时不需要理解字段含义，将来给 Track/Playlist 加字段，
 *   老的备份依然完整可用；坏处：格式不透明 —— 但这是备份，不是 API。
 *
 * 已知限制：曲目用 content:// URI 作为键，换设备后 SAF 授权的树不同，
 * 路径可能对不上。同设备重装可完整恢复；换设备只能恢复结构（歌单名字和歌曲数）。
 */
public final class Backup {

    /** 外壳格式版本，将来改结构时用来迁移 */
    public static final int FORMAT = 1;

    /** 参与备份的文件（都在 filesDir 下） */
    private static final String[] FILES = {
            "play_stats.json",     // 播放次数
            "playlists.json",      // 播放列表 + 我喜欢
            "last_play.json",      // 上次播放队列与位置
            "listen_log.json",     // 听歌事件流（分析页的数据源）
    };

    private Backup() {}

    // ---------------------------------------------------------------- 导出

    /**
     * 生成备份 JSON 文本。
     *
     * @return null 表示没有任何可备份的数据（全新安装、还没播过歌）
     */
    public static String export(Context c) {
        try {
            JSONObject root = new JSONObject();
            root.put("app", "DuoleMusic");
            root.put("format", FORMAT);
            root.put("exportedAt", System.currentTimeMillis());
            root.put("exportedAtText", new java.text.SimpleDateFormat(
                    "yyyy-MM-dd HH:mm", java.util.Locale.CHINA)
                    .format(new java.util.Date()));

            JSONObject files = new JSONObject();
            int count = 0;
            for (String name : FILES) {
                String content = readFile(new File(c.getFilesDir(), name));
                if (content != null && content.length() > 2) {
                    files.put(name, content);
                    count++;
                }
            }
            if (count == 0) return null;

            root.put("files", files);
            return root.toString(2);
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.soft("backup.export", e);
            return null;
        }
    }

    /** 备份里包含多少首歌的统计（给用户看一句"已导出 N 首的播放记录"） */
    public static int exportedTrackCount(String json) {
        try {
            JSONObject root = new JSONObject(json);
            JSONObject files = root.optJSONObject("files");
            if (files == null) return 0;
            String stats = optString(files, "play_stats.json");
            if (stats == null || stats.length() < 3) return 0;
            return new JSONObject(stats).optJSONObject("tracks") == null
                    ? new JSONObject(stats).length()
                    : new JSONObject(stats).optJSONObject("tracks").length();
        } catch (Throwable e) {
            return 0;
        }
    }

    // ---------------------------------------------------------------- 导入

    /** 导入结果 */
    public static final class Result {
        public boolean ok;
        public int filesRestored;
        public String message = "";
    }

    /**
     * 把备份写回私有目录。
     *
     * 覆盖前会先把现有文件改名成 .before-import —— 导错了还能找回来，
     * 不用让用户为一个误操作付出代价。
     */
    public static Result importFrom(Context c, String json) {
        Result r = new Result();
        if (json == null || json.trim().length() == 0) {
            r.message = "备份文件是空的";
            return r;
        }
        try {
            JSONObject root = new JSONObject(json);
            if (!"DuoleMusic".equals(optString(root, "app"))) {
                r.message = "这不是 DuoleMusic 的备份文件";
                return r;
            }
            int format = root.optInt("format", 0);
            if (format <= 0 || format > FORMAT) {
                r.message = "备份格式版本不支持（" + format + "）";
                return r;
            }
            JSONObject files = root.optJSONObject("files");
            if (files == null) {
                r.message = "备份里没有数据";
                return r;
            }

            for (String name : FILES) {
                String content = optString(files, name);
                if (content == null || content.length() < 2) continue;

                File target = new File(c.getFilesDir(), name);
                if (target.exists()) {
                    // 先留一份现场，导错了能手工还原
                    File bak = new File(c.getFilesDir(), name + ".before-import");
                    if (bak.exists()) bak.delete();
                    target.renameTo(bak);
                }
                writeFile(target, content);
                r.filesRestored++;
            }

            r.ok = r.filesRestored > 0;
            r.message = r.ok
                    ? "已恢复 " + r.filesRestored + " 项数据"
                    : "备份里没有可用数据";
            return r;
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.soft("backup.import", e);
            r.message = "备份文件解析失败：" + e.getClass().getSimpleName();
            return r;
        }
    }

    // ---------------------------------------------------------------- IO

    private static String readFile(File f) {
        if (f == null || !f.isFile() || f.length() == 0) return null;
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable e) {
            return null;
        }
    }

    private static boolean writeFile(File f, String content) {
        try {
            File tmp = new File(f.getAbsolutePath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(content.getBytes("UTF-8"));
                out.flush();
            } finally {
                out.close();
            }
            if (!tmp.renameTo(f)) {
                f.delete();
                return tmp.renameTo(f);
            }
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * Android org.json 的 optString 在值为 JSON null 时返回字面量 "null"，
     * 会把一个空字符串变成两个字符的垃圾。统一走这个。
     */
    private static String optString(JSONObject o, String key) {
        if (o == null) return null;
        Object v = o.opt(key);
        if (v == null || v == org.json.JSONObject.NULL) return null;
        String s = String.valueOf(v);
        return "null".equals(s) ? null : s;
    }

    /** 供界面显示：备份包含哪几项的清单 */
    public static List<String> describe(String json) {
        List<String> out = new ArrayList<>();
        try {
            JSONObject root = new JSONObject(json);
            JSONObject files = root.optJSONObject("files");
            if (files == null) return out;
            if (optString(files, "play_stats.json") != null) out.add("播放次数");
            if (optString(files, "playlists.json") != null) out.add("播放列表");
            if (optString(files, "last_play.json") != null) out.add("上次播放");
            if (optString(files, "listen_log.json") != null) out.add("听歌记录");
            String text = optString(root, "exportedAtText");
            if (text != null) out.add("导出于 " + text);
        } catch (Throwable ignored) {
        }
        return out;
    }
}
