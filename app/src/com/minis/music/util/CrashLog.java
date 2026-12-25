package com.minis.music.util;

import android.content.Context;
import android.os.Build;
import android.os.Environment;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 把未捕获异常写到 Music 目录，方便在没有 adb 的情况下定位真机崩溃。
 * 用户什么也不用做，崩溃后 log 文件会自己出现在曲库里。
 */
public final class CrashLog {

    public static final String FILE_NAME = "_musicapp_crash.txt";
    public static final String LOG_FILE = "_musicapp_log.txt";

    private static volatile boolean installed = false;
    /** 私有目录下的日志目录（应用内绝对可写，作为公共目录的后备） */
    private static java.io.File privateDir;
    private static Context appContext;

    private CrashLog() {}

    public static void install(final Context ctx) {
        if (installed) return;
        installed = true;
        appContext = ctx.getApplicationContext();
        try {
            privateDir = new java.io.File(ctx.getFilesDir(), "logs");
            privateDir.mkdirs();
        } catch (Throwable ignored) {}
        installUiWatchdog();

        final Thread.UncaughtExceptionHandler def = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    write(ctx, t, e);
                } catch (Throwable ignored) {
                }
                if (def != null) def.uncaughtException(t, e);
            }
        });
    }

    /**
     * UI 卡顿监视：每秒向主线程投一个探针，量它多久才被执行。
     *
     * 为什么要它：ANR 发生后系统日志里只有「没有响应」，看不出卡在哪一步。
     * 这个探针能直接记下「主线程卡了 N 毫秒」，下次再出问题就有据可查。
     *
     * 探针本身很轻（一次 post + 一个 CountDownLatch），不占 CPU。
     */
    private static void installUiWatchdog() {
        try {
            final android.os.Handler main =
                    new android.os.Handler(android.os.Looper.getMainLooper());
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    while (true) {
                        try {
                            final long done = 0L;
                            final long[] ranAt = new long[1];
                            final java.util.concurrent.CountDownLatch latch =
                                    new java.util.concurrent.CountDownLatch(1);
                            final long sentAt = System.currentTimeMillis();
                            main.post(new Runnable() {
                                @Override
                                public void run() {
                                    ranAt[0] = System.currentTimeMillis();
                                    latch.countDown();
                                }
                            });
                            boolean ok = latch.await(15, java.util.concurrent.TimeUnit.SECONDS);
                            if (ok && ranAt[0] > 0) {
                                long blocked = ranAt[0] - sentAt;
                                if (blocked >= 1500) {
                                    // 直接从本线程同步落盘：这时候主线程正卡着
                                    sync("UI卡顿", "主线程阻塞 " + blocked + " ms");
                                }
                            } else if (!ok) {
                                sync("UI卡顿", "主线程阻塞超过 15 秒（几乎可以确定是 ANR）");
                            }
                            Thread.sleep(1000);
                        } catch (InterruptedException ie) {
                            return;
                        } catch (Throwable ignored) {
                            // 探针自己不能出事
                        }
                    }
                }
            }, "ui-watchdog");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            t.start();
        } catch (Throwable ignored) {
        }
    }

    /** 缓存结果：每次 log 都调 exists()/mkdirs()/canWrite() 是 5 次存储系统调用 */
    private static File cachedTarget;
    private static boolean targetResolved;

    public static File targetFile() {
        if (targetResolved) return cachedTarget;

        File music = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_MUSIC);
        if (music != null) {
            if (!music.exists()) music.mkdirs();
            if (music.isDirectory() && music.canWrite()) {
                cachedTarget = new File(music, FILE_NAME);
                targetResolved = true;
                return cachedTarget;
            }
        }
        File base = Environment.getExternalStorageDirectory();
        cachedTarget = base == null ? null : new File(base, FILE_NAME);
        targetResolved = true;
        return cachedTarget;
    }

    /** 存储状态变了（换授权目录等）时重新解析 */
    public static void resetTarget() {
        targetResolved = false;
        cachedTarget = null;
    }

    private static void write(Context ctx, Thread t, Throwable e) throws Exception {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        pw.println("=== 本地音乐 崩溃日志 ===");
        pw.println("时间: " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
                .format(new Date()));
        pw.println("设备: " + Build.MANUFACTURER + " " + Build.MODEL
                + " | Android " + Build.VERSION.RELEASE
                + " (SDK " + Build.VERSION.SDK_INT + ")");
        try {
            pw.println("版本: " + ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0).versionName);
        } catch (Throwable ignored) {
        }
        pw.println("线程: " + t.getName());
        pw.println();
        e.printStackTrace(pw);
        pw.flush();

        File f = targetFile();
        if (f == null) return;
        FileOutputStream out = new FileOutputStream(f, true);   // 追加，保留多次记录
        try {
            out.write(sw.toString().getBytes("UTF-8"));
            out.write("\n\n".getBytes("UTF-8"));
        } finally {
            out.close();
        }
    }

    /**
     * 记录一条普通日志（非崩溃）。
     * 播放失败这类问题通常不抛异常，只是没声音 —— 有日志才能定位。
     *
     * ★ 必须异步：这个方法是**从 UI 线程调用的**（布局、测量回调里都有），
     *   而它要写文件。之前是同步写两个位置（私有目录 + MUSIC 目录），
     *   扫描曲库时存储本身就很忙，一次写就可能阻塞上百毫秒 ——
     *   UI 线程每帧调几次，直接 ANR（用户实际遇到：扫描到 80/114 卡死）。
     *
     *   现在只做「入队」，由后台线程批量落盘。队列满了直接丢弃 ——
     *   日志丢掉无所谓，卡住界面才是事故。
     */
    public static void log(String tag, String msg) {
        try {
            android.util.Log.i("LocalMusic", tag + ": " + msg);
        } catch (Throwable ignored) {}

        // 高频调试日志做节流：同一条内容 1 秒内只记一次。
        // 布局/测量类日志每帧都触发，不去重能把存储写满。
        if (!shouldLog(tag, msg)) return;

        // 总量限流：异常爆发时（比如递归）每秒上千条日志会把日志本身变成负担
        if (!rateLimit()) return;

        String line = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.CHINA)
                .format(new Date()) + "  " + tag + "  " + msg + "\n";
        enqueue(line);
    }

    // ------------------------------------------------------------ 异步落盘

    /**
     * 每秒最多写多少条。
     *
     * 真实事故里同一秒写了上千条（递归爆栈，每条都记一次），
     * 日志本身变成了新的性能问题。这里做总量限流：
     * 超出就直接丢，宁可日志不全也不能让日志拖慢主线程。
     */
    private static final int MAX_PER_SECOND = 40;
    private static long secWindowStart = 0;
    private static int secCount = 0;

    private static boolean rateLimit() {
        long now = System.currentTimeMillis();
        if (now - secWindowStart >= 1000) {
            secWindowStart = now;
            secCount = 0;
        }
        if (secCount >= MAX_PER_SECOND) return false;
        secCount++;
        return true;
    }

    /** 待写队列。有界：满了丢最旧的，绝不阻塞调用方 */
    private static final java.util.concurrent.BlockingQueue<String> QUEUE =
            new java.util.concurrent.LinkedBlockingQueue<>(512);

    private static Thread writer;

    /** 节流用的最近记录：key → 上次记录时间 */
    private static final java.util.HashMap<String, Long> LAST_SEEN = new java.util.HashMap<>();

    /** 测试用：队列里还有多少条没写出去 */
    public static int pendingCount() {
        return QUEUE.size();
    }

    private static void enqueue(String line) {
        if (line == null) return;
        if (!QUEUE.offer(line)) {
            // 队列满：丢掉这条，不要用阻塞换完整性
            return;
        }
        if (writer == null || !writer.isAlive()) {
            synchronized (QUEUE) {
                if (writer == null || !writer.isAlive()) {
                    writer = new Thread(new Runnable() {
                        @Override
                        public void run() {
                            drain();
                        }
                    }, "crashlog-writer");
                    writer.setPriority(Thread.MIN_PRIORITY);
                    writer.start();
                }
            }
        }
    }

    /** 批量取出并写盘：最多攒 50 条或 300ms，一次性写，减少 open/close */
    private static void drain() {
        StringBuilder batch = new StringBuilder();
        while (true) {
            try {
                String first = QUEUE.poll(5, java.util.concurrent.TimeUnit.SECONDS);
                if (first == null) {
                    // 空闲一段时间就退出线程，下次有日志再起
                    if (QUEUE.isEmpty()) {
                        synchronized (QUEUE) {
                            if (QUEUE.isEmpty()) {
                                writer = null;
                                return;
                            }
                        }
                    }
                    continue;
                }
                batch.setLength(0);
                batch.append(first);
                String next;
                int n = 0;
                while (n++ < 50 && (next = QUEUE.poll()) != null) {
                    batch.append(next);
                }
                writeBatch(batch.toString().getBytes("UTF-8"));
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return;
            } catch (Throwable ignored) {
                // 写失败就继续，日志不值得让线程死掉
            }
        }
    }

    /** 写文件锁：后台刷盘线程和卡顿监视器可能同时写，串行化避免行交叉 */
    private static final Object WRITE_LOCK = new Object();

    /** 追加写入（只在后台线程调用，阻塞无所谓） */
    private static void appendTo(File file, byte[] bytes) {
        synchronized (WRITE_LOCK) {
            appendToLocked(file, bytes);
        }
    }

    private static void appendToLocked(File file, byte[] bytes) {
        try {
            java.io.FileOutputStream out = new java.io.FileOutputStream(file, true);
            try {
                out.write(bytes);
            } finally {
                out.close();
            }
        } catch (Throwable ignored) {}
    }

    private static void writeBatch(byte[] bytes) {
        // 1) 私有目录（一定可写）
        if (privateDir != null) {
            appendTo(new File(privateDir, LOG_FILE), bytes);
        }
        // 2) 公共 Music 目录（方便通过挂载读取；没有权限时静默失败）
        try {
            File f = targetFile();
            if (f != null) appendTo(new File(f.getParentFile(), LOG_FILE), bytes);
        } catch (Throwable ignored) {}
    }

    /**
     * 高频标签节流：同 tag+内容 1 秒内只记一条。
     *
     * 只对调试类标签生效（Layout / SquareBox / Inset / Play），
     * 播放失败这类低频关键日志不做限制。
     */
    /** 供测试直接验证节流规则（纯逻辑，不碰 Android） */
    public static boolean shouldLog(String tag, String msg) {
        if (tag == null) return true;
        boolean debugTag = "Layout".equals(tag) || "SquareBox".equals(tag)
                || "Inset".equals(tag) || "Play".equals(tag);
        if (!debugTag) return true;

        String key = tag + "|" + msg;
        long now = System.currentTimeMillis();
        synchronized (LAST_SEEN) {
            Long last = LAST_SEEN.get(key);
            if (last != null && now - last < 1000) return false;
            LAST_SEEN.put(key, now);
            // 防止 map 无限增长（正常用不到这么多不同内容）
            if (LAST_SEEN.size() > 200) LAST_SEEN.clear();
        }
        return true;
    }

    /**
     * 读出诊断日志全文，供「设置 → 导出诊断日志」使用。
     *
     * 为什么需要这个出口：日志同时往两个地方写（私有目录 + MUSIC 目录），
     * 但 MUSIC 目录需要存储权限，拿不到时只有私有目录有内容 ——
     * 而私有目录用户看不到、我也读不到。没有导出功能，
     * 出问题时就是两眼一抹黑。
     */
    public static String exportText() {
        StringBuilder sb = new StringBuilder();

        // 先把队列里还没落盘的刷出去，否则导出的日志缺最后几条
        try {
            StringBuilder pending = new StringBuilder();
            String line;
            while ((line = QUEUE.poll()) != null) pending.append(line);
            if (pending.length() > 0) {
                writeBatch(pending.toString().getBytes("UTF-8"));
            }
        } catch (Throwable ignored) {}

        if (privateDir != null) {
            String s1 = readText(new File(privateDir, LOG_FILE));
            if (s1 != null && s1.length() > 0) {
                sb.append("=== 运行日志 ===\n").append(s1).append("\n");
            }
            String s2 = readText(new File(privateDir, FILE_NAME));
            if (s2 != null && s2.length() > 0) {
                sb.append("=== 崩溃日志 ===\n").append(s2).append("\n");
            }
        }
        if (sb.length() == 0) {
            return "（还没有日志。播几首歌或复现问题后再导出。）\n";
        }
        sb.append("\n=== 环境 ===\n");
        sb.append("Android ").append(android.os.Build.VERSION.RELEASE)
                .append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(")\n");
        sb.append("机型 ").append(android.os.Build.MANUFACTURER).append(" ")
                .append(android.os.Build.MODEL).append("\n");
        return sb.toString();
    }

    private static String readText(File f) {
        if (f == null || !f.isFile() || f.length() == 0) return null;
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            try {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                return new String(bo.toByteArray(), "UTF-8");
            } finally {
                in.close();
            }
        } catch (Throwable e) {
            return null;
        }
    }

    /** 崩溃现场必须同步写：进程马上要死，异步队列来不及刷 */
    public static void sync(String tag, String msg) {
        String line = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.CHINA)
                .format(new Date()) + "  " + tag + "  " + msg + "\n";
        try {
            writeBatch(line.getBytes("UTF-8"));
        } catch (Throwable ignored) {}
    }

    /**
     * 记录一条异常但继续运行（不抛出去）。
     * 用于"能恢复的异常"：服务未绑定、界面状态不一致等。
     */
    public static void soft(String tag, Throwable e) {
        StringBuilder sb = new StringBuilder(tag).append(": ")
                .append(e.getClass().getSimpleName());
        if (e.getMessage() != null) sb.append(" - ").append(e.getMessage());
        log("Soft", sb.toString());
        // 补一行栈顶，方便定位
        StackTraceElement[] st = e.getStackTrace();
        if (st.length > 0) {
            log("Soft", "  at " + st[0]);
        }
    }

    /** 启动一次就清掉旧日志，避免混杂上次的记录 */
    public static void clearPrevious() {
        try {
            File f = targetFile();
            if (f == null) return;
            if (f.exists()) f.delete();
            File log = new File(f.getParentFile(), LOG_FILE);
            if (log.exists()) log.delete();
        } catch (Throwable ignored) {
        }
    }
}
