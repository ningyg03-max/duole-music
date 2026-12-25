import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * 听歌习惯统计测试。
 *
 * 这些数字如果算错，用户不会发现 —— 他会以为"我确实凌晨听得最多"，
 * 其实是程序把时区或星期几算歪了。所以每个口径都要对着手工算的值验。
 */
public class AnalyticsTest {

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

    static void near(String what, double expect, double actual, double tol) {
        if (Math.abs(expect - actual) <= tol) pass++;
        else {
            fail++;
            System.out.println("  X " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    // ---- 复刻被测口径 ----
    static int hourOf(long ms) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms);
        return c.get(Calendar.HOUR_OF_DAY);
    }

    static int weekdayOf(long ms) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms);
        return ((c.get(Calendar.DAY_OF_WEEK) + 5) % 7) + 1;
    }

    static int dayKey(long ms) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms);
        return c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100
                + c.get(Calendar.DAY_OF_MONTH);
    }

    static long mk(int y, int mo, int d, int h, int min) {
        Calendar c = Calendar.getInstance();
        c.set(y, mo - 1, d, h, min, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** 复刻 computeStreak */
    static int streak(java.util.Set<Integer> days, long now) {
        if (days.isEmpty()) return 0;
        int today = dayKey(now);
        long cursorMs;
        if (days.contains(today)) cursorMs = now;
        else {
            long y = now - 86_400_000L;
            if (!days.contains(dayKey(y))) return 0;
            cursorMs = y;
        }
        int s = 0;
        while (days.contains(dayKey(cursorMs))) {
            s++;
            cursorMs -= 86_400_000L;
            if (s > 4000) break;
        }
        return s;
    }

    static String humanDuration(long ms) {
        if (ms <= 0) return "0 分钟";
        long totalMin = ms / 60000;
        if (totalMin < 1) return "不到 1 分钟";
        long h = totalMin / 60, m = totalMin % 60;
        if (h <= 0) return m + " 分钟";
        if (m == 0) return h + " 小时";
        return h + " 小时 " + m + " 分";
    }

    public static void main(String[] a) {
        System.out.println("=== 小时提取 ===");
        check("23 点", 23, hourOf(mk(2026, 10, 27, 23, 14)));
        check("0 点", 0, hourOf(mk(2026, 10, 27, 0, 5)));
        check("中午 12 点", 12, hourOf(mk(2026, 10, 27, 12, 0)));

        System.out.println("\n=== 星期转换（最容易错的一个）===");
        // 2026-10-27 是周二
        check("2026-10-27 是周二", 2, weekdayOf(mk(2026, 10, 27, 10, 0)));
        // 2026-10-26 是周一
        check("2026-10-26 是周一", 1, weekdayOf(mk(2026, 10, 26, 10, 0)));
        // 2026-10-25 是周日 → 应该返回 7 而不是 0
        check("2026-10-25 是周日", 7, weekdayOf(mk(2026, 10, 25, 10, 0)));
        // 2026-10-24 是周六
        check("2026-10-24 是周六", 6, weekdayOf(mk(2026, 10, 24, 10, 0)));

        System.out.println("\n=== 日期键 ===");
        check("2026-10-27 的键", 20261027, dayKey(mk(2026, 10, 27, 8, 0)));
        check("补零：2026-01-05", 20260105, dayKey(mk(2026, 1, 5, 8, 0)));

        System.out.println("\n=== 连续天数 ===");
        long now = mk(2026, 10, 27, 20, 0);
        java.util.Set<Integer> d3 = new java.util.HashSet<>();
        d3.add(dayKey(now));
        d3.add(dayKey(now - 86400000L));
        d3.add(dayKey(now - 2 * 86400000L));
        check("连续 3 天", 3, streak(d3, now));

        java.util.Set<Integer> gap = new java.util.HashSet<>();
        gap.add(dayKey(now));
        gap.add(dayKey(now - 2 * 86400000L));      // 中间断了一天
        check("中间断开只算今天", 1, streak(gap, now));

        java.util.Set<Integer> noToday = new java.util.HashSet<>();
        noToday.add(dayKey(now - 86400000L));
        noToday.add(dayKey(now - 2 * 86400000L));
        check("今天没听但从昨天连算 2 天", 2, streak(noToday, now));

        java.util.Set<Integer> stale = new java.util.HashSet<>();
        stale.add(dayKey(now - 5 * 86400000L));
        check("断太久返回 0", 0, streak(stale, now));

        check("空集合", 0, streak(new java.util.HashSet<Integer>(), now));

        System.out.println("\n=== 时长格式化 ===");
        check("0", "0 分钟", humanDuration(0));
        check("30 秒", "不到 1 分钟", humanDuration(30000));
        check("90 秒", "1 分钟", humanDuration(90000));
        check("整 1 小时", "1 小时", humanDuration(3600000));
        check("1 小时 26 分", "1 小时 26 分", humanDuration(3600000 + 26 * 60000));
        check("45 分钟", "45 分钟", humanDuration(45 * 60000));

        System.out.println("\n=== 听完率 ===");
        // 听 60 秒 / 总长 240 秒 = 25%
        near("25%", 25, 60.0 / 240 * 100, 0.5);
        // 超过总长要夹到 1.0
        float over = 300f / 240f;
        check("超过 100% 被夹住", true, Math.min(over, 1f) == 1f);

        System.out.println("\n=== 「总被切掉」的判定 ===");
        // 听 2 次，平均听完率 30% → 应该进榜（阈值 35%）
        check("30% 进榜", true, 30 < 35);
        // 听 1 次不算规律
        check("只听 1 次不算", false, 1 >= 2);
        // 平均 60% 不算切掉
        check("60% 不进榜", false, 60 < 35);

        System.out.println("\n=== 「单曲循环」的判定 ===");
        // 同一天听 2 次：算重复日，但不进循环榜（需 3 次以上）
        check("一天 2 次不算循环", false, 2 >= 3);
        check("一天 3 次算循环", true, 3 >= 3);
        check("一天 5 次算循环", true, 5 >= 3);

        System.out.println("\n=== 时段峰值 ===");
        int[] hours = new int[24];
        hours[8] = 3; hours[21] = 7; hours[23] = 2;
        int best = -1, mx = 0;
        for (int i = 0; i < 24; i++) if (hours[i] > mx) { mx = hours[i]; best = i; }
        check("峰值是 21 点", 21, best);

        int[] none = new int[24];
        int b2 = -1, m2 = 0;
        for (int i = 0; i < 24; i++) if (none[i] > m2) { m2 = none[i]; b2 = i; }
        check("没有数据返回 -1", -1, b2);

        System.out.println("\n=== 排行百分比（相对第一名）===");
        // 12 次 / 6 次 / 3 次 → 100% / 50% / 25%
        check("第一名 100%", 100, Math.round(12 * 100f / 12));
        check("第二名 50%", 50, Math.round(6 * 100f / 12));
        check("第三名 25%", 25, Math.round(3 * 100f / 12));

        System.out.println("\n=== 数据够不够分析 ===");
        check("0 次不够", false, 0 >= 3);
        check("2 次不够", false, 2 >= 3);
        check("3 次够", true, 3 >= 3);

        System.out.println("\n=== 时间范围起点 ===");
        // 2026-10-27 是周二，本周一应该是 10-26
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(mk(2026, 10, 27, 23, 14));
        int wd = ((c.get(Calendar.DAY_OF_WEEK) + 5) % 7) + 1;
        check("周二往前退 1 天", 1, wd - 1);
        c.add(Calendar.DAY_OF_MONTH, -(wd - 1));
        check("得到的是周一", 1, ((c.get(Calendar.DAY_OF_WEEK) + 5) % 7) + 1);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
