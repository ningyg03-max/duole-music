package com.minis.music.play;

/**
 * 播放健康监控的纯逻辑状态机，方便脱离 Android 单测。
 *
 * 两类故障：
 *  1. 准备超时：用户已经请求播放，但引擎在 PREPARE_TIMEOUT_MS 内既没真正播放，
 *     也没有进度变化（MediaPlayer.prepareAsync 永久不回调是典型场景）。
 *  2. 播放卡死：引擎声称正在播放，但 position 连续 STALL_TIMEOUT_MS 不前进。
 */
public final class PlaybackHealthMonitor {
    public static final int ACTION_NONE = 0;
    public static final int ACTION_STALL = 1;
    public static final int ACTION_PREPARE_TIMEOUT = 2;

    /** 正常播放时，位置多久不前进判定为卡死。 */
    public static final long STALL_TIMEOUT_MS = 5000L;
    /** 从请求播放到真正开始出声的最长等待。 */
    public static final long PREPARE_TIMEOUT_MS = 10000L;

    private boolean active;
    private int lastPos;
    private long startedAt;
    private long lastProgressAt;

    public void reset() {
        active = false;
        lastPos = 0;
        startedAt = 0;
        lastProgressAt = 0;
    }

    public void start(long nowMs, int positionMs) {
        active = true;
        lastPos = Math.max(0, positionMs);
        startedAt = nowMs;
        lastProgressAt = nowMs;
    }

    public boolean isActive() {
        return active;
    }

    /**
     * @param playing   引擎是否真的在播放（不是 UI 的期望状态）
     * @param preparing 是否仍在准备音源
     */
    public int evaluate(long nowMs, int positionMs, boolean playing, boolean preparing) {
        if (!active) return ACTION_NONE;
        int pos = Math.max(0, positionMs);
        if (pos != lastPos) {
            lastPos = pos;
            lastProgressAt = nowMs;
            return ACTION_NONE;
        }

        if (playing && nowMs - lastProgressAt >= STALL_TIMEOUT_MS) {
            active = false;
            return ACTION_STALL;
        }

        if (!playing && nowMs - startedAt >= PREPARE_TIMEOUT_MS) {
            // preparing=false 且 playing=false 也属于异常：play 已请求，却没有通路在工作。
            active = false;
            return ACTION_PREPARE_TIMEOUT;
        }
        return ACTION_NONE;
    }
}
