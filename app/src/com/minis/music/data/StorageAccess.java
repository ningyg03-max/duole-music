package com.minis.music.data;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;

import java.io.File;

/**
 * 「所有文件访问权限」的可选支持。
 *
 * 为什么需要：SAF 下音频路径是 content://，只能整块读写。
 * 写 FLAC/MP3 标签本质是改文件头部一小块，走 SAF 就要把 92MB 复制两遍
 * （5~15 秒），而且第 ③ 步中断会损坏原文件 —— 无损音乐通常没有备份。
 *
 * 拿到真实文件路径后，TagWriter 可以原地随机访问改标签，瞬间完成，零风险。
 *
 * 设计原则：**完全可选**。没授权时一切照旧（改标签只存在应用内），
 * 不弹窗骚扰，不降级功能，只是不能写回文件。
 */
public final class StorageAccess {

    private StorageAccess() {}

    /** Android 11+ 才有「所有文件访问」这个概念 */
    public static boolean supported() {
        return Build.VERSION.SDK_INT >= 30;
    }

    /** 是否已经真的拿到权限 */
    public static boolean granted(Context c) {
        if (!supported()) {
            // Android 10 及以下用传统存储权限，这里不做处理 ——
            // 现在 minSdk 26，但真机上基本都 >= 30，走下面这条路
            return hasLegacy(c);
        }
        try {
            return Environment.isExternalStorageManager();
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean hasLegacy(Context c) {
        return c.checkSelfPermission("android.permission.WRITE_EXTERNAL_STORAGE")
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /**
     * 跳到系统授权页。
     *
     * 注意：这是「设置里的一个开关」，不是普通运行时权限弹窗 ——
     * 必须引导用户手动打开，App 无法直接获得。
     */
    public static Intent settingsIntent(Context c) {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Intent i = new Intent(
                        android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                i.setData(Uri.parse("package:" + c.getPackageName()));
                return i;
            } catch (Throwable ignored) {
                // 有些 ROM（三星常见）没有这个 Activity，退回通用页面
            }
        }
        // 通用页：列出所有申请了该权限的应用，用户自己点进去开
        return new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
    }

    /**
     * 给出「特殊访问权限」的入口（三星等 ROM 的入口在这里，
     * 不在「应用 → 权限」页面里）。
     */
    public static Intent specialAccessIntent(Context c) {
        try {
            return new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                    .setData(Uri.parse("package:" + c.getPackageName()));
        } catch (Throwable ignored) {
            return new Intent(android.provider.Settings.ACTION_SETTINGS);
        }
    }

    // ------------------------------------------------------------ 路径解析

    /**
     * 把 content:// 音频 URI 解析成真实文件路径。
     *
     * @return 真实路径；解析不出来返回 null（调用方应退回「只存在应用内」）
     */
    public static String realPath(Context c, String pathOrUri) {
        if (pathOrUri == null || pathOrUri.length() == 0) return null;

        // 已经是普通路径
        if (!pathOrUri.startsWith("content://")) {
            File f = new File(pathOrUri);
            return f.isFile() ? f.getAbsolutePath() : null;
        }

        Uri uri = Uri.parse(pathOrUri);
        try {
            // 1) Downloads 文档
            String p = tryDocumentsContract(c, uri);
            if (p != null) return p;
            // 2) MediaStore（大多数外部存储音频走这条）
            p = tryMediaStore(c, uri);
            if (p != null) return p;
            // 3) 通用：查 _data 列
            p = tryDataColumn(c, uri);
            if (p != null) return p;
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String tryDocumentsContract(Context c, Uri uri) {
        try {
            if (!DocumentsContract.isDocumentUri(c, uri)) return null;
            String docId = DocumentsContract.getDocumentId(uri);
            if (docId == null) return null;

            String authority = uri.getAuthority();
            if (authority != null && authority.contains("externalstorage")) {
                // primary:Music/xxx.flac  →  /storage/emulated/0/Music/xxx.flac
                int colon = docId.indexOf(':');
                if (colon < 0) return null;
                String volume = docId.substring(0, colon);
                String rel = docId.substring(colon + 1);

                String root;
                if ("primary".equalsIgnoreCase(volume)) {
                    root = Environment.getExternalStorageDirectory().getAbsolutePath();
                } else if ("home".equalsIgnoreCase(volume)) {
                    root = Environment.getExternalStorageDirectory().getAbsolutePath()
                            + "/Documents";
                } else {
                    // 可移动 SD 卡：/storage/XXXX-XXXX
                    root = "/storage/" + volume;
                }
                File f = new File(root, rel);
                return f.isFile() ? f.getAbsolutePath() : null;
            }

            if (authority != null && authority.equals(MediaStore.AUTHORITY)) {
                // media/external/audio/media/123
                String[] parts = docId.split(":");
                if (parts.length == 2 && "audio".equals(parts[0])) {
                    return queryMediaStoreById(c, parts[1]);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String tryMediaStore(Context c, Uri uri) {
        try {
            if (!"content".equals(uri.getScheme())) return null;
            String authority = uri.getAuthority();
            if (authority == null || !authority.equals(MediaStore.AUTHORITY)) return null;
            // 最后一节通常是 id
            String last = uri.getLastPathSegment();
            if (last == null) return null;
            return queryMediaStoreById(c, last);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String queryMediaStoreById(Context c, String id) {
        Cursor cur = null;
        try {
            Uri base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            cur = c.getContentResolver().query(base,
                    new String[]{MediaStore.Audio.Media.DATA},
                    MediaStore.Audio.Media._ID + "=?", new String[]{id}, null);
            if (cur != null && cur.moveToFirst()) {
                String p = cur.getString(0);
                if (p != null && new File(p).isFile()) return p;
            }
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable ignored) {}
        }
        return null;
    }

    private static String tryDataColumn(Context c, Uri uri) {
        Cursor cur = null;
        try {
            ContentResolver r = c.getContentResolver();
            cur = r.query(uri, new String[]{"_data"}, null, null, null);
            if (cur != null && cur.moveToFirst()) {
                String p = cur.getString(0);
                if (p != null && new File(p).isFile()) return p;
            }
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable ignored) {}
        }
        return null;
    }
}
