package com.minis.music.util;

import android.app.Activity;
import android.graphics.Color;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

/**
 * 让界面「融入系统」：状态栏和导航栏透明，内容延伸到它们后面。
 *
 * 不做这件事的后果就是 App 顶部有一条明显的分割线 ——
 * 状态栏是 window 的纯色背景，内容区是渐变/图片，两者色差就是那条线。
 *
 * 两个配套动作缺一不可：
 *   1. 状态栏/导航栏颜色设透明 + 关掉系统强制对比度 scrim
 *   2. 给根布局加 padding，否则内容会被状态栏挡住
 */
public final class EdgeToEdge {

    private EdgeToEdge() {}

    /** 在 setContentView 之后调用 */
    public static void apply(Activity a, int bgColor) {
        Window w = a.getWindow();
        if (w == null) return;

        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
        } else if (Build.VERSION.SDK_INT >= 21) {
            w.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }

        if (Build.VERSION.SDK_INT >= 21) {
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= 29) {
                // 三星等机型不开这个，透明后仍会画一层 scrim，看起来还是一条线
                w.setStatusBarContrastEnforced(false);
                w.setNavigationBarContrastEnforced(false);
            }
            w.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                    | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        }

        setLightBars(a, isLightBackground(bgColor));
    }

    /** true = 浅色背景，需要深色图标 */
    public static boolean isLightBackground(int color) {
        double lum = (0.299 * Color.red(color) + 0.587 * Color.green(color)
                + 0.114 * Color.blue(color)) / 255.0;
        return lum > 0.55;
    }

    public static void setLightBars(Activity a, boolean light) {
        if (a == null || a.getWindow() == null) return;
        View decor = a.getWindow().getDecorView();
        if (decor == null) return;
        int vis = decor.getSystemUiVisibility();
        if (light) {
            vis |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) {
                vis |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
        } else {
            vis &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) {
                vis &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
        }
        decor.setSystemUiVisibility(vis);
    }

    /** 给某个 View 加上状态栏高度的顶部 padding（保留原有 padding） */
    public static void padTop(Activity a, View v) {
        if (v == null) return;
        v.setPadding(v.getPaddingLeft(), v.getPaddingTop() + statusBarHeight(a),
                v.getPaddingRight(), v.getPaddingBottom());
    }

    public static void padBottom(Activity a, View v) {
        if (v == null) return;
        v.setPadding(v.getPaddingLeft(), v.getPaddingTop(),
                v.getPaddingRight(), v.getPaddingBottom() + navBarHeight(a));
    }

    public static int statusBarHeight(Activity a) {
        int id = a.getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (id > 0) return a.getResources().getDimensionPixelSize(id);
        return Math.round(24 * a.getResources().getDisplayMetrics().density);
    }

    public static int navBarHeight(Activity a) {
        int id = a.getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        if (id > 0) return a.getResources().getDimensionPixelSize(id);
        return Math.round(24 * a.getResources().getDisplayMetrics().density);
    }
}
