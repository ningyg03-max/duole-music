/**
 * 「进程被系统回收后自动接上」的判定测试。
 *
 * 真实日志（10-30）：服务被反复重建（onCreate 出现 65 次），
 * 每次音乐都断掉，用户体感就是"偶尔突然停止"。
 *  07:00:52  Service onCreate
 *  07:01:37  Service onCreate     ← 10 秒后又重建一次
 *
 * App 无法保证不被系统杀（内存压力 / OEM 杀后台），
 * 但可以做到"被杀后自己接回来"。这里定的是接回来的条件：
 *   ① 上次退出时确实在播（用户主动暂停的不该自己响）
 *   ② 距上次保存不超过 10 分钟（避免第二天早上突然出声）
 */
public class ProcessRestoreTest {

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

    static final long WINDOW = 2 * 60 * 60 * 1000L;   // 2 小时

    /** 复刻自动续播的判定 */
    static boolean shouldAutoResume(boolean wasPlaying, long savedAt, long now) {
        if (!wasPlaying) return false;
        if (savedAt <= 0) return false;
        return now - savedAt < WINDOW;
    }

    public static void main(String[] a) {
        long now = 1_800_000_000_000L;

        System.out.println("=== 正在播放时被杀 → 自动接上 ===");
        check("刚被杀（5 秒前）", true, shouldAutoResume(true, now - 5_000, now));
        check("1 分钟前", true, shouldAutoResume(true, now - 60_000, now));
        check("9 分钟前", true, shouldAutoResume(true, now - 9 * 60_000, now));

        System.out.println("\n=== 用户主动暂停 → 不该自己响 ===");
        check("暂停状态保存的", false, shouldAutoResume(false, now - 5_000, now));

        System.out.println("\n=== 窗口内（真实场景：被杀后隔一阵才打开 App）===");
        check("11 分钟前", true, shouldAutoResume(true, now - 11 * 60_000, now));
        check("1 小时前", true, shouldAutoResume(true, now - 60 * 60_000, now));
        check("1 小时 59 分", true, shouldAutoResume(true, now - 119 * 60_000, now));

        System.out.println("\n=== 太久以前 → 不该突然出声 ===");
        check("2 小时 1 分", false, shouldAutoResume(true, now - 121 * 60_000, now));
        check("隔夜（8 小时）", false, shouldAutoResume(true, now - 8 * 3600_000L, now));

        System.out.println("\n=== 没有保存记录（全新安装）===");
        check("savedAt=0 不续播", false, shouldAutoResume(true, 0, now));

        System.out.println("\n=== 边界：正好 2 小时 ===");
        check("1 小时 59 分 59 秒 → 续播", true, shouldAutoResume(true, now - (WINDOW - 1000), now));
        check("2 小时整 → 不续播", false, shouldAutoResume(true, now - WINDOW, now));

        System.out.println("\n=== 续播位置：短的不值得 seek ===");
        // 只播了 2 秒，从头开始更自然
        int[] positions = {0, 1000, 2999, 3000, 3001, 180000};
        boolean[] expectSeek = {false, false, false, false, true, true};
        for (int i = 0; i < positions.length; i++) {
            boolean seek = positions[i] > 3000;
            check("位置 " + positions[i] + "ms 是否 seek", expectSeek[i], seek);
        }

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
