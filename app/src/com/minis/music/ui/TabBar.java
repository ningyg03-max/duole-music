package com.minis.music.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 底部 Tab：5 个图标 + 文字。没用 ViewPager（无 AndroidX），
 * 用「页面叠起来 + 切可见性」实现，切换零延迟。
 */
public class TabBar extends LinearLayout {

    public interface OnTabSelected {
        void onSelected(int index);
    }

    private final int[] icons;
    private final String[] labels;
    private final ImageView[] iconViews;
    private final TextView[] labelViews;

    private int selected = 0;
    private int colorActive, colorIdle;
    private OnTabSelected cb;

    public TabBar(Context c, int[] icons, String[] labels) {
        super(c);
        this.icons = icons;
        this.labels = labels;
        this.iconViews = new ImageView[icons.length];
        this.labelViews = new TextView[icons.length];
        colorActive = c.getColor(com.minis.music.R.color.accent);
        colorIdle = c.getColor(com.minis.music.R.color.text_tertiary);
        setOrientation(HORIZONTAL);
        build();
        apply();
    }

    private void build() {
        float d = getResources().getDisplayMetrics().density;
        for (int i = 0; i < icons.length; i++) {
            LinearLayout item = new LinearLayout(getContext());
            item.setOrientation(VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LayoutParams.MATCH_PARENT, 1f));

            ImageView iv = new ImageView(getContext());
            iv.setImageResource(icons[i]);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    Math.round(23 * d), Math.round(23 * d));
            iv.setLayoutParams(ilp);
            iconViews[i] = iv;
            item.addView(iv);

            TextView tv = new TextView(getContext());
            tv.setText(labels[i]);
            tv.setTextSize(10f);
            tv.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            tlp.topMargin = Math.round(2 * d);
            tv.setLayoutParams(tlp);
            labelViews[i] = tv;
            item.addView(tv);

            final int idx = i;
            item.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    select(idx);
                }
            });
            addView(item);
        }
    }

    public void setOnTabSelected(OnTabSelected l) {
        cb = l;
    }

    public void select(int index) {
        if (index < 0 || index >= icons.length) return;
        boolean changed = index != selected;
        selected = index;
        apply();
        if (cb != null && changed) cb.onSelected(index);
    }

    public int selected() {
        return selected;
    }

    /** 不触发回调地同步选中态（返回键从详情页回来时用） */
    public void setSelectedSilently(int index) {
        if (index < 0 || index >= icons.length) return;
        selected = index;
        apply();
    }

    private void apply() {
        for (int i = 0; i < icons.length; i++) {
            int c = i == selected ? colorActive : colorIdle;
            iconViews[i].setColorFilter(c);
            labelViews[i].setTextColor(c);
            iconViews[i].setAlpha(i == selected ? 1f : 0.75f);
        }
    }
}
