package com.minis.music.ui;

import android.view.MotionEvent;
import android.view.View;

import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

/**
 * 按钮按下的手感：按下缩小到 0.94，松手弹回 —— 带弹性，不是线性插值。
 *
 * iOS 的手感来自「弹簧物理」而不是「固定时长动画」：
 *   - 快速点一下 → 很快回弹，不拖沓
 *   - 按住不放 → 停在缩小状态
 *   - 松手 → 有一点过冲再回正
 *
 * 用 SpringAnimation 而不是 ValueAnimator 就是因为这个过冲。
 */
public final class Press {

    private static final float SCALE_DOWN = 0.94f;
    /** 阻尼比：< 1 会过冲。0.45 左右的手感接近 iOS */
    private static final float DAMPING = 0.45f;
    /** 刚度：越大回弹越快 */
    private static final float STIFFNESS = 900f;

    private Press() {}

    /** 给任意 View 加按下缩放反馈 */
    public static void attach(View v) {
        attach(v, SCALE_DOWN);
    }

    public static void attach(final View v, final float scaleDown) {
        if (v == null) return;
        v.setClickable(true);

        v.setOnTouchListener(new View.OnTouchListener() {
            private SpringAnimation animX, animY;

            @Override
            public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        animateTo(view, scaleDown);
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        animateTo(view, 1f);
                        break;
                    default:
                        break;
                }
                return false;   // 不拦截，让 View 自己的点击正常触发
            }

            private void animateTo(View target, float end) {
                if (animX != null) animX.cancel();
                if (animY != null) animY.cancel();

                animX = new SpringAnimation(target, DynamicAnimation.SCALE_X, end)
                        .setSpring(new SpringForce(end)
                                .setDampingRatio(DAMPING)
                                .setStiffness(STIFFNESS));
                animY = new SpringAnimation(target, DynamicAnimation.SCALE_Y, end)
                        .setSpring(new SpringForce(end)
                                .setDampingRatio(DAMPING)
                                .setStiffness(STIFFNESS));
                animX.start();
                animY.start();
            }
        });
    }

    /** 只给"圆角/圆形"按钮用，避免方角按钮缩放时露出背景 */
    public static void attachSoft(View v) {
        attach(v, 0.96f);
    }
}
