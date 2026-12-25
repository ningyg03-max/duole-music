package com.minis.music.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/** 圆角封面。没有封面时画一个音符占位，避免列表出现空洞。 */
public class CoverView extends View {

    private Bitmap bmp;
    private final Paint imgPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint notePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private float radius;

    public CoverView(Context c) {
        this(c, null);
    }

    public CoverView(Context c, AttributeSet a) {
        super(c, a);
        radius = 8f * getResources().getDisplayMetrics().density;
        bgPaint.setColor(c.getColor(com.minis.music.R.color.cover_placeholder));
        notePaint.setColor(c.getColor(com.minis.music.R.color.cover_note));
        setLayerType(LAYER_TYPE_HARDWARE, null);
        applyOutline();
    }

    /** 让 elevation 的阴影跟着圆角走，否则是方角阴影，一眼假 */
    private void applyOutline() {
        setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
        setClipToOutline(false);
    }

    /** 圆角半径，单位 dp；0 表示跟随默认 */
    public void setCornerDp(float dp) {
        radius = dp * getResources().getDisplayMetrics().density;
        invalidateOutline();
        invalidate();
    }

    public void setBitmap(Bitmap b) {
        if (b == bmp) return;
        bmp = b;
        if (b != null) {
            BitmapShader sh = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            imgPaint.setShader(sh);
        } else {
            imgPaint.setShader(null);
        }
        invalidate();
    }

    public Bitmap getBitmap() {
        return bmp;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        rect.set(0, 0, w, h);

        if (bmp == null || imgPaint.getShader() == null) {
            canvas.drawRoundRect(rect, radius, radius, bgPaint);
            drawNote(canvas, w, h);
            return;
        }

        // 等比铺满（cover 效果）
        float scale = Math.max((float) w / bmp.getWidth(), (float) h / bmp.getHeight());
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        m.postTranslate((w - bmp.getWidth() * scale) / 2f,
                (h - bmp.getHeight() * scale) / 2f);
        BitmapShader sh = new BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        sh.setLocalMatrix(m);
        imgPaint.setShader(sh);
        canvas.drawRoundRect(rect, radius, radius, imgPaint);
    }

    private void drawNote(Canvas c, int w, int h) {
        float cx = w * 0.36f, cy = h * 0.70f, r = w * 0.145f;
        c.drawCircle(cx, cy, r, notePaint);
        float stemW = w * 0.055f;
        c.drawRect(w * 0.45f, h * 0.26f, w * 0.45f + stemW, cy, notePaint);
        // 旗子：一段斜向的细长圆角条
        c.save();
        c.rotate(-18f, w * 0.47f, h * 0.30f);
        c.drawRoundRect(w * 0.45f, h * 0.24f, w * 0.45f + w * 0.20f,
                h * 0.30f, stemW / 2f, stemW / 2f, notePaint);
        c.restore();
    }

    /** 直接由 View 尺寸换算 dp */
    public static float dp(View v, float value) {
        return value * v.getResources().getDisplayMetrics().density;
    }
}
