package com.minis.music.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/**
 * 可拖动的进度条。
 *
 * 常态是一条 2dp 的细线，按下变粗到 7dp 并显示圆形滑块 ——
 * 和 Apple Music 的手感一致。
 *
 * 曾经做过「跳动波形」的版本，因为两个原因去掉了：
 *   1. SAF 下拿不到文件路径，波形抽不出来
 *   2. 要解码整首歌才取 96 个 RMS 值，93MB/192kHz 的文件要十几秒，代价太大
 */
public class Scrubber extends View {

    public interface Cb {
        void onScrubStart();

        void onScrub(float progress);

        void onScrubEnd(float progress);
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private float progress = 0f;          // 0..1 当前播放位置
    private boolean dragging = false;
    private float dragProgress = 0f;
    private Cb cb;

    private float heightDp = 2f, heightDragDp = 7f;
    private float thumbDp = 7f;

    public Scrubber(Context c) {
        this(c, null);
    }

    /** XML 里的自定义 View 必须提供这个构造，否则 LayoutInflater 直接崩 */
    public Scrubber(Context c, android.util.AttributeSet a) {
        super(c, a);
        trackPaint.setColor(0x33FFFFFF);
        fillPaint.setColor(0xFFFFFFFF);
        thumbPaint.setColor(0xFFFFFFFF);
        setWillNotDraw(false);
        setClickable(true);
    }

    public void setColors(int track, int fill) {
        trackPaint.setColor(track);
        fillPaint.setColor(fill);
        thumbPaint.setColor(fill);
        invalidate();
    }

    public void setCb(Cb c) {
        cb = c;
    }

    public boolean isDragging() {
        return dragging;
    }

    public void setProgress(float p) {
        if (dragging) return;
        progress = Math.max(0f, Math.min(1f, p));
        invalidate();
    }

    public float progress() {
        return dragging ? dragProgress : progress;
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        float d = getResources().getDisplayMetrics().density;
        // 触摸区比视觉高度大得多，方便按到
        int h = (int) (thumbDp * 3f * d);
        setMeasuredDimension(resolveSize(getSuggestedMinimumWidth(), wSpec), h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float d = getResources().getDisplayMetrics().density;
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cy = h / 2f;
        float barH = (dragging ? heightDragDp : heightDp) * d;
        float radius = barH / 2f;

        float p = dragging ? dragProgress : progress;
        float filled = w * Math.max(0f, Math.min(1f, p));

        // 底轨
        canvas.drawRoundRect(0, cy - radius, w, cy + radius, radius, radius, trackPaint);
        // 已播放部分
        if (filled > 0) {
            canvas.drawRoundRect(0, cy - radius, filled, cy + radius,
                    radius, radius, fillPaint);
        }
        // 拖动时的滑块
        if (dragging) {
            float tr = thumbDp * d;
            canvas.drawCircle(filled, cy, tr, thumbPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int w = getWidth();
        if (w <= 0) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                dragProgress = clamp(e.getX() / w);
                if (cb != null) cb.onScrubStart();
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging) return false;
                dragProgress = clamp(e.getX() / w);
                if (cb != null) cb.onScrub(dragProgress);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!dragging) return false;
                dragging = false;
                float p = clamp(e.getX() / w);
                progress = p;
                if (cb != null) cb.onScrubEnd(p);
                invalidate();
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    private static float clamp(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }
}
