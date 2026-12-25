package com.minis.music.util;

import android.graphics.Bitmap;

/**
 * 从封面里取主色。不依赖 Palette，也不依赖 android.graphics.Color 的静态方法
 * （那些在主机构建里是 stub，且每像素 new float[3] 太慢）。
 *
 * 算法：缩到 48×48 → 按 4bit/通道 分桶 → 用「饱和度 + 亮度」加权找主色桶 → 取桶内平均 → 调色。
 *
 * 为什么要分桶：直接求平均会得到灰褐色。封面往往只有一个主色块 + 大量暗部，
 * 平均下来什么都看不出来。分桶 + 饱和加权才能抓到那个"有颜色"的区域。
 */
public final class ColorPicker {

    public static final int DEFAULT = 0xFF2C2C2E;

    private ColorPicker() {}

    public static int dominant(Bitmap src) {
        if (src == null || src.getWidth() < 2) return DEFAULT;
        int n = 48;
        Bitmap small;
        try {
            small = Bitmap.createScaledBitmap(src, n, n, false);
        } catch (Throwable e) {
            return DEFAULT;
        }
        int[] px = new int[n * n];
        try {
            small.getPixels(px, 0, n, 0, 0, n, n);
        } catch (Throwable e) {
            return DEFAULT;
        } finally {
            if (small != src) small.recycle();
        }
        return dominantOf(px, px.length);
    }

    /**
     * 纯算法核心：输入任意像素数组，返回调过的主色。抽出来是为了能在 JVM 里单测
     * （Bitmap 在 android.jar 里是 stub，无法在主机构造）。
     */
    public static int dominantOf(int[] px, int len) {
        if (px == null || len < 4) return DEFAULT;

        int[] weight = new int[4096];        // 16 × 16 × 16
        int[] rs = new int[4096], gs = new int[4096], bs = new int[4096];
        int[] cnt = new int[4096];

        for (int i = 0; i < len; i++) {
            int c = px[i];
            int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;

            int mx = r > g ? (r > b ? r : b) : (g > b ? g : b);
            int mn = r < g ? (r < b ? r : b) : (g < b ? g : b);
            if (mx < 31) continue;                       // 太暗（<0.12）不要
            float sat = mx == 0 ? 0f : (mx - mn) / (float) mx;
            float val = mx / 255f;

            float w = sat * 0.78f + val * 0.22f;
            if (sat < 0.08f) w *= 0.35f;                 // 近乎无彩色的也削弱
            if (w <= 0.02f) continue;

            int idx = ((r >> 4) << 8) | ((g >> 4) << 4) | (b >> 4);
            weight[idx] += (int) (w * 100f);
            rs[idx] += r;
            gs[idx] += g;
            bs[idx] += b;
            cnt[idx]++;
        }

        int bestIdx = -1, best = -1;
        for (int i = 0; i < weight.length; i++) {
            if (weight[i] > best) {
                best = weight[i];
                bestIdx = i;
            }
        }
        if (bestIdx < 0 || cnt[bestIdx] == 0) return DEFAULT;

        int r = rs[bestIdx] / cnt[bestIdx];
        int g = gs[bestIdx] / cnt[bestIdx];
        int b = bs[bestIdx] / cnt[bestIdx];
        return tune(r, g, b);
    }

    /**
     * 调色：作为渐变底不能太暗也不能太亮，否则叠上去整体发灰或发白。
     *
     * 关键：**保饱和度不能无脑拉高**。灰阶封面（黑白照片、纯色卡）本身没有色相，
     * 强行把饱和度提到 0.30 会凭空造出一个红色调（因为灰色 h=0 就是红）。
     * 所以色彩本身很弱时保持中性，只调明度。
     */
    public static int tune(int r, int g, int b) {
        float[] hsv = toHsv(r, g, b);
        float s = hsv[1];
        if (s < 0.12f) {
            s = Math.min(s, 0.10f);              // 灰阶：保持中性，别造色
        } else {
            s = clamp(s, 0.30f, 0.85f);          // 有色：给足饱和度
        }
        float v = clamp(hsv[2], 0.30f, 0.62f);
        return fromHsv(hsv[0], s, v);
    }

    /** 把颜色压暗到指定明度倍数（给渐变另一端用，-1 表示保持明度） */
    public static int darken(int color, float factor) {
        float[] hsv = toHsv((color >> 16) & 0xFF, (color >> 8) & 0xFF, color & 0xFF);
        return fromHsv(hsv[0], hsv[1], Math.max(0f, hsv[2] * factor));
    }

    public static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    // ---------------------------------------------------------------- 颜色空间
    /** 返回 {h(0..360), s(0..1), v(0..1)} */
    public static float[] toHsv(int r, int g, int b) {
        float rf = r / 255f, gf = g / 255f, bf = b / 255f;
        float mx = Math.max(rf, Math.max(gf, bf));
        float mn = Math.min(rf, Math.min(gf, bf));
        float d = mx - mn;
        float h = 0f;
        if (d > 1e-6f) {
            if (mx == rf) {
                h = 60f * (((gf - bf) / d) % 6f);
            } else if (mx == gf) {
                h = 60f * (((bf - rf) / d) + 2f);
            } else {
                h = 60f * (((rf - gf) / d) + 4f);
            }
            if (h < 0) h += 360f;
        }
        float s = mx <= 1e-6f ? 0f : d / mx;
        return new float[]{h, s, mx};
    }

    public static int fromHsv(float h, float s, float v) {
        float c = v * s;
        float hp = (h % 360f) / 60f;
        if (hp < 0) hp += 6f;
        float x = c * (1f - Math.abs((hp % 2f) - 1f));
        float r1, g1, b1;
        if (hp < 1) { r1 = c; g1 = x; b1 = 0; }
        else if (hp < 2) { r1 = x; g1 = c; b1 = 0; }
        else if (hp < 3) { r1 = 0; g1 = c; b1 = x; }
        else if (hp < 4) { r1 = 0; g1 = x; b1 = c; }
        else if (hp < 5) { r1 = x; g1 = 0; b1 = c; }
        else { r1 = c; g1 = 0; b1 = x; }
        float m = v - c;
        int r = Math.round((r1 + m) * 255f);
        int g = Math.round((g1 + m) * 255f);
        int b = Math.round((b1 + m) * 255f);
        return 0xFF000000 | (clamp255(r) << 16) | (clamp255(g) << 8) | clamp255(b);
    }

    private static int clamp255(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
