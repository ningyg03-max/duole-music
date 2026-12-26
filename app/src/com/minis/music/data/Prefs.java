package com.minis.music.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** 应用偏好：扫描目录、界面选项。用 SharedPreferences，不引入第三方库。 */
public final class Prefs {

    private static final String PREF = "music_prefs";
    private static final String KEY_DIRS = "scan_dirs";

    private Prefs() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /** 常见候选目录（设置页展示用） */
    public static List<File> candidates() {
        List<File> out = new ArrayList<>();
        add(out, Environment.DIRECTORY_MUSIC);
        add(out, Environment.DIRECTORY_DOWNLOADS);
        add(out, Environment.DIRECTORY_DOCUMENTS);
        File base = Environment.getExternalStorageDirectory();
        if (base != null) {
            out.add(base);
            // 常见的中文曲库目录名
            for (String n : new String[]{"音乐", "Music2", "songs", "Songs", "audio", "Audio"}) {
                File f = new File(base, n);
                if (f.isDirectory() && !out.contains(f)) out.add(f);
            }
        }
        return out;
    }

    private static void add(List<File> out, String dirName) {
        File f = Environment.getExternalStoragePublicDirectory(dirName);
        if (f != null && f.isDirectory() && !out.contains(f)) out.add(f);
    }

    /** 用户选中的扫描目录；没选过就返回默认（Music + Download） */
    public static List<File> scanDirs(Context c) {
        String saved = prefs(c).getString(KEY_DIRS, null);
        List<File> out = new ArrayList<>();
        if (saved == null) {
            File music = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_MUSIC);
            if (music != null && music.isDirectory()) out.add(music);
            File dl = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS);
            if (dl != null && dl.isDirectory()) out.add(dl);
            if (out.isEmpty()) {
                File base = Environment.getExternalStorageDirectory();
                if (base != null) out.add(base);
            }
            return out;
        }
        for (String p : saved.split("\n")) {
            if (p.trim().length() == 0) continue;
            File f = new File(p.trim());
            if (f.isDirectory()) out.add(f);
        }
        // 全部失效时兜底
        if (out.isEmpty()) {
            File base = Environment.getExternalStorageDirectory();
            if (base != null) out.add(base);
        }
        return out;
    }

    public static void setScanDirs(Context c, List<File> dirs) {
        StringBuilder sb = new StringBuilder();
        for (File f : dirs) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(f.getAbsolutePath());
        }
        prefs(c).edit().putString(KEY_DIRS, sb.toString()).apply();
    }

    public static boolean isUsingDefaults(Context c) {
        return prefs(c).getString(KEY_DIRS, null) == null;
    }

    private static final String KEY_COMPAT = "compat_mode";

    /** 兼容模式：强制走 MediaPlayer，绕开高解析管线（排查问题用） */
    public static boolean compatMode(Context c) {
        return prefs(c).getBoolean(KEY_COMPAT, false);
    }

    public static void setCompatMode(Context c, boolean on) {
        prefs(c).edit().putBoolean(KEY_COMPAT, on).apply();
    }

    /**
     * 响度均衡开关。
     *
     * 默认关闭，而且**必须**默认关闭：开了之后会对 PCM 做增益，
     * bit-perfect 就没了。用户选了高解析直通，就不该被偷偷改动信号。
     * 想要"切歌音量一致"的人自己去设置里开。
     */
    private static final String KEY_LOUDNESS = "loudness_normalize";

    public static boolean loudnessNorm(Context c) {
        return prefs(c).getBoolean(KEY_LOUDNESS, false);
    }

    public static void setLoudnessNorm(Context c, boolean on) {
        prefs(c).edit().putBoolean(KEY_LOUDNESS, on).apply();
    }

    /** 自动播放相似歌曲：队列播完后从本地曲库续播气质接近的歌。默认开。 */
    private static final String KEY_AUTOPLAY = "autoplay_similar";

    public static boolean autoplaySimilar(Context c) {
        return prefs(c).getBoolean(KEY_AUTOPLAY, true);
    }

    public static void setAutoplaySimilar(Context c, boolean on) {
        prefs(c).edit().putBoolean(KEY_AUTOPLAY, on).apply();
    }

    public static void resetScanDirs(Context c) {
        prefs(c).edit().remove(KEY_DIRS).apply();
    }

    // 24bit 在线音乐：首次点卡片先看引导页，之后直接交给 Chrome。
    private static final String KEY_ONLINE_GUIDE = "online_chrome_started_v2";

    public static boolean onlineChromeStarted(Context c) {
        return prefs(c).getBoolean(KEY_ONLINE_GUIDE, false);
    }

    public static void setOnlineChromeStarted(Context c) {
        prefs(c).edit().putBoolean(KEY_ONLINE_GUIDE, true).apply();
    }
}
