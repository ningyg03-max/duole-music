import com.minis.music.util.CrashLog;

/**
 * 日志节流测试 —— 直接调真实的 CrashLog.shouldLog。
 *
 * 背景：这一版 App 在扫描曲库时 ANR（卡在 80/114）。
 * 根因是 CrashLog.log 在 UI 线程上同步写文件，而
 *   · SquareBox.onMeasure 每帧都打一条
 *   · Inset 每次应用内边距打三条
 * 扫描时存储已经很忙，这些写操作把 UI 线程堵死了。
 *
 * 修法两条：写盘改异步、同类日志 1 秒内只记一条。
 * 这里测节流那一半（异步那一半是结构性的，没法在 JVM 里测文件写入）。
 */
public class CrashLogTest {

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

    public static void main(String[] a) throws Exception {
        System.out.println("=== 高频标签：同一内容 1 秒内只记一次 ===");
        String m = "avail 944x2260 → side 944 total 1080x956";
        check("第一次放行", true, CrashLog.shouldLog("SquareBox", m));
        check("立刻重复被挡", false, CrashLog.shouldLog("SquareBox", m));
        check("又一次被挡", false, CrashLog.shouldLog("SquareBox", m));

        System.out.println("\n=== 内容不同要各自放行 ===");
        check("新内容放行", true, CrashLog.shouldLog("SquareBox", "avail 1080x2000 → side 1000"));
        check("再重复被挡", false, CrashLog.shouldLog("SquareBox", "avail 1080x2000 → side 1000"));

        System.out.println("\n=== tag 不同互不影响 ===");
        check("Inset 的同样内容单独计数", true, CrashLog.shouldLog("Inset", m));
        check("Layout 也是", true, CrashLog.shouldLog("Layout", m));

        System.out.println("\n=== 过了 1 秒重新放行 ===");
        Thread.sleep(1100);
        check("超过窗口放行", true, CrashLog.shouldLog("SquareBox", m));

        System.out.println("\n=== 关键日志不节流（必须每条都留）===");
        String key = "play 入口: 晴天 | compatMode=false";
        check("播放日志第一次", true, CrashLog.shouldLog("Player", key));
        check("播放日志重复也放行", true, CrashLog.shouldLog("Player", key));
        check("崩溃日志不受限", true, CrashLog.shouldLog("Crash", "boom"));
        check("恢复流程日志不受限", true, CrashLog.shouldLog("Restore", "队列元信息已补齐"));

        System.out.println("\n=== 节流表不会无限增长 ===");
        for (int i = 0; i < 250; i++) {
            CrashLog.shouldLog("SquareBox", "unique-line-" + i);
        }
        // 触发清空后仍能正常工作，不抛异常
        check("大量不同内容后仍可用", true, CrashLog.shouldLog("SquareBox", "after-flush"));

        System.out.println("\n=== 队列初始为空（没有任何同步写）===");
        check("没有 enqueue 就没有积压", 0, CrashLog.pendingCount());

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
