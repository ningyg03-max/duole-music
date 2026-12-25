import com.minis.music.data.Analytics;
import com.minis.music.data.ListenLog;
import com.minis.music.data.Track;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * 直接跑真实的 Analytics.build，不用复刻。
 *
 * Analytics 不碰 Android（只用 Calendar / 集合），所以能在 JVM 里真跑 ——
 * 这样测的是线上那份代码，而不是我抄的一份"看起来一样"的实现。
 */
public class AnalyticsRealTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok;
        if (expect instanceof Number && actual instanceof Number) {
            ok = ((Number) expect).longValue() == ((Number) actual).longValue();
        } else {
            ok = expect == null ? actual == null : expect.equals(actual);
        }
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  X " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    static long mk(int y, int mo, int d, int h, int min) {
        Calendar c = Calendar.getInstance();
        c.set(y, mo - 1, d, h, min, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    static Track track(String path, String title, String artist, String album, int year) {
        Track t = new Track();
        t.path = path;
        t.title = title;
        t.artist = artist;
        t.album = album;
        t.year = year;
        t.durationMs = 240000;
        return t;
    }

    static ListenLog.Event ev(String path, long time, long listened, long dur) {
        return new ListenLog.Event(path, time, listened, dur);
    }

    public static void main(String[] a) {
        long now = mk(2026, 10, 27, 22, 0);      // 周二 22:00

        List<Track> lib = new ArrayList<>();
        lib.add(track("p1", "星晴", "周杰伦", "Jay", 2000));
        lib.add(track("p2", "晴天", "周杰伦", "叶惠美", 2003));
        lib.add(track("p3", "红豆", "王菲", "唱游", 1998));
        lib.add(track("p4", "从没听过", "某歌手", "某专辑", 2020));

        List<ListenLog.Event> evs = new ArrayList<>();
        evs.add(ev("p1", mk(2026, 10, 27, 22, 5), 240000, 240000));   // 听完
        evs.add(ev("p2", mk(2026, 10, 27, 22, 30), 240000, 240000));  // 听完
        evs.add(ev("p1", mk(2026, 10, 27, 23, 0), 60000, 240000));    // 只听 25%
        evs.add(ev("p3", mk(2026, 10, 26, 9, 0), 120000, 240000));    // 昨天上午
        evs.add(ev("p1", mk(2026, 10, 26, 21, 0), 60000, 240000));    // 昨天 25%

        System.out.println("=== 总览 ===");
        Analytics.Report r = Analytics.build(evs, lib, Analytics.RANGE_ALL, now);
        check("总次数 5", 5, r.totalPlays);
        check("总时长 12 分钟", 12 * 60000L,
                r.totalListenedMs);
        check("活跃 2 天", 2, r.activeDays);
        check("连续 2 天", 2, r.streakDays);
        check("曲库 4 首", 4, r.librarySize);
        check("数据够了", true, r.enoughData());

        System.out.println("\n=== 时段分布 ===");
        check("22 点 2 次", 2, r.hours[22]);
        check("23 点 1 次", 1, r.hours[23]);
        check("9 点 1 次", 1, r.hours[9]);
        check("21 点 1 次", 1, r.hours[21]);
        check("峰值 22 点", 22, r.peakHour());
        int sum = 0;
        for (int v : r.hours) sum += v;
        check("小时合计 = 总次数", 5, sum);

        System.out.println("\n=== 星期分布 ===");
        // 周二(10-27)：22 点 2 次 + 23 点 1 次 = 3
        check("周二 3 次", 3, r.weekdays[1]);
        // 周一(10-26)：9 点 1 次 + 21 点 1 次 = 2
        check("周一 2 次", 2, r.weekdays[0]);
        check("峰值周二", 2, r.peakWeekday());
        int wsum = 0;
        for (int v : r.weekdays) wsum += v;
        check("星期合计 = 总次数", 5, wsum);

        System.out.println("\n=== 排行 ===");
        check("周杰伦 4 次", 4, r.topArtists.get(0).count);
        check("周杰伦是第一名", "周杰伦", r.topArtists.get(0).name);
        check("王菲 1 次", 1, r.topArtists.get(1).count);
        check("第一名占 100%", 100, r.topArtists.get(0).percent);
        check("第二名占 25%", 25, r.topArtists.get(1).percent);

        System.out.println("\n=== 年代 ===");
        // 周杰伦 2000/2003 → 2000 年代 ×4；王菲 1998 → 1990 年代 ×1
        check("2000 年代最多", "2000 年代", r.decades.get(0).name);
        check("2000 年代 4 次", 4, r.decades.get(0).count);

        System.out.println("\n=== 总被切掉 ===");
        // p1 听 3 次：100% / 25% / 25% → 平均 50%，不低于 35%，不该进榜
        boolean p1InSkip = false;
        for (Analytics.SkipItem s : r.oftenSkipped) {
            if (s.track.path.equals("p1")) p1InSkip = true;
        }
        check("平均 50% 不进榜", false, p1InSkip);

        System.out.println("\n=== 单曲循环 ===");
        // p1 在 10-27 听 2 次（22:05 和 23:00）→ 一天 2 次，不足 3 次
        check("一天 2 次不进循环榜", 0, r.repeats.size());

        System.out.println("\n=== 从没听过 ===");
        check("只有 p4 没听过", 1, r.neverPlayed.size());
        check("就是 p4", "p4", r.neverPlayed.get(0).path);

        System.out.println("\n=== 时间范围过滤 ===");
        Analytics.Report week = Analytics.build(evs, lib, Analytics.RANGE_WEEK, now);
        // 今天是周二，本周从周一(10-26)开始 —— 5 条全在本周内
        check("本周 5 次", 5, week.totalPlays);
        check("本周活跃 2 天", 2, week.activeDays);

        Analytics.Report mon = Analytics.build(evs, lib, Analytics.RANGE_MONTH, now);
        check("本月 5 次", 5, mon.totalPlays);

        System.out.println("\n=== 空数据 ===");
        Analytics.Report empty = Analytics.build(new ArrayList<ListenLog.Event>(),
                lib, Analytics.RANGE_ALL, now);
        check("0 次", 0, empty.totalPlays);
        check("不够分析", false, empty.enoughData());
        check("峰值小时 -1", -1, empty.peakHour());
        check("峰值星期 -1", -1, empty.peakWeekday());
        check("全部算没听过", 4, empty.neverPlayed.size());

        System.out.println("\n=== 事件里的歌已从曲库删除 ===");
        // 不应崩，也不该出现在排行/从没听过里
        List<Track> smallLib = new ArrayList<>();
        smallLib.add(track("p1", "星晴", "周杰伦", "Jay", 2000));
        Analytics.Report partial = Analytics.build(evs, smallLib, Analytics.RANGE_ALL, now);
        check("总次数仍算 5", 5, partial.totalPlays);
        check("排行只有周杰伦", 1, partial.topArtists.size());
        check("从没听过 0 首", 0, partial.neverPlayed.size());

        System.out.println("\n=== 听完率边界 ===");
        List<ListenLog.Event> evs2 = new ArrayList<>();
        evs2.add(ev("p1", mk(2026, 10, 27, 10, 0), 30000, 240000));   // 12.5%
        evs2.add(ev("p1", mk(2026, 10, 27, 11, 0), 30000, 240000));   // 12.5%
        Analytics.Report r2 = Analytics.build(evs2, lib, Analytics.RANGE_ALL, now);
        check("两次都只听 12.5% 应进榜", 1, r2.oftenSkipped.size());
        check("平均 13%", 13, r2.oftenSkipped.get(0).avgPercent);

        System.out.println("\n=== 单曲循环：一天 3 次 ===");
        List<ListenLog.Event> evs3 = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            evs3.add(ev("p2", mk(2026, 10, 27, 10 + i, 0), 240000, 240000));
        }
        Analytics.Report r3 = Analytics.build(evs3, lib, Analytics.RANGE_ALL, now);
        check("进循环榜", 1, r3.repeats.size());
        check("单日最多 3 次", 3, r3.repeats.get(0).maxPerDay);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
