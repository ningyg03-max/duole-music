package com.minis.music.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/** 在线音乐引导页的轻量波形装饰：只画 18 根圆角柱，不分配动画对象。 */
public class OnlineWaveformView extends View {
    private static final float[] LEVELS = {
            0.24f, 0.50f, 0.76f, 0.44f, 0.94f, 0.62f, 0.32f, 0.80f, 1.0f,
            0.66f, 0.40f, 0.84f, 0.50f, 0.28f, 0.72f, 0.38f, 0.56f, 0.25f,
            0.46f, 0.30f
    };
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    public OnlineWaveformView(Context c) { super(c); }

    public OnlineWaveformView(Context c, AttributeSet a) { super(c, a); }

    public OnlineWaveformView(Context c, AttributeSet a, int defStyle) {
        super(c, a, defStyle);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float gap = 4f * getResources().getDisplayMetrics().density;
        float bw = (w - gap * (LEVELS.length - 1)) / LEVELS.length;
        if (bw <= 0) return;
        float cy = h * 0.5f;
        for (int i = 0; i < LEVELS.length; i++) {
            float bh = Math.max(3f, h * LEVELS[i]);
            float left = i * (bw + gap);
            rect.set(left, cy - bh * 0.5f, left + bw, cy + bh * 0.5f);
            paint.setColor(Color.rgb(250, 45 + (i % 3) * 8, 72 + (i % 4) * 5));
            paint.setAlpha(i % 3 == 0 ? 235 : 210);
            canvas.drawRoundRect(rect, bw * 0.5f, bw * 0.5f, paint);
        }
    }
}
