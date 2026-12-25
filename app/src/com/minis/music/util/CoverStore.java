package com.minis.music.util;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import com.minis.music.data.Track;

import java.io.File;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 封面仓库：从音频标签里抽图 → 降采样存成 jpg 缓存 → 内存 LruCache。
 * 用户的 FLAC 单曲最大 259MB，直接反复 getEmbeddedPicture 会卡死列表，必须缓存。
 */
public final class CoverStore {

    /**
     * 磁盘缓存尺寸。取 1200 而不是 640：
     * 播放页全屏封面要 1080px 宽，缓存小于这个值就得放大 —— 一定会糊。
     * 我们下载的封面是 800×800，1200 的上限对它们没影响（不放大），
     * 但如果以后抓到更大的图（1400/3000），也能保住播放页的清晰度。
     */
    private static final int DISK_PX = 1200;

    /**
     * 缓存版本。改了编码方式/尺寸/质量就 +1，让旧的缓存自动失效。
     * 不做这件事的话，升级后用户看到的还是旧的低质量缩略图，
     * 会以为"改了没用"。
     */
    private static final int CACHE_VERSION = 3;
    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> MEM =
            new LruCache<String, Bitmap>(24 * 1024 * 1024) {
                @Override
                protected int sizeOf(String k, Bitmap b) {
                    return b.getByteCount();
                }
            };

    /**
     * 系统内存吃紧时释放缓存。
     *
     * 64MB 的位图缓存对一个音乐 App 来说太贪了 ——
     * 日志显示进程被反复回收，内存可能是主要原因之一。降到 24MB，
     * 再配合 onTrimMemory 主动清，能显著降低被杀概率。
     */
    public static void trimMemory() {
        try {
            MEM.evictAll();
        } catch (Throwable ignored) {}
    }

    public interface Cb {
        void onCover(Bitmap bmp);
    }

    private CoverStore() {}

    public static File dir(Context c) {
        File d = new File(c.getCacheDir(), "covers");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** 缓存文件名带上版本号，改配置后旧文件自然被忽略 */
    private static String cacheName(String path) {
        return key(path) + "_v" + CACHE_VERSION + ".jpg";
    }

    private static String key(String path) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] h = md.digest(path.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : h) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(path.hashCode());
        }
    }

    /**
     * 清掉某首曲目的封面缓存（内存 + 磁盘）。
     * 写入新封面后必须调，否则旧的缩略图会一直顶在前面。
     */
    public static void invalidate(Context ctx, Track t) {
        if (t == null) return;
        String base = key(t.path);
        // 内存缓存：把所有尺寸的都删掉
        for (int px : new int[]{40, 42, 46, 50, 120, 200, 300, 640, 900, 1024}) {
            MEM.remove(base + "@" + px);
        }
        // 磁盘缓存（新旧版本的都删）
        try {
            File f = new File(dir(ctx), cacheName(t.path));
            if (f.exists()) f.delete();
            File old = new File(dir(ctx), base + ".jpg");
            if (old.exists()) old.delete();
        } catch (Exception ignored) {}
    }

    public static void load(final Context ctx, final Track t, final int px, final Cb cb) {
        final String k = key(t.path) + "@" + px;
        Bitmap hit = MEM.get(k);
        if (hit != null) {
            try {
                if (ctx instanceof android.app.Activity
                        && ((android.app.Activity) ctx).isDestroyed()) return;
                cb.onCover(hit);
            } catch (Throwable e) {
                com.minis.music.util.CrashLog.soft("CoverStore.hit", e);
            }
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                final Bitmap b = loadBlocking(ctx, t, px);
                if (b != null) MEM.put(k, b);
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        // 回调时 Activity 可能已经销毁 → 再碰 View 就崩。
                        // 这里用 isDestroyed 判断（API 17+），拿不到就保守放行。
                        try {
                            if (ctx instanceof android.app.Activity
                                    && ((android.app.Activity) ctx).isDestroyed()) {
                                return;
                            }
                        } catch (Throwable ignored) {}
                        try {
                            cb.onCover(b);
                        } catch (Throwable e) {
                            com.minis.music.util.CrashLog.soft("CoverStore.cb", e);
                        }
                    }
                });
            }
        });
    }

    private static Bitmap loadBlocking(Context ctx, Track t, int px) {
        File f = new File(dir(ctx), cacheName(t.path));
        if (f.exists() && f.length() > 0) {
            // 不再比较 mtime：写标签会让 flac 变新，但封面文件没变，
            // 用 mtime 判断会不断重建缓存。需要失效时走 invalidate()。
            Bitmap b = decode(f.getAbsolutePath(), px);
            if (b != null) return b;
        }
        // 旁挂图（同名 jpg / 目录 cover.jpg）优先，比内嵌图快得多，也不用解析整个容器
        if (t.artPath != null && t.artPath.length() > 0) {
            int want = Math.min(DISK_PX, Math.max(px, 320));
            Bitmap fromFile = t.artPath.startsWith("content://")
                    ? decodeStream(ctx, t.artPath, want)
                    : decode(t.artPath, want);
            if (fromFile != null) {
                saveCache(f, fromFile);
                if (px >= DISK_PX) return fromFile;
                return scale(fromFile, px);
            }
        }
        if (!t.hasArt) return null;
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        byte[] art = null;
        try {
            if (t.path.startsWith("content://")) {
                r.setDataSource(ctx, android.net.Uri.parse(t.path));
            } else {
                r.setDataSource(t.path);
            }
            art = r.getEmbeddedPicture();
        } catch (Exception ignored) {
        } finally {
            try { r.release(); } catch (Exception ignored) {}
        }
        if (art == null || art.length == 0) return null;

        Bitmap full = null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(art, 0, art.length, o);
            o.inSampleSize = CoverMath.sampleFor(o.outWidth, o.outHeight, DISK_PX);
            o.inJustDecodeBounds = false;
            // ★ 必须 ARGB_8888。RGB_565 只有 16bit 色深（每通道 5/6/5），
            // 封面的渐变和大面积同色区会出现明显色带，看起来就是"不清晰"。
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            full = BitmapFactory.decodeByteArray(art, 0, art.length, o);
        } catch (Throwable ignored) {
        }
        if (full == null) return null;

        saveCache(f, full);

        if (px >= DISK_PX) return full;
        return scale(full, px);
    }

    private static void saveCache(File f, Bitmap bmp) {
        try {
            FileOutputStream o = new FileOutputStream(f);
            try {
                bmp.compress(Bitmap.CompressFormat.JPEG, 95, o);
            } finally {
                o.close();
            }
        } catch (Exception ignored) {}
    }

    /**
     * 从 content:// 流解码位图。
     *
     * SAF 下拿不到 File，只能读流。BitmapFactory 的 inSampleSize 需要先知道尺寸，
     * 所以读两次：第一次只解边界，第二次真正解码。流要重新打开（不能 seek）。
     */
    private static Bitmap decodeStream(Context ctx, String uri, int px) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            java.io.InputStream in1 = ctx.getContentResolver().openInputStream(
                    android.net.Uri.parse(uri));
            if (in1 == null) return null;
            try {
                BitmapFactory.decodeStream(in1, null, o);
            } finally {
                try { in1.close(); } catch (Throwable ignored) {}
            }
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;

            o.inSampleSize = CoverMath.sampleFor(o.outWidth, o.outHeight, px);
            o.inJustDecodeBounds = false;
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;

            java.io.InputStream in2 = ctx.getContentResolver().openInputStream(
                    android.net.Uri.parse(uri));
            if (in2 == null) return null;
            Bitmap b;
            try {
                b = BitmapFactory.decodeStream(in2, null, o);
            } finally {
                try { in2.close(); } catch (Throwable ignored) {}
            }
            if (b == null) return null;
            return Math.min(b.getWidth(), b.getHeight()) <= px * 1.35f ? b : scale(b, px);
        } catch (Throwable e) {
            return null;
        }
    }

    private static Bitmap decode(String path, int px) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, o);
            o.inSampleSize = CoverMath.sampleFor(o.outWidth, o.outHeight, px);
            o.inJustDecodeBounds = false;
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap b = BitmapFactory.decodeFile(path, o);
            if (b == null) return null;
            // 短边已够就不缩（避免无谓的二次缩放）
            return Math.min(b.getWidth(), b.getHeight()) <= px * 1.35f ? b : scale(b, px);
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * 把图缩到"短边 = px"。
     *
     * ★ 必须按**短边**而不是长边算。CoverView 用的是 cover 效果
     * （等比铺满再裁），需要的是短边足够大。
     * 按长边缩的话：800×717 的封面貌似缩到 479，实际短边只有 429，
     * 再被 CoverView 放大到 479 —— 就糊了。非正方形封面全中招。
     */
    private static Bitmap scale(Bitmap src, int px) {
        int[] wh = CoverMath.scaledSize(src.getWidth(), src.getHeight(), px);
        if (wh[0] == src.getWidth() && wh[1] == src.getHeight()) return src;
        int w = wh[0], h = wh[1];
        try {
            // filter=true：双线性插值，边缘比 nearest 平滑得多
            return Bitmap.createScaledBitmap(src, w, h, true);
        } catch (Throwable e) {
            return src;
        }
    }

}
