package com.minis.music.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;

import java.io.OutputStream;

/**
 * SAF 版写入：同名 .lrc / .jpg 旁挂文件。
 *
 * 标签写入（改音频容器）在 SAF 下代价太高 —— 要读完整文件到内存再写回，
 * 用户的单曲平均 93MB、最大 247MB，一次操作几十秒且内存吃紧。
 * 所以这里只做「旁挂文件」，标签写回暂不提供（会给出明确提示）。
 */
public final class SafWriter {

    public static class Result {
        public boolean ok;
        public String message = "";
        /** 写成功后的文件 uri */
        public String uri = "";
        /** 拿不到真实路径，调用方可以改用 SAF 整文件重写（慢但可行） */
        public boolean needSafFallback;
    }

    private SafWriter() {}

    /**
     * 在「和音频同一个目录」里写一个同名文件（覆盖已存在的）。
     *
     * @param audioUri 音频的 content:// URI
     * @param suffix   新文件后缀，如 ".lrc" / ".jpg"
     */
    public static Result writeSibling(Context ctx, String audioUri, String suffix,
                                      byte[] data, String mime) {
        Result r = new Result();
        Uri tree = SafStore.treeUri(ctx);
        if (tree == null) {
            r.message = "还没有授权音乐文件夹";
            return r;
        }
        try {
            String docId = android.provider.DocumentsContract.getDocumentId(
                    Uri.parse(audioUri));
            String dirId = parentOf(docId);
            if (dirId == null) {
                r.message = "拿不到音频所在目录";
                return r;
            }
            String name = baseName(docId) + suffix;

            // 先找同名文件，有就覆盖
            String existing = findChild(ctx, tree, dirId, name);
            if (existing != null) {
                OutputStream out = ctx.getContentResolver().openOutputStream(
                        Uri.parse(existing), "wt");
                if (out == null) {
                    r.message = "无法打开 " + name;
                    return r;
                }
                try {
                    out.write(data);
                } finally {
                    out.close();
                }
                long len = safeSize(ctx, Uri.parse(existing));
                if (len != data.length) {
                    r.message = "覆盖不完整（" + len + "/" + data.length + " 字节）";
                    return r;
                }
                r.ok = true;
                r.uri = existing;
                r.message = "已覆盖 " + name;
                return r;
            }

            // 没有就新建。
            //
            // ⚠️ MIME 必须用 application/octet-stream，不能用 text/plain：
            //   传 text/plain 时部分 provider（比如媒体存储）会按 MIME
            //   自动补 .txt 后缀 —— 生成 "xxx.lrc.txt"，
            //   而配对逻辑只认 ".lrc"，结果就是"提示已保存但歌词不显示"。
            //   实测用户机器上已经积累了 26 个 .lrc.txt 文件。
            Uri dirUri = android.provider.DocumentsContract
                    .buildChildDocumentsUriUsingTree(tree, dirId);
            Uri created = android.provider.DocumentsContract.createDocument(
                    ctx.getContentResolver(), dirUri, "application/octet-stream", name);
            if (created == null) {
                r.message = "创建 " + name + " 失败（可能没有写权限）";
                return r;
            }
            OutputStream out = ctx.getContentResolver().openOutputStream(created);
            if (out == null) {
                r.message = "无法写入 " + name;
                return r;
            }
            try {
                out.write(data);
            } finally {
                out.close();
            }
            r.uri = created.toString();
            // 回读校验：真的写进去了才算成功。
            // 有些 provider 会静默失败（或改了文件名），不校验就会
            // 出现"提示已保存但文件不存在"。
            long writtenLen = safeSize(ctx, created);
            String actualName = safeName(ctx, created);
            if (writtenLen != data.length) {
                r.message = "写入不完整（" + writtenLen + "/" + data.length + " 字节）";
                return r;
            }
            if (actualName != null && !actualName.equalsIgnoreCase(name)) {
                // provider 可能给文件加了后缀（比如 .lrc → .lrc.txt），
                // 那样下次就配不上了，必须如实告诉用户
                r.ok = true;
                r.message = "已保存为 " + actualName + "（名字被系统改了）";
                return r;
            }
            r.ok = true;
            r.message = "已新建 " + name;
            return r;
        } catch (Throwable e) {
            r.message = "写入失败：" + e.getMessage();
            return r;
        }
    }

    /**
     * 歌词内容是否有效。
     *
     * 必须有实际文字，且不能是字面量 "null" ——
     * Android 的 org.json 在值为 JSON null 时会把 "null" 当字符串返回，
     * 这个值曾经被直接写进 4 个 .lrc 文件（每个只有 4 字节）。
     */
    public static boolean isUsableLyric(String lrc) {
        if (lrc == null) return false;
        String t = lrc.trim();
        if (t.length() < 8) return false;                  // 至少几行
        if ("null".equalsIgnoreCase(t)) return false;
        if ("[]".equals(t) || "{}".equals(t)) return false;
        return true;
    }

    /** 写歌词（UTF-8） */
    public static Result writeLyrics(Context ctx, String audioUri, String lrc) {
        Result r = new Result();
        if (!isUsableLyric(lrc)) {
            r.message = "歌词内容无效（" + (lrc == null ? "null"
                    : lrc.trim().length() + " 字符") + "），已跳过写入";
            return r;
        }
        try {
            return writeSibling(ctx, audioUri, ".lrc",
                    lrc.getBytes("UTF-8"), "text/plain");
        } catch (Throwable e) {
            r.message = "编码失败：" + e.getMessage();
            return r;
        }
    }

    /** 写封面（JPEG 92%） */
    public static Result writeCover(Context ctx, String audioUri, Bitmap bmp) {
        try {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 92, bo);
            return writeSibling(ctx, audioUri, ".jpg", bo.toByteArray(), "image/jpeg");
        } catch (Throwable e) {
            Result r = new Result();
            r.message = "编码失败：" + e.getMessage();
            return r;
        }
    }

    // ---------------------------------------------------------------- 内部
    private static String parentOf(String docId) {
        if (docId == null) return null;
        int i = docId.lastIndexOf('/');
        if (i <= 0) return null;
        return docId.substring(0, i);
    }

    private static String baseName(String docId) {
        if (docId == null) return "";
        int i = docId.lastIndexOf('/');
        String n = i >= 0 ? docId.substring(i + 1) : docId;
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    /** 读文件大小，失败返回 -1 */
    private static long safeSize(Context ctx, Uri uri) {
        android.database.Cursor c = null;
        try {
            c = ctx.getContentResolver().query(uri, new String[]{
                    android.provider.DocumentsContract.Document.COLUMN_SIZE
            }, null, null, null);
            if (c != null && c.moveToFirst()) {
                return c.isNull(0) ? -1 : c.getLong(0);
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }
        return -1;
    }

    /** 读文件实际显示名，失败返回 null */
    private static String safeName(Context ctx, Uri uri) {
        android.database.Cursor c = null;
        try {
            c = ctx.getContentResolver().query(uri, new String[]{
                    android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME
            }, null, null, null);
            if (c != null && c.moveToFirst()) {
                return c.isNull(0) ? null : c.getString(0);
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }
        return null;
    }

    /** 在指定目录里找同名子文件，返回它的 uri；没有返回 null */
    private static String findChild(Context ctx, Uri tree, String dirDocId, String name) {
        android.database.Cursor c = null;
        try {
            Uri children = android.provider.DocumentsContract
                    .buildChildDocumentsUriUsingTree(tree, dirDocId);
            c = ctx.getContentResolver().query(children, new String[]{
                    android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME
            }, null, null, null);
            if (c == null) return null;
            while (c.moveToNext()) {
                String dn = c.getString(1);
                if (dn != null && dn.equalsIgnoreCase(name)) {
                    return android.provider.DocumentsContract
                            .buildDocumentUriUsingTree(tree, c.getString(0)).toString();
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }
        return null;
    }

    // ------------------------------------------------------------ 写音频标签（SAF 兜底）

    /**
     * 通过 SAF 重写整个音频文件来写入标签。
     *
     * 为什么需要：SAF 的 content:// 只能整块读写，改标签本质是改文件头部。
     * 没拿到「所有文件访问权限」时，这是唯一能把标签真正写进文件的办法。
     *
     * 为什么安全：
     *   ① 先在缓存里复制一份，在副本上做标签（TagWriter 内部还有一层
     *      临时文件 + 安全替换，绝不先删原文件）
     *   ② 校验副本结构完整后才开始覆盖原文件
     *   ③ 覆盖时如果中断，原文件可能损坏 —— 所以调用方必须
     *      事先取得用户同意，并全程显示进度
     *
     * 代价：一首 92MB 的 FLAC 约 5~15 秒（读一遍、写一遍）。
     *
     * @param onProgress 可选进度回调（0..100），传 null 不要进度
     */
    public static com.minis.music.data.TagWriter.Result writeTagsToUri(
            Context ctx, String audioUri, com.minis.music.data.Track t,
            Progress onProgress) {
        com.minis.music.data.TagWriter.Result r = new com.minis.music.data.TagWriter.Result();
        java.io.File tmp = null;
        try {
            Uri src = Uri.parse(audioUri);
            long total = safeSize(ctx, src);
            if (total <= 0) {
                // 有些 provider 不返回 COLUMN_SIZE，用 AssetFileDescriptor 再试
                total = afdSize(ctx, src);
            }

            // ① 复制到缓存
            //
            // ★ 临时文件必须保留原扩展名。
            //   TagWriter 是按扩展名（.flac / .mp3）分派格式的，
            //   之前用 ".tmp" 后缀 → 直接返回「暂不支持写这种格式的标签」，
            //   整条路径从一开始就不可能成功。
            tmp = new java.io.File(ctx.getCacheDir(),
                    "tagw_" + System.currentTimeMillis() + extOf(audioUri));
            java.io.InputStream in = ctx.getContentResolver().openInputStream(src);
            if (in == null) {
                r.message = "打不开音频文件";
                return r;
            }
            long copied = 0;
            try {
                java.io.FileOutputStream out = new java.io.FileOutputStream(tmp);
                try {
                    byte[] buf = new byte[256 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        copied += n;
                        if (onProgress != null && total > 0) {
                            onProgress.onProgress((int) (copied * 40 / total));
                        }
                    }
                } finally {
                    out.close();
                }
            } finally {
                try { in.close(); } catch (Throwable ignored) {}
            }
            if (copied <= 0) {
                r.message = "一个字节都没读到，文件打不开";
                return r;
            }
            if (total > 0 && copied != total) {
                r.message = "复制不完整（" + copied + "/" + total + " 字节）";
                return r;
            }
            // total 未知时以实际复制量为准（下面算进度都不会再除零）

            // ② 在副本上写标签（TagWriter 内部有自己的临时文件 + 安全替换）
            com.minis.music.data.TagWriter.Result w =
                    com.minis.music.data.TagWriter.writeTrack(tmp, t);
            if (!w.ok) {
                r.message = w.message;
                return r;
            }
            if (onProgress != null) onProgress.onProgress(55);

            // ③ 校验副本：大小合理且头部魔数正确，才允许覆盖原文件
            long newLen = tmp.length();
            if (newLen < 1024) {
                r.message = "生成的文件异常（" + newLen + " 字节），已中止";
                return r;
            }
            String head = readHead(tmp, 4);
            boolean looksFlac = "fLaC".equals(head);
            boolean looksMp3 = head.length() >= 2 && (head.charAt(0) == 'I' || head.charAt(1) == 'D'
                    || (head.charAt(0) & 0xFF) == 0xFF);
            if (!looksFlac && !looksMp3) {
                r.message = "生成的文件头不正确，已中止";
                return r;
            }

            // ④ 写回原 URI
            java.io.OutputStream os = ctx.getContentResolver().openOutputStream(src, "wt");
            if (os == null) {
                r.message = "无法打开原文件写入";
                return r;
            }
            long written = 0;
            try {
                java.io.FileInputStream fin = new java.io.FileInputStream(tmp);
                try {
                    byte[] buf = new byte[256 * 1024];
                    int n;
                    while ((n = fin.read(buf)) > 0) {
                        os.write(buf, 0, n);
                        written += n;
                        if (onProgress != null) {
                            onProgress.onProgress(55 + (int) (written * 45 / newLen));
                        }
                    }
                    os.flush();
                } finally {
                    try { fin.close(); } catch (Throwable ignored) {}
                }
            } finally {
                try { os.close(); } catch (Throwable ignored) {}
            }
            if (written != newLen) {
                r.message = "写回不完整（" + written + "/" + newLen + " 字节），文件可能已损坏";
                return r;
            }

            r.ok = true;
            r.message = "已写入文件（" + (newLen / 1048576) + " MB）";
            return r;
        } catch (Throwable e) {
            r.message = "写入失败：" + e.getClass().getSimpleName();
            return r;
        } finally {
            if (tmp != null) {
                try { tmp.delete(); } catch (Throwable ignored) {}
            }
        }
    }

    /** 从 URI 末段取扩展名；取不到返回 ".bin"（TagWriter 会明确报不支持，不会写坏） */
    private static String extOf(String uri) {
        try {
            String u = android.net.Uri.decode(uri);
            int slash = u.lastIndexOf('/');
            String name = slash >= 0 ? u.substring(slash + 1) : u;
            int dot = name.lastIndexOf('.');
            if (dot > 0 && name.length() - dot <= 6) {
                return name.substring(dot).toLowerCase();
            }
        } catch (Throwable ignored) {}
        return ".bin";
    }

    /** 用 AssetFileDescriptor 读文件长度（COLUMN_SIZE 拿不到时兜底） */
    private static long afdSize(Context ctx, Uri uri) {
        try {
            android.content.res.AssetFileDescriptor afd =
                    ctx.getContentResolver().openAssetFileDescriptor(uri, "r");
            if (afd != null) {
                long len = afd.getLength();
                afd.close();
                return len > 0 ? len : -1;
            }
        } catch (Throwable ignored) {}
        return -1;
    }

    /** 进度回调 */
    public interface Progress {
        void onProgress(int percent);
    }

    private static String readHead(java.io.File f, int n) {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            try {
                byte[] b = new byte[n];
                int got = in.read(b);
                if (got <= 0) return "";
                return new String(b, 0, got, "ISO-8859-1");
            } finally {
                in.close();
            }
        } catch (Throwable e) {
            return "";
        }
    }
}
