package com.minis.music.util;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.util.ArrayList;
import java.util.List;

/**
 * 用 SAF 遍历目录、读文件。取代 File.listFiles() / FileInputStream。
 *
 * 关键对比：
 *   File API                    →  SAF
 *   dir.listFiles()             →  查 children Uri（一次 ContentResolver 查询）
 *   file.length()               →  COLUMN_SIZE
 *   file.lastModified()         →  COLUMN_LAST_MODIFIED
 *   new FileInputStream(f)      →  openInputStream(uri)
 *   new File(dir, name)         →  buildChildDocumentsUriUsingTree(tree, docId)
 *
 * 性能说明：SAF 每层目录都要一次 ContentResolver 查询，比 listFiles() 慢。
 * 23 个文件无所谓，上千首会明显变慢，所以扫描结果仍然走 index.json 缓存，
 * 只在文件真的变了时才重读元信息。
 */
public final class SafFs {

    /** 一个文件在 SAF 下的描述 */
    public static final class Entry {
        public String uri = "";
        public String name = "";
        public String docId = "";
        public long size;
        public long mtime;
        /** 相对授权根目录的路径，用来展示和当作稳定 key */
        public String relPath = "";

        @Override
        public String toString() {
            return relPath + " (" + size + "B)";
        }
    }

    private SafFs() {}

    /**
     * 递归列出目录下所有文件（跳过子目录里的隐藏项）。
     *
     * @param tree     授权根 Uri
     * @param parentId 当前目录的 documentId
     * @param prefix   累计的相对路径（用于生成 relPath）
     */
    public static void listTree(Context ctx, Uri tree, String parentId,
                                String prefix, List<Entry> out, int depth) {
        if (depth > 8 || out.size() > 20000) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId);
        Cursor c = null;
        List<String[]> dirs = new ArrayList<>();
        try {
            c = ctx.getContentResolver().query(children, new String[]{
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED
            }, null, null, null);
            if (c == null) return;

            while (c.moveToNext()) {
                String docId = c.getString(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                long size = c.isNull(3) ? 0 : c.getLong(3);
                long mtime = c.isNull(4) ? 0 : c.getLong(4);
                if (name == null || name.length() == 0) continue;
                if (name.startsWith(".")) continue;
                if (SKIP_DIRS.contains(name) && DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    continue;
                }

                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    dirs.add(new String[]{docId, name});
                    continue;
                }
                Entry e = new Entry();
                e.docId = docId;
                e.name = name;
                e.size = size;
                e.mtime = mtime;
                e.relPath = prefix + name;
                e.uri = DocumentsContract.buildDocumentUriUsingTree(tree, docId).toString();
                out.add(e);
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }

        for (String[] d : dirs) {
            listTree(ctx, tree, d[0], prefix + d[1] + "/", out, depth + 1);
        }
    }

    private static final java.util.Set<String> SKIP_DIRS = new java.util.HashSet<>();
    static {
        java.util.Collections.addAll(SKIP_DIRS, "Android", ".thumbnails", ".trash",
                "LOST.DIR", "Notifications", "Ringtones", "Alarms");
    }

    /** 打开文件输入流 */
    public static java.io.InputStream openIn(Context ctx, String uri) {
        try {
            return ctx.getContentResolver().openInputStream(Uri.parse(uri));
        } catch (Throwable e) {
            return null;
        }
    }

    /** 读整个文件（歌词、封面这类小文件用） */
    public static byte[] readAll(Context ctx, String uri, int maxBytes) {
        java.io.InputStream in = openIn(ctx, uri);
        if (in == null) return null;
        try {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > maxBytes) break;
            }
            return bo.toByteArray();
        } catch (Throwable e) {
            return null;
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
    }

    /**
     * 在某个目录下按名字找文件（用于找同名 .lrc / .jpg）。
     *
     * @param dirUri 目录的 document uri
     */
    public static String findChild(Context ctx, Uri tree, String dirDocId, String fileName) {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dirDocId);
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(children, new String[]{
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME
            }, null, null, null);
            if (c == null) return null;
            while (c.moveToNext()) {
                String name = c.getString(1);
                if (fileName.equalsIgnoreCase(name)) {
                    return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                            .toString();
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }
        return null;
    }

    /** 取某个文件的父目录 documentId */
    public static String parentOf(String docId) {
        if (docId == null) return null;
        int i = docId.lastIndexOf('/');
        if (i <= 0) return null;
        return docId.substring(0, i);
    }
}
