package com.minis.music.data;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 听歌习惯统计。
 *
 * 全部在本地算，不联网、不调 AI —— 这里是"照镜子"，不是"让模型夸你"。
 *
 * 全是纯函数：输入（事件流、曲库、时间范围、当前时间）→ 输出报表。
 * 不碰 Android、不读文件，所以能在 JVM 单测里跑各种边界情况。
 */
public final class Analytics {

    private Analytics() {}

    /** 时间范围 */
    public static final int RANGE_WEEK = 0;
    public static final int RANGE_MONTH = 1;
    public static final int RANGE_ALL = 2;

    /** 一次播放至少听多久才算"真的听了"（和 PlayerService 的阈值一致） */
    public static final long COUNT_THRESHOLD_MS = 30_000L;

    /** 听完率低于这个就算"总被切掉" */
    public static final float SKIP_THRESHOLD = 0.35f;

    // ------------------------------------------------------------ 时间工具

    /** 本地小时 0..23 */
    public static int hourOf(long ms) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms);
        return c.get(Calendar.HOUR_OF_DAY);
    }

    /** 星期：1=周一 … 7=周日 */
    public static int weekdayOf(long ms) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms);
        // Calendar: 1=周日 2=周一 … 7=周六 → 转成 1=周一 … 7=周日
        return ((c.get(Calendar.DAY_OF_WEEK) + 5) % 7) + 1;
    }

    /** 本地日期键 yyyyMMdd，用来按天分组 */
    public static int dayKey(long ms) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms);
        return c.get(Calendar.YEAR) * 10000
                + (c.get(Calendar.MONTH) + 1) * 100
                + c.get(Calendar.DAY_OF_MONTH);
    }

    /** 时间范围的起点；RANGE_ALL 返回 0 */
    public static long rangeStart(int range, long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        if (range == RANGE_WEEK) {
            // 本周一 00:00
            int wd = weekdayOf(now);            // 1=周一
            c.add(Calendar.DAY_OF_MONTH, -(wd - 1));
            zeroTime(c);
            return c.getTimeInMillis();
        }
        if (range == RANGE_MONTH) {
            c.set(Calendar.DAY_OF_MONTH, 1);
            zeroTime(c);
            return c.getTimeInMillis();
        }
        return 0;
    }

    private static void zeroTime(Calendar c) {
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
    }

    // ------------------------------------------------------------ 报表结构

    /** 排行条目 */
    public static final class RankItem {
        public String name = "";
        public int count;
        public int percent;      // 0..100，相对第一名（不是相对总数）

        public RankItem(String name, int count) {
            this.name = name;
            this.count = count;
        }
    }

    /** 「总被切掉」的条目 */
    public static final class SkipItem {
        public Track track;
        public int plays;
        public int avgPercent;   // 平均听完率 0..100

        public SkipItem(Track t, int plays, int avgPercent) {
            this.track = t;
            this.plays = plays;
            this.avgPercent = avgPercent;
        }
    }

    /** 单曲循环条目 */
    public static final class RepeatItem {
        public Track track;
        public int days;         // 有几天在单日内重复听这首
        public int maxPerDay;

        public RepeatItem(Track t, int days, int maxPerDay) {
            this.track = t;
            this.days = days;
            this.maxPerDay = maxPerDay;
        }
    }

    /** 完整报表 */
    public static final class Report {
        public int range = RANGE_ALL;
        public long startMs;
        public long endMs;

        public int totalPlays;
        public long totalListenedMs;
        public int activeDays;
        public int streakDays;

        /** 24 格：每个小时播放了几次 */
        public final int[] hours = new int[24];
        /** 7 格：1=周一 在下标 0 */
        public final int[] weekdays = new int[7];

        public final List<RankItem> topArtists = new ArrayList<>();
        public final List<RankItem> topAlbums = new ArrayList<>();
        public final List<RankItem> decades = new ArrayList<>();
        public final List<SkipItem> oftenSkipped = new ArrayList<>();
        public final List<RepeatItem> repeats = new ArrayList<>();

        /** 曲库里有、这段时间一次没听过的歌 */
        public final List<Track> neverPlayed = new ArrayList<>();
        public int librarySize;

        /** 数据够不够做分析（太少时界面显示引导文案） */
        public boolean enoughData() {
            return totalPlays >= 3 && activeDays >= 1;
        }

        /** 最活跃的小时；没有数据返回 -1 */
        public int peakHour() {
            int best = -1, max = 0;
            for (int i = 0; i < 24; i++) {
                if (hours[i] > max) {
                    max = hours[i];
                    best = i;
                }
            }
            return best;
        }

        /** 最活跃的星期 1..7；没有数据返回 -1 */
        public int peakWeekday() {
            int best = -1, max = 0;
            for (int i = 0; i < 7; i++) {
                if (weekdays[i] > max) {
                    max = weekdays[i];
                    best = i + 1;
                }
            }
            return best;
        }

        /** 平均每首听多久（秒） */
        public int avgListenSeconds() {
            if (totalPlays <= 0) return 0;
            return (int) (totalListenedMs / totalPlays / 1000);
        }
    }

    // ------------------------------------------------------------ 主计算

    /**
     * 生成报表。
     *
     * @param events 全部事件（会按 range 过滤）
     * @param tracks 曲库（用于补元信息和找「从没听过」）
     * @param range  RANGE_WEEK / RANGE_MONTH / RANGE_ALL
     * @param now    当前时间戳（传进来而不是内部取，才能测）
     */
    public static Report build(List<ListenLog.Event> events, List<Track> tracks,
                               int range, long now) {
        Report r = new Report();
        r.range = range;
        r.endMs = now;
        r.startMs = rangeStart(range, now);
        if (tracks != null) r.librarySize = tracks.size();

        // 路径 → 曲目（事件里只有路径）
        Map<String, Track> byPath = new HashMap<>();
        if (tracks != null) {
            for (Track t : tracks) byPath.put(t.path, t);
        }

        List<ListenLog.Event> inRange = new ArrayList<>();
        if (events != null) {
            for (ListenLog.Event e : events) {
                if (e == null || e.time <= 0) continue;
                if (range != RANGE_ALL && e.time < r.startMs) continue;
                inRange.add(e);
            }
        }

        r.totalPlays = inRange.size();
        Set<Integer> days = new HashSet<>();
        Map<String, Integer> artistCount = new HashMap<>();
        Map<String, Integer> albumCount = new HashMap<>();
        Map<Integer, Integer> decadeCount = new HashMap<>();
        // 路径 → [总听完率累加, 次数]
        Map<String, float[]> completionAcc = new HashMap<>();
        // 路径 → 日期 → 当天次数
        Map<String, Map<Integer, Integer>> perDay = new HashMap<>();
        Set<String> playedPaths = new HashSet<>();

        for (ListenLog.Event e : inRange) {
            r.totalListenedMs += Math.max(0, e.listenedMs);

            int h = hourOf(e.time);
            if (h >= 0 && h < 24) r.hours[h]++;

            int wd = weekdayOf(e.time);
            if (wd >= 1 && wd <= 7) r.weekdays[wd - 1]++;

            int dk = dayKey(e.time);
            days.add(dk);
            playedPaths.add(e.path);

            Track t = byPath.get(e.path);
            if (t != null) {
                String ar = t.displayArtist();
                if (ar != null && ar.length() > 0) {
                    Integer c = artistCount.get(ar);
                    artistCount.put(ar, c == null ? 1 : c + 1);
                }
                String al = t.displayAlbum();
                if (al != null && al.length() > 0 && !"未知专辑".equals(al)) {
                    Integer c = albumCount.get(al);
                    albumCount.put(al, c == null ? 1 : c + 1);
                }
                if (t.year > 0) {
                    int dec = (t.year / 10) * 10;
                    Integer c = decadeCount.get(dec);
                    decadeCount.put(dec, c == null ? 1 : c + 1);
                }
            }

            // 听完率累加（只有知道总长时才算）
            if (e.durationMs > 0) {
                float ratio = e.completion();
                float[] acc = completionAcc.get(e.path);
                if (acc == null) acc = new float[]{0f, 0f};
                acc[0] += ratio;
                acc[1] += 1f;
                completionAcc.put(e.path, acc);
            }

            // 单日重复听
            Map<Integer, Integer> dayMap = perDay.get(e.path);
            if (dayMap == null) {
                dayMap = new HashMap<>();
                perDay.put(e.path, dayMap);
            }
            Integer cnt = dayMap.get(dk);
            dayMap.put(dk, cnt == null ? 1 : cnt + 1);
        }

        r.activeDays = days.size();
        r.streakDays = computeStreak(days, now);

        // 排行
        r.topArtists.addAll(rank(artistCount, 6));
        r.topAlbums.addAll(rank(albumCount, 6));
        r.decades.addAll(rankDecades(decadeCount));

        // 总被切掉
        List<SkipItem> skips = new ArrayList<>();
        for (Map.Entry<String, float[]> en : completionAcc.entrySet()) {
            float[] acc = en.getValue();
            int plays = (int) acc[1];
            if (plays < 2) continue;                    // 听一次就切不算规律
            int avg = Math.round(acc[0] / acc[1] * 100);
            if (avg > SKIP_THRESHOLD * 100) continue;
            Track t = byPath.get(en.getKey());
            if (t == null) continue;                    // 文件已不在曲库
            skips.add(new SkipItem(t, plays, avg));
        }
        Collections.sort(skips, new Comparator<SkipItem>() {
            @Override
            public int compare(SkipItem a, SkipItem b) {
                if (a.plays != b.plays) return b.plays - a.plays;
                return a.avgPercent - b.avgPercent;
            }
        });
        r.oftenSkipped.addAll(skips);

        // 单曲循环
        List<RepeatItem> reps = new ArrayList<>();
        for (Map.Entry<String, Map<Integer, Integer>> en : perDay.entrySet()) {
            int dayCount = 0, maxPerDay = 0;
            for (Integer c : en.getValue().values()) {
                if (c >= 2) dayCount++;
                if (c > maxPerDay) maxPerDay = c;
            }
            if (dayCount < 1 || maxPerDay < 3) continue;   // 一天内听 3 遍以上才算循环
            Track t = byPath.get(en.getKey());
            if (t == null) continue;
            reps.add(new RepeatItem(t, dayCount, maxPerDay));
        }
        Collections.sort(reps, new Comparator<RepeatItem>() {
            @Override
            public int compare(RepeatItem a, RepeatItem b) {
                if (a.days != b.days) return b.days - a.days;
                return b.maxPerDay - a.maxPerDay;
            }
        });
        if (reps.size() > 5) reps = reps.subList(0, 5);
        r.repeats.addAll(reps);

        // 从没听过（只统计能对上曲库的）
        if (tracks != null) {
            for (Track t : tracks) {
                if (!playedPaths.contains(t.path)) r.neverPlayed.add(t);
            }
            // 太久没听过的排前面更有用：按上次播放时间，从未播过的优先
            Collections.sort(r.neverPlayed, new Comparator<Track>() {
                @Override
                public int compare(Track a, Track b) {
                    return Long.compare(a.lastPlayedAt, b.lastPlayedAt);
                }
            });
        }

        return r;
    }

    /**
     * 连续活跃天数。
     *
     * 从「最近一个活跃日」往前数，而不是从今天 ——
     * 今天还没听歌不该把连续记录清零，那太苛刻了。
     */
    static int computeStreak(Set<Integer> days, long now) {
        if (days == null || days.isEmpty()) return 0;
        int today = dayKey(now);
        // 找最近活跃日：今天或昨天，都没有就说明中断了
        int cursor;
        if (days.contains(today)) cursor = today;
        else {
            long y = now - 86_400_000L;
            int yesterday = dayKey(y);
            if (!days.contains(yesterday)) return 0;
            cursor = yesterday;
        }
        int streak = 0;
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        // 从 cursor 那天往前，按日递减
        long cursorMs = now;
        {
            // 如果 cursor 是昨天，先把基准挪到昨天
            if (cursor != today) cursorMs = now - 86_400_000L;
        }
        while (true) {
            int key = dayKey(cursorMs);
            if (!days.contains(key)) break;
            streak++;
            cursorMs -= 86_400_000L;
            if (streak > 4000) break;      // 防御
        }
        return streak;
    }

    private static List<RankItem> rank(Map<String, Integer> counts, int max) {
        List<RankItem> list = new ArrayList<>();
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            list.add(new RankItem(e.getKey(), e.getValue()));
        }
        Collections.sort(list, new Comparator<RankItem>() {
            @Override
            public int compare(RankItem a, RankItem b) {
                return b.count - a.count;
            }
        });
        if (list.size() > max) list = list.subList(0, max);
        int top = list.isEmpty() ? 0 : list.get(0).count;
        for (RankItem it : list) {
            it.percent = top <= 0 ? 0 : Math.round(it.count * 100f / top);
        }
        return list;
    }

    private static List<RankItem> rankDecades(Map<Integer, Integer> counts) {
        List<RankItem> list = new ArrayList<>();
        for (Map.Entry<Integer, Integer> e : counts.entrySet()) {
            list.add(new RankItem(e.getKey() + " 年代", e.getValue()));
        }
        Collections.sort(list, new Comparator<RankItem>() {
            @Override
            public int compare(RankItem a, RankItem b) {
                return b.count - a.count;
            }
        });
        int total = 0;
        for (RankItem it : list) total += it.count;
        for (RankItem it : list) {
            it.percent = total <= 0 ? 0 : Math.round(it.count * 100f / total);
        }
        return list;
    }

    /** 累计听歌时长（全部历史），给概览用 */
    public static long totalListenedAll(List<ListenLog.Event> events) {
        long sum = 0;
        if (events != null) {
            for (ListenLog.Event e : events) {
                if (e.listenedMs > 0) sum += e.listenedMs;
            }
        }
        return sum;
    }

    /** 「3 小时 20 分」这样的可读时长 */
    public static String humanDuration(long ms) {
        if (ms <= 0) return "0 分钟";
        long totalMin = ms / 60000;
        if (totalMin < 1) return "不到 1 分钟";
        long h = totalMin / 60;
        long m = totalMin % 60;
        if (h <= 0) return m + " 分钟";
        if (m == 0) return h + " 小时";
        return h + " 小时 " + m + " 分";
    }
}
