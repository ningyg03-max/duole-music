/**
 * 「内存紧张时该不该清缓存」的判定测试。
 *
 * 真实事故（10-30）：三星在后台播放时每 2 秒发一次 onTrimMemory，
 * 级别是 40 (TRIM_MEMORY_BACKGROUND)。我的代码写的是
 *   if (level >= TRIM_MEMORY_RUNNING_LOW) 清缓存
 * 而 RUNNING_LOW = 10，40 >= 10 → 19 分钟内 evictAll 了 527 次。
 *
 * 后果：位图全丢 → 界面重新从磁盘解码封面 → GC + I/O 抖动 →
 * 解码线程被饿死 → 声音断掉。而当时堆才 6~14MB，压根不需要清。
 */
public class TrimPolicyTest {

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

    // ComponentCallbacks2 常量
    static final int RUNNING_MODERATE = 5;
    static final int RUNNING_LOW = 10;
    static final int RUNNING_CRITICAL = 15;
    static final int UI_HIDDEN = 20;
    static final int BACKGROUND = 40;
    static final int MODERATE = 60;
    static final int COMPLETE = 80;

    /** 旧实现：level >= 10 就清 */
    static boolean oldShouldEvict(int level) {
        return level >= RUNNING_LOW;
    }

    /** 新实现：只认真正危险的级别 */
    static boolean newShouldEvict(int level) {
        return level == RUNNING_CRITICAL
                || level == MODERATE
                || level == COMPLETE;
    }

    public static void main(String[] a) {
        System.out.println("=== 旧实现：40 也清 → 就是事故原因 ===");
        check("旧实现会对 BACKGROUND 清缓存", true, oldShouldEvict(BACKGROUND));
        check("旧实现会对 UI_HIDDEN 清缓存", true, oldShouldEvict(UI_HIDDEN));

        System.out.println("\n=== 新实现：后台/隐藏不清 ===");
        check("BACKGROUND(40) 不清", false, newShouldEvict(BACKGROUND));
        check("UI_HIDDEN(20) 不清", false, newShouldEvict(UI_HIDDEN));
        check("RUNNING_MODERATE(5) 不清", false, newShouldEvict(RUNNING_MODERATE));
        check("RUNNING_LOW(10) 不清", false, newShouldEvict(RUNNING_LOW));

        System.out.println("\n=== 新实现：真正危险才清 ===");
        check("RUNNING_CRITICAL(15) 清", true, newShouldEvict(RUNNING_CRITICAL));
        check("MODERATE(60) 清", true, newShouldEvict(MODERATE));
        check("COMPLETE(80) 清", true, newShouldEvict(COMPLETE));

        System.out.println("\n=== 频次对比：19 分钟的后台播放 ===");
        // 每 2 秒一次 trim 40，共 570 次
        int calls = 570;
        int oldEvicts = 0, newEvicts = 0;
        for (int i = 0; i < calls; i++) {
            if (oldShouldEvict(BACKGROUND)) oldEvicts++;
            if (newShouldEvict(BACKGROUND)) newEvicts++;
        }
        check("旧：570 次全部清缓存", 570, oldEvicts);
        check("新：一次都不清", 0, newEvicts);

        System.out.println("\n=== 节流：15 秒内只清一次 ===");
        long[] ts = {0, 2000, 4000, 16000, 17000, 32000};
        int evicted = 0;
        long last = -999999;
        for (long t : ts) {
            if (t - last > 15_000) { evicted++; last = t; }
        }
        check("6 次连续调用只清 3 次", 3, evicted);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
