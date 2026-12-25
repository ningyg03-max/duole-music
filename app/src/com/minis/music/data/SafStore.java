package com.minis.music.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

/**
 * SAF（Storage Access Framework）授权管理。
 *
 * 为什么用它代替 MANAGE_EXTERNAL_STORAGE：
 *   我们要读与歌曲同名的 .lrc 歌词，而 READ_MEDIA_AUDIO 只给音频类文件的访问，
 *   .lrc 属于「非媒体文件」读不到 —— 所以之前申请了「所有文件访问权限」。
 *   但那是 Android 里最敏感的权限（Play 只发给文件管理器类应用），
 *   一个 debug 签名的 APK 带着它，Samsung Auto Blocker 会直接标记为安全威胁。
 *
 *   SAF 的做法是：用户自己点选一个文件夹授权，我们只对**这一个文件夹**有读写权。
 *   语义清楚、权限最小，而且不需要任何存储权限声明。
 */
public final class SafStore {

    private static final String PREF = "saf_prefs";
    private static final String KEY_TREE = "tree_uri";

    private SafStore() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /** 保存用户选中的文件夹（必须在拿到持久授权之后调用） */
    public static void setTreeUri(Context c, Uri uri) {
        prefs(c).edit().putString(KEY_TREE, uri == null ? "" : uri.toString()).apply();
    }

    /** 取已授权的文件夹；没有返回 null */
    public static Uri treeUri(Context c) {
        String s = prefs(c).getString(KEY_TREE, "");
        if (s == null || s.length() == 0) return null;
        try {
            Uri u = Uri.parse(s);
            return android.provider.DocumentsContract.isTreeUri(u) ? u : null;
        } catch (Throwable e) {
            return null;
        }
    }

    public static boolean hasAccess(Context c) {
        return treeUri(c) != null;
    }

    public static void clear(Context c) {
        prefs(c).edit().remove(KEY_TREE).apply();
    }
}
