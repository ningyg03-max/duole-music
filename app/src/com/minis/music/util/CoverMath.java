package com.minis.music.util;

/**
 * 封面尺寸计算（纯函数，不依赖任何 Android 类，可在 JVM 直接单测）。
 *
 * 从 CoverStore 抽出来的原因：CoverStore 的静态初始化里有 Handler，
 * 在 JVM 里会抛 "Stub!"，导致这些算法没法测。
 */
public final class CoverMath {

    private CoverMath() {}

    /**
     * 计算缩放后的尺寸。
     *
     * 规则：**短边**缩到 px，而不是长边。
     * 封面 View 用的是 cover 效果（等比铺满再裁），需要短边够大。
     * 按长边缩的话 800×717 缩到 479，短边只剩 429，
     * 再被放大到 479 —— 就糊了。
     */
    public static int[] scaledSize(int srcW, int srcH, int px) {
        // 负数当作无效输入，原样返回
        if (srcW <= 0 || srcH <= 0 || px <= 0) return new int[]{srcW, srcH};
        int shortSide = Math.min(srcW, srcH);
        int longSide = Math.max(srcW, srcH);

        float s = (float) px / shortSide;

        // ★ 上限检查必须在"已经够大就直接返回"之前做。
        // 否则 1000×200 请求 479：短边 200 < 479 → s = 2.4 > 1 → 提前返回，
        // 长边 1000 纹丝不动，"不许超过 px*2"这条规则形同虚设。
        if (longSide * Math.max(s, 1f) > px * 2) {
            s = (float) (px * 2) / longSide;
        } else if (s >= 1f) {
            return new int[]{srcW, srcH};       // 已经不超上限且够大，不缩放
        }

        int w = Math.max(1, Math.round(srcW * s));
        int h = Math.max(1, Math.round(srcH * s));
        return new int[]{w, h};
    }

    /** 计算采样率（inSampleSize 必须是 2 的幂） */
    public static int sampleFor(int w, int h, int target) {
        int sample = 1;
        if (w <= 0 || h <= 0 || target <= 0) return 1;
        int max = Math.max(w, h);
        while (max / (sample * 2) >= target) sample *= 2;
        return sample;
    }
}
