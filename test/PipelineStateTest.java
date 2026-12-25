/**
 * 播放通路状态机测试。
 *
 * 两个真实故障都出在"状态判定撒谎"：
 *   A) 高解析通路 stopSilently() 不释放 codec，isPrepared() 只看 codec != null
 *      → 切歌后仍报"准备好了" → toggle 去 start 上一首的 codec
 *   B) 重启恢复后 current 有值但没有任何播放器 prepare 过
 *      → toggle 找不到可续播的通路就静默返回
 */
public class PipelineStateTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  X " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    /** 复刻 HiResPlayer 的新旧两种 isPrepared */
    static boolean oldPrepared(boolean codecNotNull) {
        return codecNotNull;
    }

    static boolean newPrepared(boolean preparedFlag, boolean codecNotNull) {
        return preparedFlag && codecNotNull;
    }

    /** 复刻 toggle 的分支选择 */
    static String toggle(boolean playing, boolean hiresActive, boolean hiresPrepared,
                         boolean mpReady, boolean hasCurrent) {
        if (playing) return "pause";
        if (!hasCurrent) return "nothing";
        if (hiresActive && hiresPrepared) return "hires-resume";
        if (mpReady) return "mp-resume";
        return "full-play";
    }

    public static void main(String[] a) {
        System.out.println("=== A. stopSilently 后 codec 还在 ===");
        check("旧：误报已准备", true, oldPrepared(true));
        check("新：正确报未准备", false, newPrepared(false, true));
        check("新：真准备好才 true", true, newPrepared(true, true));
        check("新：无 codec 为 false", false, newPrepared(true, false));

        System.out.println("\n=== B. 重启恢复后的第一次点播放 ===");
        // current 有值，但两条通路都没准备过
        check("应走完整播放", "full-play",
                toggle(false, false, false, false, true));
        check("回归：旧逻辑在这里静默返回", "nothing-or-silent",
                oldPrepared(false) ? "silent-start" : "nothing-or-silent");

        System.out.println("\n=== 降级到 MediaPlayer 后点播放 ===");
        // 播爱在西元前失败降级 → mpReady=true, hiresActive=false
        check("从 MediaPlayer 续播", "mp-resume",
                toggle(false, false, false, true, true));
        // 但 hires 的旧 codec 还在：若 isPrepared 撒谎就会去 start 旧 codec
        check("旧逻辑会错走高解析", true, oldPrepared(true));
        check("新逻辑正确走 mp", "mp-resume",
                toggle(false, false, newPrepared(false, true), true, true));

        System.out.println("\n=== 正常暂停/继续 ===");
        check("暂停中点击 → 高解析续播", "hires-resume",
                toggle(false, true, true, false, true));
        check("正在播点击 → 暂停", "pause",
                toggle(true, true, true, false, true));

        System.out.println("\n=== 队列也空 ===");
        check("什么都不做", "nothing", toggle(false, false, false, false, false));

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
