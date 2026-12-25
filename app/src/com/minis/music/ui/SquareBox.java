package com.minis.music.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;

/**
 * 把封面锁成正方形的容器。
 *
 * 设计上的取舍（踩过两次坑之后定下来的）：
 *
 * 错误做法 1：用 `layout_weight` + `post { 量尺寸 }`
 *   → 依赖"布局完成"的时序，旋转 / 切歌词模式会漏掉。
 *
 * 错误做法 2：自定义 onMeasure 里 setMeasuredDimension 撑成正方形
 *   → 和父 LinearLayout 的 weight 分配打架：weight 按剩余空间分，
 *     正方形又要求"边长 = min(宽, 高)"，结果容器把下面的控件挤出屏幕。
 *
 * 正确做法：**父容器照常按 weight 分空间，我只把子 View 约束成正方形并居中**。
 *   容器本身占满父给的高度（这是 weight 的本意），但封面 View 自己是
 *   min(宽, 高) 的正方形 —— 视觉上封面不大不小、上下留白均匀，
 *   同时完全不影响其它控件的布局。
 */
public class SquareBox extends FrameLayout {

    public SquareBox(Context c) {
        super(c);
    }

    public SquareBox(Context c, AttributeSet a) {
        super(c, a);
    }

    /** 上次记录过的测量结果，只在变化时打日志（onMeasure 每帧都调） */
    private int lastLoggedW = -1, lastLoggedH = -1;

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int wMode = MeasureSpec.getMode(widthSpec);
        int hMode = MeasureSpec.getMode(heightSpec);
        int wSize = MeasureSpec.getSize(widthSpec);
        int hSize = MeasureSpec.getSize(heightSpec);

        int padH = getPaddingLeft() + getPaddingRight();
        int padV = getPaddingTop() + getPaddingBottom();
        int availW = (wMode == MeasureSpec.UNSPECIFIED ? hSize : wSize) - padH;
        int availH = (hMode == MeasureSpec.UNSPECIFIED ? wSize : hSize) - padV;
        if (availW <= 0) availW = Math.max(1, wSize - padH);
        if (availH <= 0) availH = Math.max(1, hSize - padV);

        int side = Math.min(availW, availH);
        if (side <= 0) side = 1;

        int childCount = getChildCount();
        for (int i = 0; i < childCount; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            child.measure(
                    MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY));
        }

        // 容器自身按正方形收缩（不留空白），多余空间交给外层的 spacer 吸收。
        // 之前让容器吃满 weight 分到的全部高度，导致封面下方白出一大块
        // （歌名被推得离封面很远），这是"间距不协调"的真正来源。
        int totalW = (wMode == MeasureSpec.UNSPECIFIED ? side + padH : wSize);
        int totalH = (hMode == MeasureSpec.UNSPECIFIED ? side + padV : side + padV);
        if (hMode != MeasureSpec.UNSPECIFIED && totalH > hSize) totalH = hSize;
        // 只在尺寸**变化**时记日志。
        // onMeasure 每帧都可能被调用，每次都写盘会把存储拖垮
        // （扫描曲库时就变成了 UI 卡死的直接原因）。
        if (totalW != lastLoggedW || totalH != lastLoggedH) {
            lastLoggedW = totalW;
            lastLoggedH = totalH;
            com.minis.music.util.CrashLog.log("SquareBox",
                    "avail " + availW + "x" + availH + " → side " + side
                            + " total " + totalW + "x" + totalH);
        }
        setMeasuredDimension(totalW, totalH);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int padH = getPaddingLeft() + getPaddingRight();
        int padV = getPaddingTop() + getPaddingBottom();
        int availW = (r - l) - padH;
        int availH = (b - t) - padV;
        int side = Math.min(availW, availH);
        if (side <= 0) return;

        int left = getPaddingLeft() + (availW - side) / 2;
        int top = getPaddingTop() + (availH - side) / 2;

        int childCount = getChildCount();
        for (int i = 0; i < childCount; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            child.layout(left, top, left + side, top + side);
        }
    }
}
