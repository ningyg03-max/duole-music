package com.minis.music.ui;

import android.view.View;
import android.widget.AbsListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

/**
 * 大标题收缩：滚动时 34sp 大标题缩小并上移，同时 17sp 小标题淡入。
 *
 * 同时支持 ListView（走 OnScrollListener）和 RecyclerView（走 OnScrollListener），
 * 两者接口不一样，所以分成两个重载。
 */
public final class CollapsingHeader {

    /** 滚动多少像素后完全收起 */
    private static final float TRAVEL_DP = 22f;

    private CollapsingHeader() {}

    // ---------------------------------------------------------------- ListView
    public static void attach(AbsListView list, View header,
                              TextView big, TextView small) {
        if (list == null || big == null || small == null) return;
        final float d = list.getResources().getDisplayMetrics().density;
        final float travel = TRAVEL_DP * d;
        big.setPivotX(0f);
        reset(big, small);          // 初始必须是展开态
        big.post(new Runnable() {
            @Override
            public void run() {
                big.setPivotY(big.getHeight());
            }
        });

        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView v, int state) {}

            @Override
            public void onScroll(AbsListView v, int first, int count, int total) {
                float t;
                if (first > 0) {
                    t = 1f;
                } else {
                    View c0 = v.getChildAt(0);
                    t = c0 == null ? 0f : clamp(-c0.getTop() / travel);
                }
                apply(big, small, t, d);
            }
        });
    }

    // ---------------------------------------------------------------- RecyclerView
    public static void attach(RecyclerView list, View header,
                              TextView big, TextView small) {
        if (list == null || big == null || small == null) return;
        final float d = list.getResources().getDisplayMetrics().density;
        final float travel = TRAVEL_DP * d;
        big.setPivotX(0f);
        reset(big, small);          // 初始必须是展开态
        big.post(new Runnable() {
            @Override
            public void run() {
                big.setPivotY(big.getHeight());
            }
        });

        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                RecyclerView.LayoutManager lm = rv.getLayoutManager();
                float t;
                if (lm != null && lm.getChildCount() > 0
                        && lm.getChildAt(0) != null) {
                    View c0 = lm.getChildAt(0);
                    int pos = rv.getChildAdapterPosition(c0);
                    if (pos > 0) {
                        t = 1f;
                    } else {
                        t = clamp(-c0.getTop() / travel);
                    }
                } else {
                    t = 0f;
                }
                apply(big, small, t, d);
            }
        });
    }

    /**
     * 复位到"大标题完全展开"的状态。
     *
     * 为什么要显式调：RecyclerView 首次布局时 onScrolled 可能带着
     * 一次异常的偏移量（尤其在 clipToPadding=false / 动态高度下），
     * 会把 t 算成 1 —— 结果一进页面小标题就已经顶在中间，
     * 大标题看不见，看着就是"标题变小了还居中，下面一大片空白"。
     */
    public static void reset(TextView big, TextView small) {
        if (big == null || small == null) return;
        big.setTranslationY(0f);
        big.setScaleX(1f);
        big.setScaleY(1f);
        big.setAlpha(1f);
        small.setAlpha(0f);
    }

    private static float clamp(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static void apply(TextView big, TextView small, float t, float d) {
        big.setTranslationY(-t * 8f * d);
        float scale = 1f - 0.45f * t;
        big.setScaleX(scale);
        big.setScaleY(scale);
        big.setAlpha(1f - clamp((t - 0.4f) / 0.6f));
        small.setAlpha(clamp((t - 0.5f) / 0.5f));
    }
}
