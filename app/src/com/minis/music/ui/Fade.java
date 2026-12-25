package com.minis.music.ui;

import android.view.View;
import android.view.animation.Interpolator;

/**
 * 控件淡入淡出的统一动画工具。
 *
 * 为什么不能只用 alpha 变化：
 *   单纯的 alpha 0↔1 在深色半透明背景上看起来像"闪一下"，
 *   没有空间感。Apple Music 的做法是 **位移 + 淡入 + 错峰**：
 *
 *   消失：整体往下沉一点点（8dp），下面的元素先走、上面的后走
 *   出现：从下方 12dp 处升上来，下面的元素先到、上面的后到
 *
 * 错峰（stagger）是关键 —— 同时动看着像"整块开关"，
 * 错开 20~40ms 才有"依次浮现"的层次。
 */
public final class Fade {

    /** iOS 那种"先快后慢"的减速曲线 */
    public static final Interpolator EASE_OUT = new Interpolator() {
        @Override
        public float getInterpolation(float t) {
            float x = t - 1f;
            return x * x * x + 1f;      // ease-out cubic
        }
    };

    /** 淡出用的曲线：先慢后快，让元素"滑走"而不是"被关掉" */
    public static final Interpolator EASE_IN = new Interpolator() {
        @Override
        public float getInterpolation(float t) {
            return t * t * t;
        }
    };

    private Fade() {}

    /**
     * 依次淡出。
     *
     * @param views    要淡出的 View（按"从下往上"的顺序传，先走的在前）
     * @param dyDp     向下位移（dp），0 表示不动
     * @param duration 单个元素的时长
     * @param stagger  相邻元素的启动间隔（ms）
     */
    public static void out(final View[] views, float dyDp, long duration, long stagger) {
        if (views == null) return;
        float d = views.length > 0 && views[0] != null
                ? views[0].getResources().getDisplayMetrics().density : 1f;
        float dy = dyDp * d;
        for (int i = 0; i < views.length; i++) {
            View v = views[i];
            if (v == null) continue;
            v.setClickable(false);
            v.animate()
                    .alpha(0f)
                    .translationY(dy)
                    .setStartDelay(i * stagger)
                    .setDuration(duration)
                    .setInterpolator(EASE_IN)
                    .start();
        }
    }

    /**
     * 依次淡入。
     *
     * @param views    要淡入的 View（顺序同上）
     * @param fromDyDp 起始下移量（dp），会从 该位移 → 0
     */
    public static void in(View[] views, float fromDyDp, long duration, long stagger) {
        if (views == null) return;
        float d = views.length > 0 && views[0] != null
                ? views[0].getResources().getDisplayMetrics().density : 1f;
        float dy = fromDyDp * d;
        for (int i = 0; i < views.length; i++) {
            View v = views[i];
            if (v == null) continue;
            v.setTranslationY(dy);       // 先摆到下方
            v.setAlpha(0f);
            v.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(i * stagger)
                    .setDuration(duration)
                    .setInterpolator(EASE_OUT)
                    .start();
            v.setClickable(true);
        }
    }

    // ---------------------------------------------------------------- 整体动画
    //
    // 用「整块」而不是「逐元素错峰」的场景：
    // 底部控制区（进度条+时间+按钮+随机循环）视觉上是一个整体，
    // 逐个加位移和错峰会看着像"零件一个个掉下去"，散掉。
    // 整体动 + 只有 alpha 和很小的共同位移，才读得出"一整块在收"。

    public static void outSingle(View v, float dyDp, long duration) {
        if (v == null) return;
        float d = v.getResources().getDisplayMetrics().density;
        v.setClickable(false);
        v.animate()
                .alpha(0f)
                .translationY(dyDp * d)
                .setDuration(duration)
                .setInterpolator(EASE_IN)
                .start();
    }

    public static void inSingle(View v, float fromDyDp, long duration) {
        if (v == null) return;
        float d = v.getResources().getDisplayMetrics().density;
        v.setTranslationY(fromDyDp * d);
        v.setAlpha(0f);
        v.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(duration)
                .setInterpolator(EASE_OUT)
                .start();
        v.setClickable(true);
    }

    public static void resetSingle(View v) {
        if (v == null) return;
        v.animate().cancel();
        v.setAlpha(1f);
        v.setTranslationY(0f);
        v.setClickable(true);
    }

    /** 立刻归位（页面关闭时用，避免残留位移） */
    public static void reset(View[] views) {
        if (views == null) return;
        for (View v : views) {
            if (v == null) continue;
            v.animate().cancel();
            v.setAlpha(1f);
            v.setTranslationY(0f);
            v.setClickable(true);
        }
    }
}
