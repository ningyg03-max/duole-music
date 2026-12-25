package com.minis.music.ui;

import android.app.Activity;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.minis.music.R;
import com.minis.music.data.Analytics;
import com.minis.music.data.Track;

import java.util.List;

/**
 * 听歌习惯分析页的界面构建。
 *
 * 单独一个类而不是塞进 MainActivity（那里已经 3000 行了）：
 * 这页内容全是"按数据动态生成"的，和播放逻辑没有半点耦合，
 * 分开之后改起来不用碰主界面。
 *
 * 所有图表都用最朴素的 View 拼（条 + 色块），不引入图表库 ——
 * 就这几根柱子，为它多打 300KB 进去不值得。
 */
public final class AnalyticsPage {

    /** 宿主提供的能力：播放、长按菜单 */
    public interface Host {
        void playTrack(Track t);

        void longPressTrack(Track t);
    }

    private AnalyticsPage() {}

    // ------------------------------------------------------------ 入口

    public static void render(Activity a, LinearLayout body, Analytics.Report r, Host host) {
        if (body == null) return;
        body.removeAllViews();

        if (!r.enoughData()) {
            emptyState(a, body);
            return;
        }

        overview(a, body, r);
        hourHeatmap(a, body, r);
        // 已按用户要求移除四块：星期分布、常听艺人、常听专辑、年代偏好。
        // 用户觉得这几个指标"看着没用" —— 保留时段热力图（一天里什么时候听）
        // 和下面三个真正能指导行动的区块（总被切掉 / 从没听过 / 单曲循环）。
        skippedSection(a, body, r);
        neverPlayedSection(a, body, r, host);
        repeatSection(a, body, r, host);

        footer(a, body, r);
    }

    // ------------------------------------------------------------ 空状态

    private static void emptyState(Activity a, LinearLayout body) {
        LinearLayout card = card(a);
        TextView t1 = text(a, "还没有足够的听歌记录", 16, R.color.text_primary);
        t1.setTypeface(null, Typeface.BOLD);
        card.addView(t1);

        TextView t2 = text(a,
                "一首歌播满 30 秒算一次收听。多听几天，这里会逐渐显示出：\n\n"
                        + "· 你一天里哪个时段最常听歌\n"
                        + "· 最常听的艺人和专辑\n"
                        + "· 哪些歌你总是听一半就切掉\n"
                        + "· 买了却从来没听过的是哪几首\n\n"
                        + "⚠ 统计从安装了这一版之后才开始记录。之前的播放只留下"
                        + "「次数」和「最后时间」，没有逐次记录，所以还原不出时段分布 —— "
                        + "这些历史数据不会假装存在。",
                13, R.color.text_secondary);
        t2.setPadding(0, dp(a, 8), 0, 0);
        t2.setLineSpacing(dp(a, 3), 1f);
        card.addView(t2);
        body.addView(card);
    }

    // ------------------------------------------------------------ 概览

    private static void overview(Activity a, LinearLayout body, Analytics.Report r) {
        LinearLayout card = card(a);

        // 三个大数字横排
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);

        row.addView(bigStat(a, String.valueOf(r.totalPlays), "次播放"));
        row.addView(bigStat(a, Analytics.humanDuration(r.totalListenedMs), "累计收听"));
        row.addView(bigStat(a, r.streakDays > 0 ? String.valueOf(r.streakDays) : "—", "连续天数"));

        card.addView(row);

        if (r.activeDays > 0) {
            TextView sub = text(a, "这段时间有 " + r.activeDays + " 天在听歌", 12, R.color.text_tertiary);
            sub.setPadding(0, dp(a, 10), 0, 0);
            card.addView(sub);
        }

        // 一句人话总结
        String insight = insightLine(r);
        if (insight.length() > 0) {
            TextView t = text(a, insight, 13, R.color.text_secondary);
            t.setPadding(0, dp(a, 6), 0, 0);
            t.setLineSpacing(dp(a, 2), 1f);
            card.addView(t);
        }

        body.addView(card);
    }

    /** 把数据翻译成一句人话 */
    static String insightLine(Analytics.Report r) {
        int h = r.peakHour();
        if (h < 0) return "";
        String timeWord;
        if (h >= 0 && h < 6) timeWord = "凌晨 " + h + " 点";
        else if (h < 9) timeWord = "早上 " + h + " 点";
        else if (h < 12) timeWord = "上午 " + h + " 点";
        else if (h < 14) timeWord = "中午 " + formatHour(h);
        else if (h < 18) timeWord = "下午 " + formatHour(h);
        else if (h < 23) timeWord = "晚上 " + formatHour(h);
        else timeWord = "深夜 " + formatHour(h);

        StringBuilder sb = new StringBuilder("你最常在");
        sb.append(timeWord).append("听歌");

        if (r.avgListenSeconds() > 0) {
            sb.append("。平均每首听 ").append(r.avgListenSeconds()).append(" 秒");
        }
        sb.append("。");
        return sb.toString();
    }

    /** 21 点这种写法；把 24 小时制转成 12 小时制更顺口 */
    static String formatHour(int h24) {
        int h = h24 % 12;
        if (h == 0) h = 12;
        return String.valueOf(h);
    }

    private static LinearLayout bigStat(Activity a, String value, String label) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        col.setLayoutParams(lp);

        TextView v = text(a, value, 20, R.color.accent);
        v.setTypeface(null, Typeface.BOLD);
        col.addView(v);

        TextView l = text(a, label, 11, R.color.text_tertiary);
        l.setPadding(0, dp(a, 2), 0, 0);
        col.addView(l);
        return col;
    }

    // ------------------------------------------------------------ 热力图

    private static void hourHeatmap(Activity a, LinearLayout body, Analytics.Report r) {
        LinearLayout card = card(a);
        card.addView(sectionTitle(a, "一天里什么时候听"));

        int max = maxOf(r.hours);
        if (max <= 0) {
            card.addView(hint(a, "这段时间还没有记录"));
            body.addView(card);
            return;
        }

        // 24 根柱子，高度按占比
        final int BAR_MAX = dp(a, 64);
        final int BAR_MIN = dp(a, 3);
        LinearLayout bars = new LinearLayout(a);
        bars.setOrientation(LinearLayout.HORIZONTAL);
        bars.setGravity(Gravity.BOTTOM);
        bars.setPadding(0, dp(a, 10), 0, 0);

        for (int i = 0; i < 24; i++) {
            View bar = new View(a);
            int h = r.hours[i] <= 0 ? BAR_MIN
                    : BAR_MIN + Math.round((BAR_MAX - BAR_MIN) * r.hours[i] / (float) max);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, h, 1f);
            lp.setMargins(dp(a, 1), 0, dp(a, 1), 0);
            bar.setLayoutParams(lp);
            // 密度越高越不透明，用 accent 的透明度表达
            int alpha = r.hours[i] <= 0 ? 40 : 90 + Math.round(165 * r.hours[i] / (float) max);
            bar.setBackgroundColor(withAlpha(a.getColor(R.color.accent), alpha));
            bars.addView(bar);
        }
        card.addView(bars);

        // 时间刻度：只标 0/6/12/18
        LinearLayout axis = new LinearLayout(a);
        axis.setOrientation(LinearLayout.HORIZONTAL);
        axis.setPadding(0, dp(a, 4), 0, 0);
        for (int i = 0; i < 4; i++) {
            TextView t = text(a, String.valueOf(i * 6), 10, R.color.text_tertiary);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            t.setLayoutParams(lp);
            if (i == 0) t.setGravity(Gravity.START);
            else if (i == 3) t.setGravity(Gravity.END);
            else t.setGravity(Gravity.CENTER);
            axis.addView(t);
        }
        card.addView(axis);

        int peak = r.peakHour();
        if (peak >= 0) {
            card.addView(hint(a, "最活跃：" + peak + ":00 前后 · 共 " + r.hours[peak] + " 次"));
        }
        body.addView(card);
    }

    // ------------------------------------------------------------ 排行

    // ------------------------------------------------------------ 总被切掉

    private static void skippedSection(Activity a, LinearLayout body, Analytics.Report r) {
        if (r.oftenSkipped.isEmpty()) return;

        LinearLayout card = card(a);
        card.addView(sectionTitle(a, "总是被切掉的歌"));
        card.addView(hint(a, "听了几次，但每次都只听到一小半就跳过"));

        int shown = 0;
        for (final Analytics.SkipItem it : r.oftenSkipped) {
            if (shown >= 5) break;
            shown++;

            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(a, 6), 0, dp(a, 6));
            row.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout col = new LinearLayout(a);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            col.setLayoutParams(clp);

            TextView name = text(a, it.track.displayTitle(), 13, R.color.text_primary);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(name);

            TextView sub = text(a, it.track.displayArtist() + " · 听了 " + it.plays + " 次",
                    11, R.color.text_tertiary);
            sub.setSingleLine(true);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(sub);
            row.addView(col);

            TextView pct = text(a, it.avgPercent + "%", 12, R.color.text_secondary);
            row.addView(pct);

            card.addView(row);
        }
        body.addView(card);
    }

    // ------------------------------------------------------------ 从没听过

    private static void neverPlayedSection(Activity a, LinearLayout body,
                                           Analytics.Report r, final Host host) {
        if (r.neverPlayed.isEmpty()) return;

        LinearLayout card = card(a);
        card.addView(sectionTitle(a, "从没听过的歌"));
        card.addView(hint(a, "曲库里有 " + r.neverPlayed.size()
                + " 首这段时间一次都没播过，点一下直接听"));

        int shown = 0;
        for (final Track t : r.neverPlayed) {
            if (shown >= 6) break;
            shown++;

            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(a, 7), 0, dp(a, 7));

            TextView name = text(a, t.displayTitle(), 13, R.color.text_primary);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(name);

            TextView sub = text(a, t.displayArtist(), 11, R.color.text_tertiary);
            sub.setSingleLine(true);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(sub);

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (host != null) host.playTrack(t);
                }
            });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    if (host != null) host.longPressTrack(t);
                    return true;
                }
            });
            card.addView(row);
        }

        if (r.neverPlayed.size() > shown) {
            card.addView(hint(a, "还有 " + (r.neverPlayed.size() - shown) + " 首没列出来"));
        }
        body.addView(card);
    }

    // ------------------------------------------------------------ 单曲循环

    private static void repeatSection(Activity a, LinearLayout body,
                                      Analytics.Report r, final Host host) {
        if (r.repeats.isEmpty()) return;

        LinearLayout card = card(a);
        card.addView(sectionTitle(a, "反复单曲循环"));
        card.addView(hint(a, "同一天里连着听好几遍的那些"));

        for (final Analytics.RepeatItem it : r.repeats) {
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(a, 6), 0, dp(a, 6));

            LinearLayout col = new LinearLayout(a);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            col.setLayoutParams(clp);

            TextView name = text(a, it.track.displayTitle(), 13, R.color.text_primary);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(name);

            TextView sub = text(a, it.track.displayArtist() + " · 有 " + it.days
                    + " 天在重复听", 11, R.color.text_tertiary);
            sub.setSingleLine(true);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(sub);
            row.addView(col);

            TextView badge = text(a, "×" + it.maxPerDay, 12, R.color.accent);
            row.addView(badge);

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (host != null) host.playTrack(it.track);
                }
            });
            card.addView(row);
        }
        body.addView(card);
    }

    private static void footer(Activity a, LinearLayout body, Analytics.Report r) {
        TextView t = text(a,
                "统计只存在这台设备上，不会上传。记录最近 3000 次收听（约一年）。",
                11, R.color.text_tertiary);
        t.setPadding(0, dp(a, 16), 0, 0);
        t.setLineSpacing(dp(a, 2), 1f);
        body.addView(t);
    }

    // ------------------------------------------------------------ 小工具

    private static LinearLayout card(Activity a) {
        LinearLayout v = new LinearLayout(a);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setBackgroundResource(R.drawable.bg_card);
        int p = dp(a, 14);
        v.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(a, 10);
        v.setLayoutParams(lp);
        return v;
    }

    private static TextView sectionTitle(Activity a, String s) {
        TextView t = text(a, s, 14, R.color.text_primary);
        t.setTypeface(null, Typeface.BOLD);
        return t;
    }

    private static TextView hint(Activity a, String s) {
        TextView t = text(a, s, 11, R.color.text_tertiary);
        t.setPadding(0, dp(a, 6), 0, 0);
        t.setLineSpacing(dp(a, 2), 1f);
        return t;
    }

    private static TextView text(Activity a, String s, int sp, int colorRes) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(a.getColor(colorRes));
        return t;
    }

    private static int dp(Activity a, int v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }

    private static int maxOf(int[] arr) {
        int m = 0;
        for (int v : arr) if (v > m) m = v;
        return m;
    }

    /** 给颜色套一个透明度（0..255） */
    private static int withAlpha(int color, int alpha) {
        int al = Math.max(0, Math.min(255, alpha));
        return (color & 0x00FFFFFF) | (al << 24);
    }
}
