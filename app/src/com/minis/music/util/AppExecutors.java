package com.minis.music.util;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 应用级线程入口。扫描、网络补全、文件写入统一走这里，避免各处裸 new Thread。
 * 主线程回调统一走 main()，由调用方决定是否检查 Activity/View 生命周期。
 */
public final class AppExecutors {
    private static final int IO_THREADS = 3;
    private static final AtomicInteger THREAD_NO = new AtomicInteger(1);
    private static final ExecutorService IO = Executors.newFixedThreadPool(
            IO_THREADS, new ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "duole-io-" + THREAD_NO.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                }
            });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private AppExecutors() {}

    public static ExecutorService io() {
        return IO;
    }

    public static void execute(Runnable task) {
        if (task != null) IO.execute(task);
    }

    public static void main(Runnable task) {
        if (task == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) task.run();
        else MAIN.post(task);
    }

    public static boolean isMainThread() {
        return Looper.myLooper() == Looper.getMainLooper();
    }
}
