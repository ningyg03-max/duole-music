package com.minis.music.util;

import android.graphics.Bitmap;

/**
 * 高斯模糊背景：不用 RenderEffect（API 31+ 才有，且每帧 GPU 开销高）。
 *
 * 做法是「缩小 → 小图上做多次盒式模糊 → 放大绘制」。
 * 缩到 60px 宽之后，模糊半径 3 就相当于原图上几十像素的模糊，
 * 而计算量只有 3600 像素 × 3 遍，完全无感。放大时靠 draw 的双线性插值再抹一次。
 */
public final class Blur {

    private Blur() {}

    public static Bitmap blur(Bitmap src, int targetWidth) {
        if (src == null || src.getWidth() <= 0) return null;
        int w = Math.max(8, targetWidth);
        int h = Math.max(8, Math.round((float) src.getHeight() / src.getWidth() * w));
        Bitmap small;
        try {
            small = Bitmap.createScaledBitmap(src, w, h, true);
        } catch (Throwable e) {
            return null;
        }
        int[] px = new int[w * h];
        small.getPixels(px, 0, w, 0, 0, w, h);
        small.recycle();

        blurPixels(px, w, h);

        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(px, 0, w, 0, 0, w, h);
        return out;
    }

    /** 纯算法核心，抽出来便于 JVM 单测：三遍盒式模糊，半径 3/3/2 */
    public static void blurPixels(int[] px, int w, int h) {
        if (px == null || w <= 0 || h <= 0 || px.length < w * h) return;
        boxBlur(px, w, h, 3);
        boxBlur(px, w, h, 3);
        boxBlur(px, w, h, 2);
    }

    /** 一维盒式模糊，先横后竖 */
    private static void boxBlur(int[] px, int w, int h, int radius) {
        int[] tmp = new int[Math.max(w, h)];
        // 横向
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int r = 0, g = 0, b = 0, cnt = 0;
                int from = Math.max(0, x - radius);
                int to = Math.min(w - 1, x + radius);
                for (int i = from; i <= to; i++) {
                    int c = px[row + i];
                    r += (c >> 16) & 0xFF;
                    g += (c >> 8) & 0xFF;
                    b += c & 0xFF;
                    cnt++;
                }
                tmp[x] = 0xFF000000 | ((r / cnt) << 16) | ((g / cnt) << 8) | (b / cnt);
            }
            System.arraycopy(tmp, 0, px, row, w);
        }
        // 纵向
        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) {
                int r = 0, g = 0, b = 0, cnt = 0;
                int from = Math.max(0, y - radius);
                int to = Math.min(h - 1, y + radius);
                for (int i = from; i <= to; i++) {
                    int c = px[i * w + x];
                    r += (c >> 16) & 0xFF;
                    g += (c >> 8) & 0xFF;
                    b += c & 0xFF;
                    cnt++;
                }
                tmp[y] = 0xFF000000 | ((r / cnt) << 16) | ((g / cnt) << 8) | (b / cnt);
            }
            for (int y = 0; y < h; y++) px[y * w + x] = tmp[y];
        }
    }
}
