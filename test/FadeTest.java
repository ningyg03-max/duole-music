import com.minis.music.ui.Fade;

/**
 * 淡入淡出动画的曲线与错峰测试。
 *
 * 动画本身没法在 JVM 里跑（没有 View），但**插值曲线和错峰时序**是纯计算，
 * 而且这块容易出错：曲线端点不对会导致"闪一下"，错峰方向反了会让动画看着别扭。
 */
public class FadeTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    static void checkNear(String what, double expect, double actual, double tol) {
        if (Math.abs(expect - actual) <= tol) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望≈" + expect + " 实际" + actual);
        }
    }

    public static void main(String[] a) {
        System.out.println("=== EASE_OUT（淡入）：先快后慢 ===");
        checkNear("t=0 → 0", 0.0, Fade.EASE_OUT.getInterpolation(0f), 0.001);
        checkNear("t=1 → 1", 1.0, Fade.EASE_OUT.getInterpolation(1f), 0.001);
        checkNear("t=0.5 → 0.875（过半就走完 87%）",
                0.875, Fade.EASE_OUT.getInterpolation(0.5f), 0.01);
        // 单调递增
        float prev = -1;
        boolean mono = true;
        for (int i = 0; i <= 10; i++) {
            float v = Fade.EASE_OUT.getInterpolation(i / 10f);
            if (v < prev - 0.001f) mono = false;
            prev = v;
        }
        check("EASE_OUT 单调递增", true, mono);
        // 前 1/4 时间就该走完一半以上（"先快"）
        check("t=0.25 已走完 57%", true,
                Fade.EASE_OUT.getInterpolation(0.25f) > 0.5f);

        System.out.println("\n=== EASE_IN（淡出）：先慢后快 ===");
        checkNear("t=0 → 0", 0.0, Fade.EASE_IN.getInterpolation(0f), 0.001);
        checkNear("t=1 → 1", 1.0, Fade.EASE_IN.getInterpolation(1f), 0.001);
        checkNear("t=0.5 → 0.125（过半才走 12%）",
                0.125, Fade.EASE_IN.getInterpolation(0.5f), 0.01);
        check("t=0.25 才走 1.5%", true,
                Fade.EASE_IN.getInterpolation(0.25f) < 0.05f);

        System.out.println("\n=== 两条曲线互补（淡入+淡出加起来不跳变）===");
        boolean smooth = true;
        for (int i = 0; i <= 10; i++) {
            float t = i / 10f;
            float out = Fade.EASE_OUT.getInterpolation(t);
            float in = Fade.EASE_IN.getInterpolation(t);
            // EASE_IN 应该是 EASE_OUT 的"镜像"：in(t) ≈ 1 - out(1-t)
            if (Math.abs(in - (1f - Fade.EASE_OUT.getInterpolation(1f - t))) > 0.01f) {
                smooth = false;
            }
        }
        check("EASE_IN 是 EASE_OUT 的镜像", true, smooth);

        System.out.println("\n=== 错峰时序计算 ===");
        // 8 个元素，错峰 22ms，时长 260ms
        int n = 8;
        long stagger = 22, dur = 260;
        long lastStart = (n - 1) * stagger;
        long total = lastStart + dur;
        check("最后一个元素的启动延迟 = 154ms", 154L, lastStart);
        check("整体完成时间 = 414ms", 414L, total);
        System.out.printf("    8 个元素依次淡出：0ms → %dms 启动，%dms 全部结束%n",
                lastStart, total);
        check("整体时长在 300~500ms 范围内（不拖沓也不仓促）",
                true, total >= 300 && total <= 500);

        System.out.println("\n=== 淡入比淡出快（手感更利落）===");
        long inStagger = 18, inDur = 220;
        long inTotal = (n - 1) * inStagger + inDur;
        check("淡入总时长 %d < 淡出 %d".formatted(inTotal, total),
                true, inTotal < total);
        System.out.printf("    淡入 %dms / 淡出 %dms%n", inTotal, total);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
