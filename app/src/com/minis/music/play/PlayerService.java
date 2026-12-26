package com.minis.music.play;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import com.minis.music.MainActivity;
import com.minis.music.R;
import com.minis.music.data.Track;
import com.minis.music.util.CoverStore;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 前台播放服务：持有 MediaPlayer / Queue / MediaSession / 通知栏。
 * Activity 只通过 binder 调用，不自己持有播放器，切后台不断。
 */
public class PlayerService extends Service {

    public static final String ACTION_TOGGLE = "com.minis.music.TOGGLE";
    public static final String ACTION_NEXT = "com.minis.music.NEXT";
    public static final String ACTION_PREV = "com.minis.music.PREV";
    public static final String ACTION_STOP = "com.minis.music.STOP";

    private static final String CHANNEL_ID = "playback";
    private static final int NOTIF_ID = 1001;

    public interface Listener {
        void onTrackChanged(Track t);

        void onPlayStateChanged(boolean playing);

        void onQueueChanged();

        /** 实际输出格式变了（换歌 / 切通路时） */
        void onOutputInfo(HiResPlayer.OutputInfo info);
    }

    public class LocalBinder extends Binder {
        public PlayerService service() {
            return PlayerService.this;
        }
    }

    private final IBinder binder = new LocalBinder();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private HiResPlayer hires;
    /** 高解析通路失败时（个别格式解不了）退回 MediaPlayer，保证能出声 */
    private MediaPlayer mp;
    /** 最近一次扫描出来的曲库（自动播放相似歌曲用），由 MainActivity 通过 patchQueue 注入 */
    private com.minis.music.data.Library library;
    private boolean usingHiRes = true;
    /** 本次播放是否已经降级过（防止 prepare 失败和 onError 同时触发） */
    private boolean fallbackDone = false;
    /**
     * 给当前这首歌设置响度增益，并在没有数据时排队分析。
     *
     * 只有高解析通路能应用增益（见 HiResPlayer.setGainLinear）——
     * MediaPlayer 没有 PCM 钩子，所以兼容模式下这个功能不生效。
     */
    private void applyGainFor(Track t) {
        try {
            boolean on = com.minis.music.data.Prefs.loudnessNorm(this);
            if (!on || t == null) {
                if (hires != null) hires.setGainLinear(1f);
                return;
            }
            if (t.hasGain()) {
                if (hires != null) hires.setGainLinear(t.gainLinear());
            } else {
                // 还没分析过：先按原样播，后台算完下次生效
                if (hires != null) hires.setGainLinear(1f);
                com.minis.music.data.Loudness.request(this, t.path);
            }
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.soft("applyGainFor", e);
        }
    }

    /** MediaPlayer 是否为当前歌真正准备完成（prepareAsync 回调后才置位） */
    private boolean mpReady = false;
    /** MediaPlayer 正在 prepareAsync，尚未进入可播放状态 */
    private boolean mpPreparing = false;
    /** 高解析通路是否正在驱动当前歌（prepare 成功才置位） */
    private boolean hiresActive = false;
    /** 用户期望当前曲目处于播放状态；暂停/播完/错误停止时清掉 */
    private boolean playRequested = false;
    private final PlaybackHealthMonitor health = new PlaybackHealthMonitor();
    private boolean recovering = false;
    private int recoveryAttempts = 0;
    private long recoveryWindowStart = 0;
    private int hiResFailureCount = 0;
    private long hiResDisabledUntil = 0;
    /** 播放中周期保存 LastPlay；防止三星直接杀进程时恢复记录过期。 */
    private long lastAutoSaveAt = 0;
    private static final long AUTO_SAVE_INTERVAL_MS = 10_000L;
    /** MediaPlayer prepareAsync 尚未完成时不能立刻 seek；先记下，onPrepared 后执行。 */
    private int pendingSeekMs = 0;

    private static final long STAT_INTERVAL_MS = 2000L;
    private static final long RECOVERY_WINDOW_MS = 60_000L;
    private static final int MAX_RECOVERIES = 3;
    /** 高解析连续卡死两次后冷却五分钟，期间自动改用 MediaPlayer，避免反复卡死。 */
    private static final long HIRES_COOLDOWN_MS = 5 * 60_000L;
    private MediaSession session;
    private AudioManager am;
    private AudioFocusRequest focusRequest;
    private final Queue queue = new Queue();
    private Runnable sleepTask;
    private Runnable sleepFadeTask;
    private long sleepDeadline;
    private boolean sleepAfterTrack;

    private Track current;
    private boolean pausedByFocusLoss;
    private int playGeneration;
    private boolean noisyRegistered;

    @Override
    public void onCreate() {
        super.onCreate();
        am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        hires = new HiResPlayer(hiresListener);
        hires.setContext(this);
        mp = new MediaPlayer();
        mp.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build());
        createChannel();
        setupSession();
        registerNoisy();
        // ★ 诊断：进程/服务是新建的还是复用的。
        //   这条日志是判断"音乐为什么突然停"的关键 ——
        //   如果服务重建时上一首正在播，说明整个进程被系统回收了。
        Runtime rt = Runtime.getRuntime();
        com.minis.music.util.CrashLog.log("Service",
                "onCreate pid=" + android.os.Process.myPid()
                        + " 堆 " + ((rt.totalMemory() - rt.freeMemory()) / 1048576)
                        + "/" + (rt.maxMemory() / 1048576) + "MB");

        restoreLastPlay();
        statHandler.postDelayed(statTick, STAT_INTERVAL_MS);
        com.minis.music.util.CrashLog.log("Service", "onCreate 完成");
    }

    /** 已提升为前台服务，避免重复 startService 触发 onStartCommand→goForeground 死循环 */
    private boolean isForeground = false;

    private final android.os.Handler statHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable statTick = new Runnable() {
        @Override
        public void run() {
            maybeCountPlay();
            autoSaveLastPlay();
            checkStall();
            if (System.currentTimeMillis() - hbLastAt > 30_000) heartbeat();
            statHandler.postDelayed(this, STAT_INTERVAL_MS);
        }
    };

    /**
     * 播放健康守卫：每 2 秒采样真实播放状态，交给 PlaybackHealthMonitor。
     * 卡死或准备超时后自动重建当前通路并恢复进度，连续异常则冷却高解析通路。
     */
    /**
     * 最近一次已知的播放位置。
     *
     * 用途：音频通道意外死掉后再点播放时，从这里接着放，而不是从 0 重来。
     * 用户感知差别巨大 —— 从 0 重放等于"我刚才听的都白听了"。
     */
    private int lastKnownPos = 0;


    /** 上次心跳记录的播放位置与时间 */
    private int hbLastPos = -1;
    private long hbLastAt = 0;

    /**
     * 播放心跳：每 30 秒记一次「状态+位置+通路」。
     *
     * 为什么要它：之前 `Play 计时` 只在开播后 40 秒内输出，
     * 之后完全静默 —— 一旦断掉，日志里看不到"断在哪一秒"，
     * 只能靠用户描述。这条心跳让下次一眼定位。
     */
    private void heartbeat() {
        try {
            long now = System.currentTimeMillis();
            if (current == null) return;
            boolean playing = isPlaying();
            int pos = position();
            String ch = hiresActive ? "hires"
                    : (mpReady ? "mp" : (mpPreparing ? "mp-prepare" : "none"));
            boolean stalled = playing && pos == hbLastPos && pos > 0;
            com.minis.music.util.CrashLog.log("心跳",
                    "播放中=" + playing + " 位置=" + (pos / 1000) + "s 通路=" + ch
                            + " 前台=" + isForeground
                            + (stalled ? " ⚠位置未变" : "")
                            + " 曲目=" + current.displayTitle());
            hbLastPos = pos;
            hbLastAt = now;

            // 守卫：状态说是"在播"，但服务不是前台 → 极易被系统杀掉
            if (playing && !isForeground) {
                com.minis.music.util.CrashLog.log("Player",
                        "守卫：在播放但服务不是前台，重新提升");
                goForeground();
            }
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.soft("heartbeat", e);
        }
    }

    private void checkStall() {
        try {
            if (current == null || !playRequested) {
                health.reset();
                return;
            }
            int pos = position();
            if (pos > 0) lastKnownPos = pos;
            boolean playing = isPlaying();
            boolean preparing = mpPreparing
                    || (!playing && hiresActive && hires != null && hires.isPrepared());
            int action = health.evaluate(System.currentTimeMillis(), pos, playing, preparing);
            if (action == PlaybackHealthMonitor.ACTION_STALL) {
                com.minis.music.util.CrashLog.log("Player",
                        "检测到播放卡死（pos=" + pos + "ms 超过 "
                                + PlaybackHealthMonitor.STALL_TIMEOUT_MS + "ms 未前进）");
                recoverFromStall("stall");
            } else if (action == PlaybackHealthMonitor.ACTION_PREPARE_TIMEOUT) {
                com.minis.music.util.CrashLog.log("Player",
                        "播放准备超时（" + PlaybackHealthMonitor.PREPARE_TIMEOUT_MS + "ms）");
                recoverFromStall("prepare-timeout");
            }
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.soft("checkStall", e);
        }
    }

    /** 统一自愈入口：保留进度、重置播放器通路；短时间内最多重试三次。 */
    private void recoverFromStall(String reason) {
        if (recovering || current == null) return;
        long now = System.currentTimeMillis();
        if (now - recoveryWindowStart > RECOVERY_WINDOW_MS) {
            recoveryWindowStart = now;
            recoveryAttempts = 0;
        }
        if (recoveryAttempts >= MAX_RECOVERIES) {
            com.minis.music.util.CrashLog.log("Player",
                    "自愈达到上限（" + reason + "），停止重试以免死循环");
            playRequested = false;
            mpPreparing = false;
            ++playGeneration;
            health.reset();
            silenceAll();
            notifyPlayState(false);
            updateSession();
            updateNotification();
            stopForegroundIfPaused();
            return;
        }
        recoveryAttempts++;
        final int resumePos = Math.max(lastKnownPos, Math.max(0, position()));
        final Track t = current;
        final boolean wasHiRes = hiresActive;
        if (wasHiRes) {
            hiResFailureCount++;
            if (hiResFailureCount >= 2) {
                hiResDisabledUntil = now + HIRES_COOLDOWN_MS;
                com.minis.music.util.CrashLog.log("Player",
                        "高解析通路连续异常，冷却 5 分钟并改用 MediaPlayer");
            }
        }
        recovering = true;
        try {
            com.minis.music.util.CrashLog.log("Player",
                    "开始自愈 #" + recoveryAttempts + " reason=" + reason
                            + " resume=" + (resumePos / 1000) + "s");
            silenceAll();
            lastKnownPos = resumePos;
            pendingSeekMs = resumePos > 3000 ? resumePos : 0;
            play(t);
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.soft("recoverFromStall", e);
        } finally {
            recovering = false;
        }
    }

    /** 用户从最近任务划掉 App */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        com.minis.music.util.CrashLog.log("Service", "onTaskRemoved（从最近任务划掉）");
        super.onTaskRemoved(rootIntent);
    }

    /** 上次真正清缓存的时间，避免被 OEM 的连续 trim 拖垮 */
    private long lastTrimEvict = 0;

    /** 内存压力回调：系统在回收内存前会先通知 */
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        String name;
        switch (level) {
            case android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW: name = "RUNNING_LOW"; break;
            case android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL: name = "RUNNING_CRITICAL"; break;
            case android.content.ComponentCallbacks2.TRIM_MEMORY_MODERATE: name = "MODERATE"; break;
            case android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE: name = "COMPLETE（即将被杀）"; break;
            default: name = String.valueOf(level); break;
        }
        Runtime rt = Runtime.getRuntime();
        com.minis.music.util.CrashLog.log("内存", "onTrimMemory " + name
                + " 堆 " + ((rt.totalMemory() - rt.freeMemory()) / 1048576)
                + "/" + (rt.maxMemory() / 1048576) + "MB");
        // ★ 只在**真正危险**的级别清缓存。
        //
        //   之前写的是 `level >= TRIM_MEMORY_RUNNING_LOW(10)` —— 而
        //   TRIM_MEMORY_BACKGROUND 是 40，也满足条件。三星在后台播放时
        //   每 2 秒发一次 trim 40，结果 19 分钟内 evictAll 了 527 次：
        //   位图全被丢掉 → 界面重新从磁盘解码封面 → GC + I/O 抖动 →
        //   解码线程被饿死 → 声音断掉。
        //   而当时堆才 6~14MB，根本不需要清缓存。
        //
        //   现在只认 15(RUNNING_CRITICAL) / 60(MODERATE) / 80(COMPLETE)，
        //   并且 15 秒内最多清一次。
        boolean critical = level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
                || level == android.content.ComponentCallbacks2.TRIM_MEMORY_MODERATE
                || level == android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE;
        long now = System.currentTimeMillis();
        if (critical && now - lastTrimEvict > 15_000) {
            lastTrimEvict = now;
            try {
                com.minis.music.util.CoverStore.trimMemory();
                com.minis.music.util.CrashLog.log("内存", "已清理封面缓存（级别 " + level + "）");
            } catch (Throwable ignored) {}
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent == null ? null : intent.getAction();
        if (a != null) {
            // 冷启动时服务可能刚建，队列还没同步，先只保证前台不崩
            switch (a) {
                case ACTION_TOGGLE:
                    toggle();
                    break;
                case ACTION_NEXT:
                    next();
                    break;
                case ACTION_PREV:
                    prev();
                    break;
                case ACTION_STOP:
                    pause();
                    break;
                default:
                    break;
            }
        }
        if (current != null) goForeground();
        return START_STICKY;
    }

    // ------------------------------------------------------------ 队列与播放
    public Queue queue() {
        return queue;
    }

    /** 换队列并释放随机（对应"用户点了某首歌播放"） */
    public void setQueue(List<Track> tracks, int startIndex) {
        queue.setList(tracks, startIndex, false);
        notifyQueueChanged();
    }

    /** 换队列并保留随机（对应"随机播放全部"这类入口） */
    public void setQueueKeepShuffle(List<Track> tracks, int startIndex) {
        queue.setList(tracks, startIndex, true);
        notifyQueueChanged();
    }

    public Track current() {
        return current;
    }

    public boolean isPlaying() {
        // 只问"正在驱动当前歌"的那条通路。
        // 之前两条都问：高解析残留的 codec 会让这里误判成"正在播"，
        // 于是点播放变成了 pause() —— 用户看到的就是"点了没反应"。
        try {
            if (hiresActive && hires != null && hires.isPlaying()) return true;
            if (mpReady && mp != null) return mp.isPlaying();
        } catch (Throwable ignored) {
        }
        return false;
    }


    public int position() {
        if (hiresActive && hires != null && hires.isPrepared()) {
            return hires.positionMs();
        }
        try {
            return mp == null ? 0 : mp.getCurrentPosition();
        } catch (Exception e) {
            return 0;
        }
    }

    public int duration() {
        if (hiresActive && hires != null && hires.isPrepared() && hires.durationMs() > 0) {
            return hires.durationMs();
        }
        try {
            int d = mp == null ? 0 : mp.getDuration();
            if (d > 0) return d;
        } catch (Exception ignored) {}
        return current == null ? 0 : current.durationMs;
    }

    /** 下一首播放 */
    public void addNext(Track t) {
        queue.insertNext(t);
        notifyQueueChanged();
    }

    /** 添加到队列末尾 */
    public void addToQueueEnd(Track t) {
        queue.append(t);
        notifyQueueChanged();
    }

    /** 移除下一首待播歌曲。 */
    public void removeNextInQueue() {
        if (queue.removeNext() != null) notifyQueueChanged();
    }

    /** 移除队列中指定位置（当前歌曲会被拒绝）。 */
    public void removeQueueItem(int index) {
        if (queue.removeAt(index) != null) notifyQueueChanged();
    }

    /** 清空接下来要播的歌曲，保留当前曲目 */
    public void clearUpcoming() {
        if (queue.index() < 0) return;
        List<Track> keep = new ArrayList<Track>();
        keep.add(queue.current());
        int idx = queue.index();
        queue.setList(keep, 0, false);
        notifyQueueChanged();
    }

    /** 睡眠定时：由前台播放服务持有，Activity 退出后仍然有效。 */
    public void setSleepTimer(final int minutes) {
        cancelSleepTimer();
        if (minutes <= 0) return;
        sleepDeadline = System.currentTimeMillis() + minutes * 60_000L;
        sleepTask = new Runnable() {
            @Override public void run() { startSleepFadeAndPause(); }
        };
        main.postDelayed(sleepTask, minutes * 60_000L);
    }

    public void cancelSleepTimer() {
        if (sleepTask != null) main.removeCallbacks(sleepTask);
        if (sleepFadeTask != null) main.removeCallbacks(sleepFadeTask);
        sleepTask = null; sleepFadeTask = null;
        restoreSleepVolume();
        sleepDeadline = 0;
        sleepAfterTrack = false;
    }

    /** 睡眠定时最后 4 秒平滑淡出，再暂停并恢复音量，避免突然静音。 */
    private void startSleepFadeAndPause() {
        final int steps = 20;
        final int[] step = {0};
        sleepFadeTask = new Runnable() {
            @Override public void run() {
                if (step[0] >= steps) {
                    if (isPlaying()) pause();
                    restoreSleepVolume();
                    sleepFadeTask = null; sleepTask = null; sleepDeadline = 0;
                    try { android.widget.Toast.makeText(getApplicationContext(), "睡眠定时：已暂停播放", android.widget.Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) {}
                    return;
                }
                float v = 1f - (step[0] + 1) / (float) steps;
                try { if (hires != null) hires.setVolume(v); if (mp != null) mp.setVolume(v, v); } catch (Throwable ignored) {}
                step[0]++;
                main.postDelayed(this, 200);
            }
        };
        main.post(sleepFadeTask);
    }

    private void restoreSleepVolume() {
        try { if (hires != null) hires.setVolume(1f); if (mp != null) mp.setVolume(1f, 1f); } catch (Throwable ignored) {}
    }

    /** 播完当前歌曲后暂停；先推进到下一首但保持暂停。 */
    public void setSleepAfterCurrentTrack() { cancelSleepTimer(); sleepAfterTrack = true; }

    public long sleepRemainingMs() {
        return sleepDeadline <= 0 ? 0 : Math.max(0, sleepDeadline - System.currentTimeMillis());
    }

    public void playIndex(int i) {
        Track t = queue.jumpTo(i);
        if (t != null) play(t);
    }

    public void play(Track t) {
        if (t == null) return;

        final boolean recoveryRun = recovering;
        boolean compat = com.minis.music.data.Prefs.compatMode(this);
        boolean hiResCoolingDown = System.currentTimeMillis() < hiResDisabledUntil;
        com.minis.music.util.CrashLog.log("Player", "play 入口: " + t.displayTitle()
                + " | compatMode=" + compat + " | usingHiRes=" + usingHiRes
                + " | cooldown=" + hiResCoolingDown
                + " | recovery=" + recoveryRun);

        if (!recoveryRun) {
            // 换歌前先把上一首的位置和收听时长记下来
            saveLastPlay();
            flushListenEvent();          // ← 必须在 current 被替换之前，否则记成新歌
            playStartedAt = System.currentTimeMillis();
            countedThisTrack = false;
            eventWritten = false;
            lastKnownPos = 0;
            diagLogged = false;
            recoveryAttempts = 0;
            recoveryWindowStart = 0;
            pendingSeekMs = 0;
            lastAutoSaveAt = 0;
        }
        current = t;
        fallbackDone = false;
        playRequested = true;
        mpPreparing = false;
        health.start(System.currentTimeMillis(), recoveryRun ? lastKnownPos : 0);

        // ★ 先停掉所有正在响的通路。
        //   高解析和 MediaPlayer 是两条独立管线，互不知道对方在响 ——
        //   快速切歌时如果只启动新的不停旧的，就会同时播放多首。
        silenceAll();

        // 响度均衡：按开关和这首歌的增益数据设置
        applyGainFor(t);

        if (!recoveryRun) notifyTrackChanged();
        requestFocus();

        // 兼容模式：强制走 MediaPlayer
        if (compat) {
            com.minis.music.util.CrashLog.log("Player", "→ 兼容模式，用 MediaPlayer");
            playWithMediaPlayer(t);
            return;
        }

        // 先走高解析通路；连续卡死后的冷却期直接走 MediaPlayer。
        if (usingHiRes && hires != null && !hiResCoolingDown) {
            boolean ok = hires.prepare(t.path);
            com.minis.music.util.CrashLog.log("Player", "hires.prepare => " + ok);
            if (ok) {
                hiresActive = true;
                mpReady = false;
                mpPreparing = false;
                com.minis.music.data.Loudness.setPlaying(true);
                hires.start();
                health.start(System.currentTimeMillis(), pendingSeekMs);
                if (pendingSeekMs > 0) {
                    hires.seekTo(pendingSeekMs);
                    pendingSeekMs = 0;
                }
                notifyPlayState(true);
                goForeground();
                updateSession();
                updateNotification();
                refreshArtwork();
                return;
            }
            // prepare 失败 → 同步降级，不能依赖异步 onError。
            fallbackDone = true;
            try {
                if (hires != null) hires.stopSilently();
            } catch (Throwable ignored) {}
            com.minis.music.util.CrashLog.log("Player", "prepare 失败，同步降级到 MediaPlayer");
            playWithMediaPlayer(t);
            return;
        }
        if (hiResCoolingDown) {
            com.minis.music.util.CrashLog.log("Player", "高解析冷却中，直接使用 MediaPlayer");
        }
        playWithMediaPlayer(t);
    }

    /**
     * 让当前所有播放通路彻底静音。
     *
     * 为什么需要：HiResPlayer 和 MediaPlayer 是两条独立管线。
     * 快速切歌时若只启动新的而不停旧的，两个实例会同时往 AudioTrack /
     * AudioFlinger 写数据 —— 表现为"同时播放多首歌"。
     */
    private void silenceAll() {
        com.minis.music.data.Loudness.setPlaying(false);
        mpReady = false;
        mpPreparing = false;
        hiresActive = false;
        try {
            if (hires != null) hires.stopSilently();
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.soft("silenceAll.hires", e);
        }
        try {
            if (mp != null) {
                if (mp.isPlaying()) mp.pause();
                mp.reset();
            }
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.soft("silenceAll.mp", e);
        }
    }

    /** 兜底通路：老 MediaPlayer，音质会被系统降规，但兼容性最好 */
    private void playWithMediaPlayer(final Track t) {
        final int gen = ++playGeneration;
        mpPreparing = true;
        mpReady = false;
        hiresActive = false;
        health.start(System.currentTimeMillis(), lastKnownPos);
        com.minis.music.util.CrashLog.log("Player", "playWithMediaPlayer: " + t.path);
        try {
            mp.reset();
            // SAF 下 path 是 content://，MediaPlayer 必须传 Context 才能解析
            if (t.path.startsWith("content://")) {
                mp.setDataSource(this, android.net.Uri.parse(t.path));
            } else {
                mp.setDataSource(t.path);
            }
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer player) {
                    if (gen != playGeneration || !playRequested) return;
                    mpPreparing = false;
                    mpReady = true;
                    hiresActive = false;
                    try {
                        com.minis.music.data.Loudness.setPlaying(true);
                        if (pendingSeekMs > 0) {
                            player.seekTo(pendingSeekMs);
                            pendingSeekMs = 0;
                        }
                        player.start();
                        health.start(System.currentTimeMillis(), lastKnownPos);
                        notifyPlayState(true);
                        goForeground();
                        updateSession();
                        updateNotification();
                        refreshArtwork();
                    } catch (Exception e) {
                        mpReady = false;
                        playRequested = false;
                        health.reset();
                        notifyPlayState(false);
                        com.minis.music.util.CrashLog.soft("MediaPlayer.start", e);
                    }
                }
            });
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer player) {
                    if (gen != playGeneration) return;
                    onTrackComplete();
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer player, int what, int extra) {
                    if (gen != playGeneration) return true;
                    // 旧实现只停止；现在交给统一自愈，短时间内重试并防止死循环。
                    com.minis.music.util.CrashLog.log("Player",
                            "MediaPlayer 出错 what=" + what + " extra=" + extra
                                    + " 曲目=" + (current == null ? "?" : current.displayTitle())
                                    + " 位置=" + (lastKnownPos / 1000) + "s");
                    mpPreparing = false;
                    mpReady = false;
                    playRequested = false;
                    health.reset();
                    notifyPlayState(false);
                    if (!recovering) recoverFromStall("mediaplayer-error");
                    return true;
                }
            });
            mp.prepareAsync();
            updateSession();
        } catch (Exception e) {
            mpPreparing = false;
            mpReady = false;
            playRequested = false;
            health.reset();
            notifyPlayState(false);
            com.minis.music.util.CrashLog.soft("playWithMediaPlayer", e);
        }
    }

    /** HiResPlayer 回调 */
    private final HiResPlayer.Listener hiresListener = new HiResPlayer.Listener() {
        @Override
        public void onPrepared(HiResPlayer.OutputInfo info, int durationMs) {
            outputInfo = info;
            notifyOutputInfo(info);
        }

        @Override
        public void onProgress(int positionMs) {
            // 进度由界面轮询 position()，这里不推送，避免每缓冲区一次回调
        }

        @Override
        public void onCompleted() {
            onTrackComplete();
        }

        @Override
        public void onError(String msg) {
            // 防重入：一次播放只降级一次。
            // prepare 返回 false 和 onError 回调可能同时发生，
            // 不去重就会起两个 MediaPlayer → 同时播放。
            if (fallbackDone) return;
            fallbackDone = true;

            // 高解析通路出问题 → 切回 MediaPlayer 重试这一次
            // 注意：不改 usingHiRes，下一首歌还会再试高解析，
            // 免得因为一个坏文件导致整张专辑都被降规
            if (current != null) {
                com.minis.music.util.CrashLog.log("Player",
                        "高解析通路出错，降级 MediaPlayer：" + msg);
                // 先让高解析彻底闭嘴，否则它可能残留着半截音频，
                // 与 MediaPlayer 同时出声（"同时播放多首"的另一条路径）
                try {
                    if (hires != null) hires.stopSilently();
                } catch (Throwable ignored) {}
                playWithMediaPlayer(current);
            } else {
                notifyPlayState(false);
            }
        }
    };

    /** 当前实际输出格式（给播放页显示） */
    private HiResPlayer.OutputInfo outputInfo;

    public HiResPlayer.OutputInfo outputInfo() {
        if (hires != null && hires.outputInfo() != null
                && hires.outputInfo().sampleRate > 0) {
            return hires.outputInfo();
        }
        return outputInfo;
    }

    /** 本曲开始播放的时刻，用于判断"听够 30 秒才算一次" */
    private long playStartedAt = 0;
    /** 本次播放是否已经计过数（避免重复 +1） */
    private boolean countedThisTrack = false;
    /** 这次播放的事件是否已经写过（一次播放只记一条） */
    private boolean eventWritten = false;
    private boolean diagLogged = false;
    /** 听够多久算一次播放 */
    private static final long COUNT_AFTER_MS = 30_000;

    /**
     * 判断是否该给当前曲目 +1 次播放。
     *
     * 为什么不是"一点播放就 +1"：
     *   快速切歌会把次数刷得很虚 —— 你试听 3 秒就换，那不算听过。
     *   用「播放位置 ≥ 30 秒 或 已经播完」判断更接近真实收听。
     */
    /**
     * 把恢复出来的占位曲目换成曲库里的真实 Track。
     *
     * 恢复时只有路径，元信息是文件名兜底的；扫描完成后曲库里有完整标签，
     * 换过来封面/艺人/专辑才对。
     */
    public void patchCurrent(Track real) {
        if (real == null || current == null) return;
        if (!real.path.equals(current.path)) return;
        if (current == real) return;        // 已经是同一个对象，不必通知
        current = real;
        queue.replaceCurrent(real);
        notifyTrackChanged();
    }

    /**
     * 用曲库里的真实曲目把整条队列补全。
     *
     * 恢复上次播放时，队列里是我按路径重建的占位 Track（只有文件名兜底的
     * 元信息）。扫描完成后必须整条换掉 —— 只补 current 的话，
     * 用户点"下一首"看到的仍然是占位信息（没封面、歌名是路径）。
     */
    public void patchQueue(com.minis.music.data.Library lib) {
        if (lib == null) return;
        this.library = lib;
        try {
            List<Track> cur = queue.list();
            boolean changed = false;
            for (int i = 0; i < cur.size(); i++) {
                Track real = lib.findByPath(cur.get(i).path);
                if (real != null && real != cur.get(i)) {
                    queue.replaceAt(i, real);
                    changed = true;
                }
            }
            if (changed) {
                Track before = current;
                current = queue.current();
                // 只在「当前曲目对象真的换了」时通知。
                // notifyTrackChanged 是异步 post，多余的通知会让界面反复重绘，
                // 更糟的是可能和监听方的补丁逻辑形成回路（曾经因此爆栈）。
                if (current != before) notifyTrackChanged();
                com.minis.music.util.CrashLog.log("Restore", "队列元信息已补齐");
            }
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.soft("patchQueue", e);
        }
    }

    /**
     * 把这次播放记进事件流。
     *
     * 只在「已经算过一次播放」之后才写 —— 播几秒就切的不算真的听了，
     * 写进去会污染统计（"听完率"会被这些几秒的记录拉低，看着像总在切歌）。
     *
     * 为什么在切歌/暂停时才写而不是播满 30 秒就写：
     * 播满 30 秒那一刻还不知道用户会听多久。等到这次播放结束时写，
     * 才能记录真实时长，才可能算出「听完率」。
     * 代价是播到一半进程被杀会丢这一条 —— 可以接受，
     * 统计少一条无所谓，不能为了不丢而记错时长。
     */
    private void flushListenEvent() {
        try {
            if (!countedThisTrack || eventWritten || current == null) return;
            if (current.path == null || current.path.length() == 0) return;

            int pos = position();
            long listened = Math.max(pos, COUNT_AFTER_MS);
            if (current.durationMs > 0 && listened > current.durationMs) {
                listened = current.durationMs;
            }
            long when = playStartedAt > 0 ? playStartedAt : System.currentTimeMillis();

            com.minis.music.data.ListenLog.append(this,
                    new com.minis.music.data.ListenLog.Event(
                            current.path, when, listened, current.durationMs));
            eventWritten = true;
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.soft("flushListenEvent", e);
        }
    }

    /** 播放中每 10 秒刷新一次恢复点，进程被系统直接杀掉也不会丢当前曲目。 */
    private void autoSaveLastPlay() {
        try {
            if (!playRequested || current == null || !isPlaying()) return;
            long now = System.currentTimeMillis();
            if (lastAutoSaveAt > 0 && now - lastAutoSaveAt < AUTO_SAVE_INTERVAL_MS) return;
            lastAutoSaveAt = now;
            saveLastPlay();
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.soft("autoSaveLastPlay", e);
        }
    }

    /** 保存"上次播放到哪"。切歌/暂停/离开/周期恢复点都会调用，不是每帧写。 */
    public void saveLastPlay() {
        try {
            if (current == null) return;
            com.minis.music.data.LastPlay.save(this, queue.list(), queue.index(),
                    position(), isPlaying());
        } catch (Throwable ignored) {}
    }

    /**
     * 恢复上次播放状态：把队列和当前曲目装回去，**但不播放**。
     *
     * 用户要的是"停在上次那首歌"，不是"一打开就响"。
     * 迷你条会显示那首歌，播放键是 ▶，点了才开始。
     */
    private void restoreLastPlay() {
        try {
            com.minis.music.data.LastPlay lp =
                    com.minis.music.data.LastPlay.load(this);
            if (lp == null || lp.queue.isEmpty()) return;

            // 队列里的路径要逐条校验：文件可能被删、改名，
            // 或者用户换了授权文件夹 —— 失效的必须剔除，否则一点播放就崩。
            List<Track> rebuilt = new ArrayList<>();
            int newIndex = -1;
            for (int i = 0; i < lp.queue.size(); i++) {
                String p = lp.queue.get(i);
                if (!canOpen(p)) {
                    com.minis.music.util.CrashLog.log("Restore", "跳过失效曲目: " + p);
                    continue;
                }
                Track t = new Track();
                t.path = p;
                // 元信息用文件名兜底，真正的标签由扫描补全
                String[] nm = com.minis.music.data.MetaReader.parseName(p);
                t.title = nm[1].length() > 0 ? nm[0] : nm[0];
                t.artist = nm[1].length() > 0 ? nm[1] : "未知艺人";
                rebuilt.add(t);
                if (i == lp.index) newIndex = rebuilt.size() - 1;
            }
            if (rebuilt.isEmpty()) {
                com.minis.music.util.CrashLog.log("Restore", "队列全部失效，放弃恢复");
                return;
            }
            if (newIndex < 0) newIndex = 0;
            queue.setList(rebuilt, newIndex, false);
            current = queue.current();
            if (current != null) {
                notifyTrackChanged();
                com.minis.music.util.CrashLog.log("Restore",
                        "恢复 " + current.displayTitle() + "（" + rebuilt.size() + " 首队列）"
                        + (lp.wasPlaying ? " 上次正在播放" : ""));
            }

            // ★ 进程被系统回收后自动接上。
            //
            //   日志实证：服务被反复重建（onCreate 出现 65 次），每次音乐都断掉，
            //   用户体感就是"偶尔突然停止"。根因在系统侧（内存压力 / OEM 杀后台），
            //   App 不能保证不被杀，但可以做到"被杀后自己接回来"。
            //
            //   只在两种情况下自动播：
            //     ① 上次退出时确实正在播放（用户主动暂停的不该自己响）
            //     ② 距上次保存不超过 2 小时
            //
            //   为什么从 10 分钟放宽到 2 小时：日志显示 23 次
            //   "上次正在播放" 里只有 2 次真的续上了 ——
            //   因为进程被杀后用户往往隔很久才重新打开 App，
            //   10 分钟窗口几乎必然错过。而"打开 App 就是重新开始听"
            //   这个动作本身，说明用户有这个意图，不算"突然出声"。
            long since = lp.savedAt > 0
                    ? System.currentTimeMillis() - lp.savedAt : Long.MAX_VALUE;
            if (lp.wasPlaying && since < 2 * 60 * 60 * 1000L) {
                final int resume = lp.positionMs;
                com.minis.music.util.CrashLog.log("Restore",
                        "进程被回收后自动续播，从 " + (resume / 1000) + "s 开始");
                current = queue.current();
                if (current != null) {
                    play(current);
                    if (resume > 3000) seekTo(resume);
                }
            }
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.soft("restoreLastPlay", e);
        }
    }

    /** 这个路径现在还能打开吗（SAF 下要真的问 provider） */
    private boolean canOpen(String path) {
        try {
            if (path.startsWith("content://")) {
                android.content.res.AssetFileDescriptor afd =
                        getContentResolver().openAssetFileDescriptor(
                                android.net.Uri.parse(path), "r");
                if (afd == null) return false;
                afd.close();
                return true;
            }
            java.io.File f = new java.io.File(path);
            return f.isFile() && f.length() > 0;
        } catch (Throwable e) {
            return false;
        }
    }

    private void maybeCountPlay() {
        if (countedThisTrack || current == null) return;
        if (!isPlaying()) return;
        int pos = position();
        // 诊断：前 40 秒每 5 秒记一次，方便排查"听了没计数"
        if (!diagLogged && playStartedAt > 0) {
            long elapsed = System.currentTimeMillis() - playStartedAt;
            if (elapsed < 40000) {
                com.minis.music.util.CrashLog.log("Play", "计时 pos=" + pos
                        + " elapsed=" + (elapsed / 1000) + "s 阈值=" + (COUNT_AFTER_MS / 1000) + "s");
            } else {
                diagLogged = true;
            }
        }
        boolean enough = pos >= COUNT_AFTER_MS;
        if (!enough && playStartedAt > 0) {
            // 有些格式 position() 不准，用墙钟兜底
            enough = System.currentTimeMillis() - playStartedAt >= COUNT_AFTER_MS;
        }
        if (!enough) return;
        countedThisTrack = true;
        com.minis.music.data.PlayStats.bump(current);
        com.minis.music.data.PlayStats.save(this, queue.list());
        com.minis.music.util.CrashLog.log("Play",
                "计数 " + current.displayTitle() + " → " + current.playCount);
    }

    private void onTrackComplete() {
        playRequested = false;
        mpPreparing = false;
        pendingSeekMs = 0;
        health.reset();
        // 播完一定要算一次（有些歌短于 30 秒，靠 tick 等不到）
        if (!countedThisTrack && current != null) {
            countedThisTrack = true;
            com.minis.music.data.PlayStats.bump(current);
            com.minis.music.data.PlayStats.save(this, queue.list());
        }
        Track n = queue.advanceAuto();
        if (n == null) {
            if (autoPlayNext()) return;
            notifyPlayState(false); updateSession(); return;
        }
        if (sleepAfterTrack) {
            sleepAfterTrack = false; play(n); pause();
            try { android.widget.Toast.makeText(getApplicationContext(), "睡眠定时：当前歌曲已结束", android.widget.Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) {}
            return;
        }
        play(n);
    }

    /** 队列播完时按「自动播放相似歌曲」续上；返回 true 表示已接上并开始播放。 */
    private boolean autoPlayNext() {
        try {
            if (current == null || library == null || library.tracks.isEmpty()) return false;
            if (!com.minis.music.data.Prefs.autoplaySimilar(this)) return false;
            java.util.Set<String> played = new java.util.HashSet<String>();
            for (Track t : queue.list()) if (t != null && t.path != null) played.add(t.path);
            java.util.List<Track> more = com.minis.music.data.SimilarTracks.pick(
                    library.tracks, current, played, 12, new java.util.Random());
            if (more.isEmpty()) return false;
            for (Track t : more) queue.append(t);
            Track n = queue.next();
            if (n == null) return false;
            com.minis.music.util.CrashLog.log("Player", "自动播放相似歌曲 +" + more.size());
            if (sleepAfterTrack) {
                sleepAfterTrack = false;
                play(n); pause();
                return true;
            }
            play(n);
            return true;
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.soft("autoplay", e);
            return false;
        }
    }

    public void toggle() {
        if (isPlaying()) {
            pause();
            return;
        }
        if (current == null) current = queue.current();
        if (current == null) return;
        // prepareAsync 仍在路上：用户按的“播放”就是当前意图，不要重复 reset 重来。
        if (mpPreparing) return;

        // 只有「真的为当前这首歌准备过」的通路才能续播。
        // 否则会去 start 一个上个文件的残留 codec / 空 MediaPlayer。
        if (hiresActive && hires != null && hires.isPrepared()) {
            playRequested = true;
            hires.start();
            health.start(System.currentTimeMillis(), hires.positionMs());
            requestFocus();
            notifyPlayState(true);
            goForeground();
            updateSession();
            return;
        }
        if (mpReady && mp != null) {
            try {
                playRequested = true;
                mp.start();
                health.start(System.currentTimeMillis(), Math.max(0, mp.getCurrentPosition()));
                requestFocus();
                notifyPlayState(true);
                goForeground();
                updateSession();
                return;
            } catch (Exception ignored) {
                mpReady = false;
                playRequested = false;
            }
        }

        // 两条路都没准备好 —— 两种典型场景：
        //   a) 重启后从 LastPlay 恢复了曲目，但没有任何播放器被 prepare 过
        //   b) 音频通道意外死掉（系统回收 AudioTrack、解码器被抢）
        // 必须接着原位置播，不能从 0 重来。
        final int resume = lastKnownPos;
        com.minis.music.util.CrashLog.log("Player",
                "toggle: 无就绪通路，重新 play（从 " + (resume / 1000) + "s 继续）");
        pendingSeekMs = resume > 3000 ? resume : 0;
        play(current);
    }


    /** 暂停。传入来源便于排查"播放突然停了"到底是谁干的 */
    public void pause() {
        pause("user");
    }

    public void pause(String reason) {
        com.minis.music.data.Loudness.setPlaying(false);
        boolean wasPreparing = mpPreparing;
        playRequested = false;
        mpPreparing = false;
        pendingSeekMs = 0;
        if (wasPreparing) ++playGeneration;   // 让尚未回来的 prepareAsync 回调失效
        health.reset();
        if ("user".equals(reason)) {
            // 用户主动暂停：取消任何待执行的自动恢复，别擅自又响了
            cancelFocusResume();
            pausedByFocusLoss = false;
        }
        com.minis.music.util.CrashLog.log("Player", "pause(" + reason + ")"
                + (current == null ? "" : " 曲目=" + current.displayTitle()));
        saveLastPlay();
        flushListenEvent();
        if (hiresActive && hires != null) hires.pause();
        try {
            if (mp != null) {
                if (mpReady && mp.isPlaying()) mp.pause();
                else if (!mpReady) mp.reset();   // 取消卡在 preparing 的旧音源
            }
        } catch (Exception ignored) {}
        notifyPlayState(false);
        updateSession();
        updateNotification();
        stopForegroundIfPaused();
    }

    public void next() {
        Track t = queue.next();
        if (t != null) play(t);
    }

    public void prev() {
        // 播过 3 秒以上，先回到本曲开头（和 Apple Music 一致）
        if (position() > 3000) {
            seekTo(0);
            return;
        }
        Track t = queue.prev();
        if (t != null) play(t);
    }

    public void seekTo(int ms) {
        ms = Math.max(0, ms);
        lastKnownPos = ms;
        health.start(System.currentTimeMillis(), ms);
        if (hiresActive && hires != null && hires.isPrepared()) {
            hires.seekTo(ms);
        } else if (mpReady && mp != null) {
            try {
                mp.seekTo(ms);
            } catch (Exception ignored) {}
        } else {
            // MediaPlayer 还在 prepareAsync：等 onPrepared 时再执行。
            pendingSeekMs = ms;
        }
        updateSession();
    }

    /** 队列拖动重排 */
    public void moveQueueItem(int from, int to) {
        queue.moveItem(from, to);
        notifyQueueChanged();
    }

    public void setShuffle(boolean on) {
        queue.setShuffle(on);
        notifyQueueChanged();
    }

    public void setRepeat(int mode) {
        queue.setRepeat(mode);
        notifyQueueChanged();
    }

    // ------------------------------------------------------------ 监听
    public void addListener(Listener l) {
        if (l != null && !listeners.contains(l)) listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    /**
     * 所有 Listener 回调统一切回主线程。
     *
     * ★ 这是闪退的主要来源：
     *   notifyXxx() 可能在解码线程（hires-decode）里被调用，
     *   而 Listener 的实现（MainActivity）会直接改 View ——
     *   非主线程碰 View 会抛 CalledFromWrongThreadException。
     *   HiResPlayer.onCompleted 那条路之前单独修过，但其它路径漏了。
     *
     * 统一在这里 post 到主线程，调用方不用关心自己在哪个线程。
     */
    private final android.os.Handler mainHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());

    /**
     * 通知界面当前曲目变了。
     *
     * ★ 防重入：这条回调是**异步 post** 的，但监听方（MainActivity）
     * 曾经在里面调用会再次 notify 的方法，形成「post → 回调 → 再 post」的
     * 无限链条，最终 StackOverflowError 把主线程堵死（真实事故）。
     *
     * 现在加两层保护：
     *   1. **同一时刻只允许一条通知在路上**（重复投递会形成无限链条）
     *   2. 回调执行时重新读 `current`，而不是投递时捕获的值 ——
     *      否则快速连切两首时，第二条被去重丢掉，界面会停在旧歌上
     */
    private boolean trackNotifyPending = false;
    /** 正在派发回调 —— 期间进来的通知一律丢弃，避免同步 post 造成栈递归 */
    private boolean trackNotifyDispatching = false;

    private void notifyTrackChanged() {
        if (trackNotifyPending || trackNotifyDispatching) return;
        trackNotifyPending = true;
        post(new Runnable() {
            @Override
            public void run() {
                trackNotifyPending = false;
                final Track t = current;      // 取执行时刻的最新曲目
                // ★ 派发期间不收新通知。
                //   post() 在主线程上会**同步执行**（不是异步排队），
                //   所以监听方一旦在回调里再触发通知，就是真正的栈递归 ——
                //   这正是 StackOverflowError 的来源。
                trackNotifyDispatching = true;
                try {
                    for (Listener l : listeners) {
                        try {
                            l.onTrackChanged(t);
                        } catch (Throwable e) {
                            com.minis.music.util.CrashLog.soft("listener.onTrackChanged", e);
                        }
                    }
                } finally {
                    trackNotifyDispatching = false;
                }
                // 派发期间曲目又变了 → 补一次（有界，只会因真实变化触发）
                if (current != t) notifyTrackChanged();
            }
        });
    }

    private void notifyPlayState(final boolean playing) {
        post(new Runnable() {
            @Override
            public void run() {
                for (Listener l : listeners) {
                    try {
                        l.onPlayStateChanged(playing);
                    } catch (Throwable e) {
                        com.minis.music.util.CrashLog.soft("listener.onPlayStateChanged", e);
                    }
                }
            }
        });
    }

    private void notifyQueueChanged() {
        post(new Runnable() {
            @Override
            public void run() {
                for (Listener l : listeners) {
                    try {
                        l.onQueueChanged();
                    } catch (Throwable e) {
                        com.minis.music.util.CrashLog.soft("listener.onQueueChanged", e);
                    }
                }
            }
        });
    }

    private void notifyOutputInfo(final HiResPlayer.OutputInfo info) {
        post(new Runnable() {
            @Override
            public void run() {
                for (Listener l : listeners) {
                    try {
                        l.onOutputInfo(info);
                    } catch (Throwable e) {
                        com.minis.music.util.CrashLog.soft("listener.onOutputInfo", e);
                    }
                }
            }
        });
    }

    private void post(Runnable r) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            r.run();
        } else {
            mainHandler.post(r);
        }
    }

    // ------------------------------------------------------------ MediaSession
    private void setupSession() {
        session = new MediaSession(this, "LocalMusic");
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                toggle();
            }

            @Override
            public void onPause() {
                pause();
            }

            @Override
            public void onSkipToNext() {
                next();
            }

            @Override
            public void onSkipToPrevious() {
                prev();
            }

            @Override
            public void onSeekTo(long pos) {
                seekTo((int) pos);
            }

            @Override
            public void onStop() {
                pause();
            }
        });
        session.setActive(true);
        updateSession();
    }

    private void updateSession() {
        if (session == null) return;
        Track t = current;
        if (t != null) {
            MediaMetadata.Builder b = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, t.displayTitle())
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, t.displayArtist())
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, t.displayAlbum())
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, duration())
                    .putLong(MediaMetadata.METADATA_KEY_TRACK_NUMBER, t.trackNo);
            session.setMetadata(b.build());
        }
        int state = isPlaying() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                        | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO)
                .setState(state, position(), isPlaying() ? 1f : 0f)
                .build());
    }

    // ------------------------------------------------------------ 通知
    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "播放控制",
                NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        ch.enableVibration(false);
        ch.setSound(null, null);
        nm.createNotificationChannel(ch);
    }

    private PendingIntent pi(String action) {
        Intent i = new Intent(this, PlayerService.class).setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, action.hashCode(), i, flags);
    }

    /**
     * 播放正式开始后才进入前台。
     *
     * 顺序很重要：
     *   1. startService() —— 把服务从"纯绑定态"提升为"启动态"，
     *      这样 Activity 销毁后服务仍存活（音乐不能因为退出界面就停）
     *   2. startForeground() —— 必须在 startService 后 5 秒内完成，
     *      否则 Android 14 会以 ForegroundServiceDidNotStartInTimeException 杀掉服务
     *
     * 两者在这里连续调用，天然满足时限。
     * 冷启动阶段（还没播）绝对不能 startService —— 那时没有通知内容，
     * 也没法立即 startForeground，正是之前"点击没反应"的根因。
     */
    private void goForeground() {
        // ★ 防重入：startService() 会再触发 onStartCommand，
        // 而 onStartCommand 里 current != null 又会调 goForeground() —— 死循环。
        if (isForeground) {
            // 已经是前台了，只刷新通知内容
            try {
                NotificationManager nm = (NotificationManager)
                        getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) nm.notify(NOTIF_ID, buildNotification());
            } catch (Throwable ignored) {}
            return;
        }
        isForeground = true;
        try {
            startService(new Intent(this, PlayerService.class));
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.log("Service", "startService 失败: " + e);
        }
        try {
            startForeground(NOTIF_ID, buildNotification());
            com.minis.music.util.CrashLog.log("Service", "已进入前台");
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.log("Service", "startForeground 失败: " + e);
        }
    }

    private void stopForegroundIfPaused() {
        if (!isForeground) return;
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                stopForeground(STOP_FOREGROUND_DETACH);
            } else {
                stopForeground(false);
            }
        } catch (Throwable ignored) {}
        // ★ 必须同步标志，否则恢复播放时 goForeground() 会以为已是前台，
        // 只刷通知而不重新 startForeground → 通知栏再也回不来
        isForeground = false;
    }

    private void updateNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(
                    Context.NOTIFICATION_SERVICE);
            if (nm != null && current != null) nm.notify(NOTIF_ID, buildNotification());
        } catch (Exception ignored) {}
    }

    private Notification buildNotification() {
        Track t = current;
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        b.setSmallIcon(R.drawable.ic_play_play)
                .setContentTitle(t == null ? "本地音乐" : t.displayTitle())
                .setContentText(t == null ? "" : t.displayArtist() + " · " + t.displayAlbum())
                .setContentIntent(openAppIntent())
                .setDeleteIntent(pi(ACTION_STOP))
                .setOngoing(isPlaying())
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC);

        b.addAction(new Notification.Action.Builder(
                null, "上一首", pi(ACTION_PREV)).build());
        b.addAction(new Notification.Action.Builder(
                null, isPlaying() ? "暂停" : "播放", pi(ACTION_TOGGLE)).build());
        b.addAction(new Notification.Action.Builder(
                null, "下一首", pi(ACTION_NEXT)).build());

        Notification.MediaStyle style = new Notification.MediaStyle()
                .setShowActionsInCompactView(0, 1, 2);
        if (session != null) style.setMediaSession(session.getSessionToken());
        b.setStyle(style);
        if (Build.VERSION.SDK_INT >= 21) b.setColor(getColor(R.color.notif_tint));
        return b.build();
    }

    private PendingIntent openAppIntent() {
        Intent i = new Intent(this, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(this, 0, i, flags);
    }

    /** 通知栏封面：异步取图后补一次通知 */
    private void refreshArtwork() {
        final Track t = current;
        if (t == null || !t.hasArt) return;
        CoverStore.load(this, t, 300, new CoverStore.Cb() {
            @Override
            public void onCover(Bitmap bmp) {
                if (bmp == null || session == null) return;
                if (current != t) return;
                session.setMetadata(new MediaMetadata.Builder()
                        .putString(MediaMetadata.METADATA_KEY_TITLE, t.displayTitle())
                        .putString(MediaMetadata.METADATA_KEY_ARTIST, t.displayArtist())
                        .putString(MediaMetadata.METADATA_KEY_ALBUM, t.displayAlbum())
                        .putLong(MediaMetadata.METADATA_KEY_DURATION, duration())
                        .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, bmp)
                        .build());
                updateNotification();
            }
        });
    }

    // ------------------------------------------------------------ 音频焦点 / 拔耳机
    private final AudioManager.OnAudioFocusChangeListener focusListener =
            new AudioManager.OnAudioFocusChangeListener() {
                @Override
                public void onAudioFocusChange(final int change) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            handleFocus(change);
                        }
                    });
                }
            };

    private void requestFocus() {
        if (am == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            if (focusRequest == null) {
                focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        .setOnAudioFocusChangeListener(focusListener)
                        .setWillPauseWhenDucked(true)
                        .build();
            }
            am.requestAudioFocus(focusRequest);
        }
    }

    private void handleFocus(int change) {
        switch (change) {
            case AudioManager.AUDIOFOCUS_LOSS:
                // 永久丢失。语义上是「别人拿走了，别再抢」。
                //
                // 但实测（日志 18:00:25 / 15:23:52 / 15:06:55）三星会在
                // **没有其他音乐在响**的情况下发 LOSS ——
                // 比如通知音、系统提示音、语音助手结束后。
                // 完全按规范处理的结果就是：音乐莫名其妙停了，必须手点。
                //
                // 折中：暂停，但**也启动看守**。看守会先确认"真的没有别的
                // 音频在播"（isMusicActive），确认后才恢复；有别的音乐在响
                // 就老老实实让位。这样既不会抢别人的，也不会被系统误伤。
                if (isPlaying()) {
                    pausedByFocusLoss = true;
                    pause("focus-loss");
                    scheduleFocusResume();
                }
                break;

            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                // 短暂丢失（来电 / 通知音 / 语音助手）→ 暂停，等 GAIN 自动恢复。
                //
                // ★ 但 GAIN 经常永远不来：有些 ROM（三星尤其）在通知音、
                //   导航播报、Bixby 之后只发 LOSS_TRANSIENT，不发 GAIN ——
                //   于是音乐一直停着，用户必须手点一下才继续。
                //   日志实证：17:46:25 pause(focus-transient) 之后 69 秒无任何恢复。
                //   所以这里启动一个"看守"，超时就自己恢复。
                if (isPlaying()) {
                    pausedByFocusLoss = true;
                    pause("focus-transient");
                    scheduleFocusResume();
                }
                break;

            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                // ★ 只是「别的 App 要出声，你小声点」，**不是要求暂停**。
                //   之前把它当成暂停，结果来一条通知音、一条微信提示音，
                //   音乐就莫名其妙停了 —— 用户反馈"播放突然停止"就是这个。
                //   正确做法是把音量压低，等重新拿到焦点再恢复。
                duckVolume(true);
                break;

            case AudioManager.AUDIOFOCUS_GAIN:
                com.minis.music.util.CrashLog.log("Player", "focus GAIN"
                        + (pausedByFocusLoss ? "（恢复播放）" : ""));
                duckVolume(false);
                cancelFocusResume();
                if (pausedByFocusLoss) {
                    pausedByFocusLoss = false;
                    if (!isPlaying()) play(current);
                }
                break;
        }
    }

    // ------------------------------------------------------------ 焦点恢复看守
    //
    // 问题：LOSS_TRANSIENT 之后等 GAIN，但很多设备根本不发 GAIN，
    // 音乐就一直停着。这里用超时兜底：等不到就自己接上。

    private static final int FOCUS_RESUME_DELAY_MS = 8000;
    private Runnable focusResumeTask;

    /** 自动恢复的次数限制：防止和别的 App 抢焦点形成拉锯 */
    private int autoResumeCount = 0;
    private long autoResumeWindowStart = 0;

    private void scheduleFocusResume() {
        cancelFocusResume();
        focusResumeTask = new Runnable() {
            @Override
            public void run() {
                tryAutoResumeFocus();
            }
        };
        focusHandler.postDelayed(focusResumeTask, FOCUS_RESUME_DELAY_MS);
    }

    private void cancelFocusResume() {
        if (focusResumeTask != null) {
            focusHandler.removeCallbacks(focusResumeTask);
            focusResumeTask = null;
        }
    }

    private final android.os.Handler focusHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());

    /**
     * 超时后自行恢复。
     *
     * 安全性检查（必须有）：只在「系统音频处于正常模式」时恢复。
     * 通话中（MODE_IN_CALL / MODE_IN_COMMUNICATION）绝不恢复 ——
     * 那会直接在通话里放音乐。
     */
    private void tryAutoResumeFocus() {
        focusResumeTask = null;
        if (!pausedByFocusLoss) return;
        if (current == null) { pausedByFocusLoss = false; return; }
        if (isPlaying()) { pausedByFocusLoss = false; return; }

        // ★ 真的有别的音乐在响 → 老老实实让位，不抢。
        //   这是 LOSS 场景下最关键的判断：规范说"永久丢失"是为了不抢用户
        //   正在听的另一个播放器，而不是让通知音把我们的音乐停掉。
        try {
            if (am != null && am.isMusicActive()) {
                com.minis.music.util.CrashLog.log("Player",
                        "焦点看守：检测到其他音频正在播放，不恢复");
                pausedByFocusLoss = false;
                return;
            }
        } catch (Throwable ignored) {}

        // 通话中 / 录音中：不恢复，继续等 GAIN
        try {
            if (am != null) {
                int mode = am.getMode();
                if (mode == AudioManager.MODE_IN_CALL
                        || mode == AudioManager.MODE_IN_COMMUNICATION
                        || mode == AudioManager.MODE_RINGTONE) {
                    com.minis.music.util.CrashLog.log("Player",
                            "焦点看守：系统在通话模式(" + mode + ")，不恢复");
                    pausedByFocusLoss = false;      // 交给 GAIN 或用户
                    return;
                }
            }
        } catch (Throwable ignored) {}

        // 拉锯保护：60 秒内最多自动恢复 3 次
        long now = System.currentTimeMillis();
        if (now - autoResumeWindowStart > 60_000) {
            autoResumeWindowStart = now;
            autoResumeCount = 0;
        }
        if (autoResumeCount >= 3) {
            com.minis.music.util.CrashLog.log("Player",
                    "焦点看守：1 分钟内已自动恢复 " + autoResumeCount + " 次，停止（疑似抢焦点）");
            pausedByFocusLoss = false;
            return;
        }
        autoResumeCount++;

        com.minis.music.util.CrashLog.log("Player",
                "焦点看守：等待 GAIN 超时，自动恢复播放（第 " + autoResumeCount + " 次）");
        pausedByFocusLoss = false;
        play(current);
    }

    private float volumeBeforeDuck = -1f;

    /** CAN_DUCK 时把音量压到 20%，恢复时还原 */
    private void duckVolume(boolean duck) {
        try {
            if (duck) {
                if (volumeBeforeDuck < 0) {
                    volumeBeforeDuck = 1f;
                }
                if (hires != null) hires.setVolume(0.2f);
                if (mp != null) mp.setVolume(0.2f, 0.2f);
            } else {
                if (hires != null) hires.setVolume(1f);
                if (mp != null) mp.setVolume(1f, 1f);
                volumeBeforeDuck = -1f;
            }
        } catch (Throwable ignored) {}
    }


    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) {
                pause("noisy");         // 耳机被拔出 / 蓝牙断开
            }
        }
    };

    private void registerNoisy() {
        if (noisyRegistered) return;
        IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        registerReceiver(noisy, f);
        noisyRegistered = true;
    }

    @Override
    public void onDestroy() {
        cancelSleepTimer();
        com.minis.music.util.CrashLog.log("Service", "onDestroy 被调用"
                + (current == null ? "" : " 曲目=" + current.displayTitle()));
        com.minis.music.data.Loudness.setPlaying(false);
        saveLastPlay();
        flushListenEvent();
        try { statHandler.removeCallbacks(statTick); } catch (Throwable ignored) {}
        if (noisyRegistered) {
            try {
                unregisterReceiver(noisy);
            } catch (Exception ignored) {}
            noisyRegistered = false;
        }
        if (session != null) {
            session.setActive(false);
            session.release();
            session = null;
        }
        try {
            if (hires != null) hires.release();
        } catch (Exception ignored) {}
        try {
            if (mp != null) {
                mp.reset();
                mp.release();
                mp = null;
            }
        } catch (Exception ignored) {}
        if (am != null && focusRequest != null && Build.VERSION.SDK_INT >= 26) {
            am.abandonAudioFocusRequest(focusRequest);
        }
        super.onDestroy();
    }
}
