package com.minis.music.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;

import com.minis.music.data.LrcParser;

import java.util.ArrayList;
import java.util.List;

/**
 * 歌词视图。
 *
 * 排版参考主流音乐 App 的歌词页：
 *  - 当前行字号最大（30sp），其余行略小，靠透明度区分远近（100/55/38/25/15%）
 *  - **长句自动换行，不截断** —— 截断会把一整句歌词砍掉一半，读不通
 *  - 行距很松（每行之间留 44dp 空白），换行后句与句之间才有呼吸感
 *  - 当前行固定在控件 42% 高度
 *
 * 逐字高亮：本地 LRC 只有行级时间轴，用「行内线性插值」近似 ——
 * 按 (当前时间 - 行起点)/(行终点 - 行起点) 推进裁剪位置，做出逐字点亮的效果。
 */
public class LyricsView extends View {

    public interface Cb {
        void onSeekTo(int ms);

        /** 双击：回到封面 */
        void onDoubleTap();

        /**
         * 单击。
         * @param row 命中的歌词行下标（-1 表示没点到任何行）
         * @param rowTimeMs 该行对应的时间，-1 表示无效
         */
        void onSingleTap(int row, int rowTimeMs);
    }

    private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    private final List<String> rows = new ArrayList<>();
    private final List<Integer> rowLine = new ArrayList<>();
    /** 每行的排版结果（缓存，避免每帧重算） */
    private final List<StaticLayout> layouts = new ArrayList<>();
    private final List<Integer> rowTops = new ArrayList<>();

    private LrcParser.Lrc lrc;
    private int curIndex = -1;
    /** 当前播放位置（毫秒），给逐字精确时间轴用 */
    private int curMs = 0;
    private float progress = 0f;
    private float scrollY = 0f;
    private float imgDensity;
    private Cb cb;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String emptyText = "暂无歌词";

    private int idleColor = 0x99FFFFFF;
    private int activeColor = 0xFFFFFFFF;

    // 排版参数（dp）
    // ---- 排版参数（对照 Apple Music 的实际观感反复调过）----
    /** 当前行字号。Apple Music 的当前行明显比上下文大一档，才有"聚焦"感 */
    private static final float CUR_SP = 30f;
    /** 相邻行。和当前行拉开 6sp，形成清晰层级 */
    private static final float OTHER_SP = 22f;
    /** 更远的行再收一档 */
    private static final float FAR_SP = 20f;
    /**
     * 句与句之间的空白。
     * 原来是 44dp —— 视觉上等于"每句话之间空一行"，非常松散。
     * Apple Music 的行距是紧凑的（约 0.5 行高），靠字号和透明度分层，不是靠留白。
     */
    private static final float GAP_DP = 24f;
    /** 左右边距 */
    private static final float PAD_DP = 24f;
    /** 当前行固定在控件高度的比例 */
    private static final float FOCUS_RATIO = 0.36f;
    /** 行内行距倍数（换行后的行间距） */
    private static final float LINE_SPACING_MULT = 1.18f;

    private int layoutWidth = 0;


    public LyricsView(Context c) {
        this(c, null);
    }

    /** XML 里的自定义 View 必须提供这个构造，否则 LayoutInflater 直接崩 */
    public LyricsView(Context c, android.util.AttributeSet a) {
        super(c, a);
        imgDensity = getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        setClickable(true);
    }

    public void setCb(Cb c) {
        cb = c;
    }

    public void setColors(int active, int idle) {
        activeColor = active;
        idleColor = idle;
        rebuildLayouts();
        invalidate();
    }

    public boolean hasLyrics() {
        return lrc != null && !lrc.isEmpty();
    }

    public void setLrc(LrcParser.Lrc l) {
        lrc = l;
        rows.clear();
        rowLine.clear();
        layouts.clear();
        rowTops.clear();
        curIndex = -1;
        scrollY = topAlignedScroll();
        progress = 0f;
        if (l != null && !l.isEmpty()) {
            for (int i = 0; i < l.lines.size(); i++) {
                String t = l.lines.get(i).text;
                if (t == null || t.trim().length() == 0) continue;   // 空行不占位
                rows.add(t);
                rowLine.add(i);
            }
        }
        rebuildLayouts();
        invalidate();
    }

    /**
     * 字号（px）。逐行连续递减，而不是"三级跳"。
     *
     * 三级跳（30/24/22）的问题是：所有非当前行看起来一样大，
     * 整块歌词像一段普通文本，没有"聚焦在某一行"的感觉。
     * 连续递减 + 透明度衰减，才有 Apple Music 那种纵向景深。
     */
    public static float textSizePx(int dist, float density) {
        int d = dist < 0 ? 0 : dist;
        float sp;
        if (d == 0) {
            sp = CUR_SP;
        } else if (d == 1) {
            sp = OTHER_SP;
        } else if (d == 2) {
            sp = (OTHER_SP + FAR_SP) / 2f;
        } else {
            sp = FAR_SP;
        }
        return sp * density;
    }

    /** 透明度：100 / 55 / 38 / 25 / 15% */
    public static int alphaForDist(int dist) {
        if (dist < 0) dist = 0;      // 负数按当前行处理
        // 衰减比"平均分布"更陡：当前行 100%，相邻直接掉到 52%，
        // 这样视觉重心明确落在当前行 —— 否则整块歌词看着像普通文本。
        switch (dist) {
            case 0: return 0xFF;     // 100%
            case 1: return 0x85;     // 52%
            case 2: return 0x55;     // 33%
            case 3: return 0x38;     // 22%
            default: return 0x1F;    // 12%
        }
    }

    private float textSizeFor(int dist) {
        if (dist <= 0) return CUR_SP * imgDensity;
        if (dist == 1) return OTHER_SP * imgDensity;
        return FAR_SP * imgDensity;
    }

    private int alphaFor(int dist) {
        return alphaForDist(dist);
    }

    /** 预排所有行（含自动换行），滚动时直接复用 */
    private void rebuildLayouts() {
        layouts.clear();
        rowTops.clear();
        if (rows.isEmpty() || layoutWidth <= 0) return;
        float pad = PAD_DP * imgDensity + getPaddingLeft() + getPaddingRight();
        int w = Math.max(1, (int) (layoutWidth - pad));
        float y = 0f;
        for (int i = 0; i < rows.size(); i++) {
            int dist = curIndex < 0 ? 9 : Math.abs(i - curIndex);
            TextPaint p = new TextPaint(paint);
            p.setTextSize(textSizeFor(dist));
            p.setColor(0xFFFFFFFF);
            p.setFakeBoldText(dist == 0);
            // Apple Music 的歌词使用紧凑字距；当前行加粗，上下文保持清晰但退后。
            p.setLetterSpacing(dist == 0 ? -0.012f : -0.004f);
            StaticLayout sl = StaticLayout.Builder
                    .obtain(rows.get(i), 0, rows.get(i).length(), p, w)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(0f, LINE_SPACING_MULT)
                    .setIncludePad(false)
                    .build();
            layouts.add(sl);
            rowTops.add((int) y);
            y += sl.getHeight() + GAP_DP * imgDensity;
        }
    }

    /**
     * padding 变了必须立即重算滚动位置。
     *
     * 否则会出现这种情况：底部控件隐藏后底部留白从 240dp 变成 16dp，
     * 但 scrollY 还是按旧可用高度算的 → 歌词整体偏上、下方空一大块。
     * 这类"参数变了但派生状态没更新"的 bug 很难从截图上看出根因。
     */
    @Override
    public void setPadding(int left, int top, int right, int bottom) {
        boolean changed = left != getPaddingLeft() || top != getPaddingTop()
                || right != getPaddingRight() || bottom != getPaddingBottom();
        super.setPadding(left, top, right, bottom);
        if (!changed) return;
        rebuildLayouts();
        // curIndex 可能是 -1（还没开始播），这时也要对齐到顶部
        scrollY = targetScroll();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        layoutWidth = w;
        rebuildLayouts();
        scrollY = targetScroll();
    }

    /** 由播放器每帧驱动 */
    public void setPosition(int ms) {
        if (lrc == null || lrc.isEmpty() || rows.isEmpty()) return;
        int lineIdx = lrc.indexAt(ms);

        // 把 lyric 行号映射成 rows 下标。
        //
        // ★ 必须取「<= lineIdx 的最后一个 row」，不能只做相等匹配。
        //   间奏和结尾常有「只有时间戳、没有文字」的空行（[02:15.00]），
        //   这类行在建 rows 时被跳过了，永远匹配不到 →
        //   idx 保持 -1 → targetScroll() 返回顶部位置 → 歌词一下弹回最上面。
        int[] lines = new int[rowLine.size()];
        for (int i = 0; i < lines.length; i++) lines[i] = rowLine.get(i);
        int idx = mapLineToRow(lineIdx, lines);

        // 进度按「匹配到的那个 row 自己的时间」算，
        // 这样间奏时最后一句是完整的（progress=1），而不是停在半截慢慢爬。
        float p = 0f;
        if (idx >= 0) {
            int ownLine = rowLine.get(idx);
            int start = lrc.lines.get(ownLine).timeMs;
            int end;
            if (ownLine + 1 < lrc.lines.size()) {
                end = lrc.lines.get(ownLine + 1).timeMs;
            } else {
                end = start + 4000;
            }
            // 间隔太长（间奏）就按 5 秒封顶，让这句正常唱完并保持全亮，
            // 而不是用整段间奏的时长把进度拖得极慢
            if (end - start > 5000) end = start + 5000;

            if (end > start) {
                p = (ms + lrc.offsetMs - start) / (float) (end - start);
                p = Math.max(0f, Math.min(1f, p));
            }
        }

        boolean changed = idx != curIndex;
        curIndex = idx;
        progress = p;
        curMs = ms;
        if (changed) {
            rebuildLayouts();       // 字号/加粗变了，要重排
            animateTo(targetScroll());
        }
        invalidate();
    }

    /** 歌词可用高度（扣掉上下 padding） */
    private int contentHeight() {
        return getHeight() - getPaddingTop() - getPaddingBottom();
    }

    /**
     * 计算滚动位置。
     *
     * 绘制时：行 i 的顶部 = (focus - scrollY) + rowTops[i]
     * 要让当前行居中在 focus 上：scrollY = rowTops[cur] + 行高/2
     *
     * 下限 = focus - paddingTop：这保证歌词顶部不会低于头部下沿。
     * 歌曲刚开始时（当前行是前几行），上方没有足够内容填充 42% 的那块空白，
     * 所以直接让第一行贴着头部下沿开始，而不是硬留一片空白。
     */
    private float targetScroll() {
        if (curIndex < 0 || curIndex >= rowTops.size()) return topAlignedScroll();
        float curH = curIndex < layouts.size()
                ? layouts.get(curIndex).getHeight() : textSizeFor(0);
        return scrollFor(rowTops.get(curIndex), curH, focusLine(), getPaddingTop());
    }

    /**
     * 滚动位置（纯函数，便于单测）。
     *
     * 行 i 在画布上的顶部 = (focus - scrollY) + rowTops[i]
     * 要让当前行居中在 focus：scrollY = rowTops[cur] + 行高/2
     *
     * 下限 focus - paddingTop 保证内容顶部不会低于头部下沿 ——
     * 歌曲刚开始时上方内容不够，就让第一行贴着头部开始，不要硬留空白。
     */
    public static float scrollFor(float rowTop, float rowHeight,
                                  float focus, float paddingTop) {
        float want = rowTop + rowHeight / 2f;
        float min = focus - paddingTop;
        return Math.max(min, want);
    }

    /** 当前行应当所在的高度（画布坐标） */
    private float focusLine() {
        return getPaddingTop() + contentHeight() * FOCUS_RATIO;
    }

    /**
     * 「内容顶部对齐头部下沿」时的滚动位置。
     *
     * 绘制时行 i 顶部 = (focus - scrollY) + rowTops[i]
     * 要让第 0 行顶部落在 paddingTop：focus - scrollY = paddingTop
     *   → scrollY = focus - paddingTop
     *
     * 之前这里返回的是 focusLine() 本身（把 scrollY 当成了画布坐标），
     * 结果第 0 行画在 focus 处 —— 屏幕 42% 的位置，上方空一大片。
     */
    private float topAlignedScroll() {
        return topAlignedFor(focusLine(), getPaddingTop());
    }

    /** 内容顶部对齐时的滚动位置（纯函数，便于单测） */
    public static float topAlignedFor(float focus, float paddingTop) {
        return Math.max(0f, focus - paddingTop);
    }

    private float animFrom, animTo;
    private long animStart;

    private void animateTo(float target) {
        animFrom = scrollY;
        animTo = target;
        animStart = System.currentTimeMillis();
        main.removeCallbacks(animStep);
        main.post(animStep);
    }

    private final Runnable animStep = new Runnable() {
        @Override
        public void run() {
            float t = Math.min(1f, (System.currentTimeMillis() - animStart) / 430f);
            float e = 1f - (1f - t) * (1f - t) * (1f - t);
            scrollY = animFrom + (animTo - animFrom) * e;
            invalidate();
            if (t < 1f) postOnAnimation(this);
        }
    };

    public void stop() {
        main.removeCallbacks(animStep);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;

        if (rows.isEmpty() || layouts.isEmpty()) {
            paint.setTextSize(16f * imgDensity);
            paint.setColor(0x55FFFFFF);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(emptyText, w / 2f, focusLine(), paint);
            paint.setTextAlign(Paint.Align.LEFT);
            return;
        }

        // ★ 关键：padding 只挪绘制起点，不会裁剪。
        // 不显式裁剪的话，滚动到上方的歌词会画到头部（封面/歌名）上面，
        // 看起来像穿透了一样。
        canvas.save();
        canvas.clipRect(getPaddingLeft(), getPaddingTop(),
                w - getPaddingRight(), h - getPaddingBottom());


        float pad = PAD_DP * imgDensity;
        float focus = focusLine();
        float topOffset = focus - scrollY;

        for (int i = 0; i < layouts.size(); i++) {
            float top = topOffset + rowTops.get(i);
            StaticLayout sl = layouts.get(i);
            if (top > h || top + sl.getHeight() < 0) continue;

            int dist = curIndex < 0 ? 9 : Math.abs(i - curIndex);
            int alpha = alphaFor(dist);

            // 边缘渐隐：越靠近上下边界越淡，避免被硬边裁断。
            // 比 saveLayer + DST_IN 那套简单得多，效果一样。
            float rowCenter = top + sl.getHeight() / 2f;
            float fadeH = 104f * imgDensity;
            float edge = 1f;
            if (rowCenter < getPaddingTop() + fadeH) {
                edge = (rowCenter - getPaddingTop()) / fadeH;
            } else if (rowCenter > h - getPaddingBottom() - fadeH) {
                edge = (h - getPaddingBottom() - rowCenter) / fadeH;
            }
            edge = Math.max(0f, Math.min(1f, edge));
            // 平滑一下，避免线性衰减看着生硬
            edge = edge * edge * (3f - 2f * edge);
            alpha = (int) (alpha * (0.15f + 0.85f * edge));

            canvas.save();
            canvas.translate(PAD_DP * imgDensity + getPaddingLeft(), top);

            TextPaint p = (TextPaint) sl.getPaint();
            p.setAlpha(alpha);
            p.setColor(dist == 0 ? activeColor : idleColor);

            if (dist == 0 && progress > 0.001f) {
                // 未唱部分：暗一点
                p.setColor(idleColor);
                // Apple Music 的未唱部分明显暗于已唱部分，逐字推进才看得出来。
                p.setAlpha(0x66);
                sl.draw(canvas);

                // 已唱部分：按**字符数**推进，逐行裁剪。
                //
                // 不能按「最大行宽 × 进度」裁 —— 那样第一行满了、
                // 第二行还没亮完进度就到头了，看起来像卡住。
                // 也不能用整块 clipRect，那会在第二行整行显示。
                // 优先用 Enhanced LRC 的逐字时间轴（精确）；
                // 没有就退回行内线性插值（近似）。
                float lit = progress;
                if (rowLine.size() > i) {
                    int lineIdx = rowLine.get(i);
                    if (lineIdx >= 0 && lineIdx < lrc.lines.size()) {
                        float exact = lrc.lines.get(lineIdx).progressAt(curMs);
                        if (exact >= 0f) lit = exact;
                    }
                }
                drawLitPortion(canvas, sl, rows.get(i), lit);
            } else {
                sl.draw(canvas);
            }
            canvas.restore();
        }

        canvas.restore();      // 结束裁剪区域
    }

    /**
     * 把 LRC 行号映射成「rows 里的下标」。
     *
     * rows 跳过了空行（间奏、结尾那种只有时间戳没有文字的行），
     * 所以不能做精确匹配 —— 必须取「<= lineIdx 的最后一个」。
     * 否则当前行正好是空行时映射失败，界面会跳回顶部。
     *
     * @param lineIdx LRC 里的行号，-1 表示还没到第一行
     * @param rowLines 每个 row 对应的 LRC 行号（递增）
     * @return rows 下标，-1 表示还没开始
     */
    public static int mapLineToRow(int lineIdx, int[] rowLines) {
        if (lineIdx < 0 || rowLines == null || rowLines.length == 0) return -1;
        int idx = -1;
        for (int i = 0; i < rowLines.length; i++) {
            if (rowLines[i] <= lineIdx) idx = i;
            else break;
        }
        return idx;
    }

    /**
     * 按总字符数把 progress 分配到每一行，返回每行应该点亮的字符数。
     * 纯计算，便于单测（多行逐字高亮算错过一次）。
     */
    public static int[] litCharsPerLine(int[] lineLens, float progress) {
        if (lineLens == null || lineLens.length == 0) return new int[0];
        int total = 0;
        for (int n : lineLens) total += Math.max(0, n);
        int[] out = new int[lineLens.length];
        if (total == 0) return out;

        float p = Math.max(0f, Math.min(1f, progress));
        int litChars = Math.round(total * p);
        int consumed = 0;
        for (int i = 0; i < lineLens.length && consumed < litChars; i++) {
            int want = Math.min(Math.max(0, lineLens[i]), litChars - consumed);
            out[i] = want;
            consumed += want;
        }
        return out;
    }

    /**
     * 把当前行按 progress 点亮前一部分字符（高亮色）。
     * 多行时按总字符数均摊，每行单独裁剪。
     */
    private void drawLitPortion(Canvas canvas, StaticLayout sl, String text,
                                float progress) {
        int lines = sl.getLineCount();
        if (lines <= 0) return;

        // 统计有效字符（跳过行尾换行符和空白）
        int total = 0;
        int[] lens = new int[lines];
        for (int i = 0; i < lines; i++) {
            int start = sl.getLineStart(i), end = sl.getLineEnd(i);
            int n = 0;
            for (int k = start; k < end && k < text.length(); k++) {
                char ch = text.charAt(k);
                if (ch != '\n' && ch != '\r' && !Character.isWhitespace(ch)) n++;
            }
            lens[i] = n;
            total += n;
        }
        if (total == 0) return;

        int[] wantPerLine = litCharsPerLine(lens, progress);

        TextPaint p = (TextPaint) sl.getPaint();
        p.setColor(activeColor);
        p.setAlpha(0xFF);

        for (int i = 0; i < lines; i++) {
            int want = wantPerLine[i];
            if (want <= 0) continue;
            int start = sl.getLineStart(i), end = sl.getLineEnd(i);

            // 逐个字符累加宽度，直到点亮的字数够了
            float w = 0f;
            int counted = 0;
            for (int k = start; k < end && k < text.length(); k++) {
                char ch = text.charAt(k);
                boolean meaningful = (ch != '\n' && ch != '\r'
                        && !Character.isWhitespace(ch));
                w += p.measureText(text, k, k + 1);
                if (meaningful) {
                    counted++;
                    if (counted >= want) break;
                }
            }

            canvas.save();
            canvas.clipRect(0, sl.getLineTop(i), w, sl.getLineBottom(i));
            sl.draw(canvas);
            canvas.restore();
        }
    }

    private long lastTapTime = 0;
    private float downY;
    private float downX;

    /** 单击：跳转到该行；双击：回封面。另外给宿主一次「唤出控件」的机会 */
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downY = e.getY();
            downX = e.getX();
            return true;
        }
        if (action != MotionEvent.ACTION_UP) return false;

        // 滑动（滚动歌词）不算点击
        if (Math.abs(e.getY() - downY) > 24 * imgDensity) return false;

        long now = System.currentTimeMillis();
        if (now - lastTapTime < 300) {
            lastTapTime = 0;
            if (cb != null) cb.onDoubleTap();
            return true;
        }
        lastTapTime = now;

        if (cb != null) {
            int row = lineAtY(e.getY());
            cb.onSingleTap(row, row < 0 ? -1 : timeOfRow(row));
        }
        return true;
    }

    /** 把触点换算成歌词行下标，供宿主决定是否 seek */
    public int lineAtY(float y) {
        if (rowTops.isEmpty()) return -1;
        float focus = focusLine();
        float topOffset = focus - scrollY;
        for (int i = 0; i < layouts.size(); i++) {
            float top = topOffset + rowTops.get(i);
            float bottom = top + layouts.get(i).getHeight();
            if (y >= top - GAP_DP * imgDensity / 2f && y < bottom + GAP_DP * imgDensity / 2f) {
                return i;
            }
        }
        return -1;
    }

    /** 取第 i 行对应的时间（毫秒） */
    public int timeOfRow(int i) {
        if (i < 0 || i >= rowLine.size() || lrc == null) return -1;
        int lineIdx = rowLine.get(i);
        if (lineIdx < 0 || lineIdx >= lrc.lines.size()) return -1;
        return Math.max(0, lrc.lines.get(lineIdx).timeMs - lrc.offsetMs);
    }
}
