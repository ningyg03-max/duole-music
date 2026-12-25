package com.minis.music.data;

import android.content.Context;

import com.minis.music.util.AppExecutors;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 曲库扫描控制器。扫描线程和持久化归仓库所有，不归 Activity 所有。
 * 即使 Activity 已销毁，扫描结果仍会安全写入 MusicRepository；界面回调可分离。
 */
public final class LibraryScanController {
    public interface Callback {
        void onProgress(int done, int total, String current);
        void onDone(int reused, int parsed);
        void onError(Throwable error);
    }

    private final Context appContext;
    private final MusicRepository repository;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicReference<Callback> callback = new AtomicReference<>();

    LibraryScanController(Context context, MusicRepository repository) {
        appContext = context.getApplicationContext();
        this.repository = repository;
    }

    public boolean isRunning() {
        return running.get();
    }

    /** 返回 false 表示已有扫描任务在运行。 */
    public boolean start(Callback cb) {
        if (!running.compareAndSet(false, true)) return false;
        callback.set(cb);
        AppExecutors.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    Scanner.scanSaf(appContext, new Scanner.Callback() {
                        @Override
                        public void onProgress(final int done, final int total, final String cur) {
                            AppExecutors.main(new Runnable() {
                                @Override
                                public void run() {
                                    Callback c = callback.get();
                                    if (c != null) c.onProgress(done, total, cur);
                                }
                            });
                        }

                        @Override
                        public void onDone(final List<Track> result, final int reused,
                                           final int parsed) {
                            PlayStats.load(appContext, result);
                            AppExecutors.main(new Runnable() {
                                @Override
                                public void run() {
                                    try {
                                        repository.replaceTracks(result);
                                        Callback c = callback.get();
                                        if (c != null) c.onDone(reused, parsed);
                                    } finally {
                                        running.set(false);
                                    }
                                }
                            });
                        }
                    });
                } catch (final Throwable e) {
                    AppExecutors.main(new Runnable() {
                        @Override
                        public void run() {
                            running.set(false);
                            Callback c = callback.get();
                            if (c != null) c.onError(e);
                        }
                    });
                }
            }
        });
        return true;
    }

    /** Activity 销毁时只摘掉界面回调，扫描本身继续，结果仍进入仓库。 */
    public void detach(Callback cb) {
        callback.compareAndSet(cb, null);
    }
}
