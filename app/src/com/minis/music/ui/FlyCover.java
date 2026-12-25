package com.minis.music.ui;

import android.graphics.Bitmap;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;

import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

/**
 * 共享元素转场：封面从迷你条「长」到全屏播放页。
 *
 * 为什么不用 Activity 转场：迷你条和 Now Playing 在**同一个 Activity 的同一层布局**里，
 * 不是两个 Activity。所以手动做一个"飞行封面"：
 *   1. 记下起点（迷你条封面在屏幕上的位置和尺寸）
 *   2. 记下终点（Now Playing 封面的位置和尺寸）
 *   3. 造一个临时 CoverView 盖在最上层，从起点动画到终点
 *   4. 动画结束后移除它，让真正的封面显示
 *
 * 用 SpringAnimation 而不是固定时长：iOS 那种"由快到慢再轻轻停住"的感觉来自弹簧物理。
 */
public final class FlyCover {

    public interface Done {
        void onDone();
    }

    private FlyCover() {}

    /** 取一个 View 在其祖先容器坐标系里的位置 */
    private static int[] locIn(View v, View root) {
        int[] p = new int[2];
        v.getLocationInWindow(p);
        int[] r = new int[2];
        root.getLocationInWindow(r);
        return new int[]{p[0] - r[0], p[1] - r[1]};
    }

    /**
     * 执行飞行。
     *
     * @param root     承载飞行图的容器（通常是 Activity 的根 FrameLayout）
     * @param from     起点 View（迷你条封面）
     * @param to       终点 View（播放页大封面）
     * @param bmp      封面图（起点和终点用同一张，避免中途换图）
     * @param expanding true = 展开（小→大），false = 收起（大→小）
     */
    public static void run(final FrameLayout root, final View from, final View to,
                           final Bitmap bmp, final boolean expanding, final Done done) {
        if (root == null || from == null || to == null || bmp == null) {
            if (done != null) done.onDone();
            return;
        }

        final int[] fp = locIn(from, root);
        final int[] tp = locIn(to, root);
        final int fw = from.getWidth(), fh = from.getHeight();
        final int tw = to.getWidth(), th = to.getHeight();
        if (fw <= 0 || fw <= 0 || tw <= 0 || th <= 0) {
            if (done != null) done.onDone();
            return;
        }

        final CoverView fly = new CoverView(root.getContext());
        fly.setBitmap(bmp);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(fw, fh);
        lp.leftMargin = fp[0];
        lp.topMargin = fp[1];
        // 转场期间隐藏真实封面，避免"重影"
        to.setAlpha(0f);
        root.addView(fly, lp);

        final float sx = expanding ? (float) fw / tw : (float) tw / fw;
        final float sy = expanding ? (float) fh / th : (float) th / fh;

        // 起点：小图位置；终点：大图位置
        final int startX = expanding ? fp[0] : tp[0];
        final int startY = expanding ? fp[1] : tp[1];
        final int endX = expanding ? tp[0] : fp[0];
        final int endY = expanding ? tp[1] : fp[1];
        final float startScale = 1f;
        final float endScale = expanding ? (float) tw / fw : (float) fw / tw;

        if (!expanding) {
            // 收起时从大图开始
            lp.width = tw;
            lp.height = th;
            lp.leftMargin = tp[0];
            lp.topMargin = tp[1];
            fly.setLayoutParams(lp);
            fly.setScaleX(1f);
            fly.setScaleY(1f);
        } else {
            fly.setScaleX(1f);
            fly.setScaleY(1f);
        }

        final float targetScale = expanding ? (float) tw / fw : (float) fw / tw;

        // 位置用弹簧（带一点减速的"稳"，不要过冲），缩放同步
        final SpringAnimation ax = new SpringAnimation(fly, DynamicAnimation.X, endX)
                .setStartValue(startX)
                .setSpring(new SpringForce(endX)
                        .setDampingRatio(0.92f)
                        .setStiffness(420f));
        final SpringAnimation ay = new SpringAnimation(fly, DynamicAnimation.Y, endY)
                .setStartValue(startY)
                .setSpring(new SpringForce(endY)
                        .setDampingRatio(0.92f)
                        .setStiffness(420f));
        final SpringAnimation asx = new SpringAnimation(fly, DynamicAnimation.SCALE_X, targetScale)
                .setStartValue(startScale)
                .setSpring(new SpringForce(targetScale)
                        .setDampingRatio(0.92f)
                        .setStiffness(420f));
        final SpringAnimation asy = new SpringAnimation(fly, DynamicAnimation.SCALE_Y, targetScale)
                .setStartValue(startScale)
                .setSpring(new SpringForce(targetScale)
                        .setDampingRatio(0.92f)
                        .setStiffness(420f));

        // 展开时按终点尺寸放大，需要从左上角为轴
        fly.setPivotX(0f);
        fly.setPivotY(0f);

        ay.addEndListener(new DynamicAnimation.OnAnimationEndListener() {
            @Override
            public void onAnimationEnd(DynamicAnimation a, boolean canceled, float v, float vel) {
                try {
                    root.removeView(fly);
                } catch (Exception ignored) {}
                if (done != null) done.onDone();
            }
        });

        ax.start();
        ay.start();
        asx.start();
        asy.start();
    }
}
