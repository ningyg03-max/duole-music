import com.minis.music.ui.LyricsView;

/**
 * 歌词滚动位置计算测试。
 *
 * 这块公式推导错过一次：用 scrollY = rowTops - focus + 行高/2 算，
 * 结果歌曲开头第一行被推到屏幕 42% 的位置，上方空一大片。
 * 正确公式是 scrollY = rowTops + 行高/2（focus 只决定行画在哪里，不进公式）。
 */
public class ScrollTest {

    static int pass = 0, fail = 0;

    static void check(String what, double expect, double actual) {
        if (Math.abs(expect - actual) < 0.5) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    public static void main(String[] a) {
        // 模拟：屏幕高 2000，头部下沿 300，当前行定位 42%
        float paddingTop = 300f;
        float contentH = 2000f - paddingTop;      // 1700
        float focus = paddingTop + contentH * 0.42f;   // 300 + 714 = 1014

        System.out.println("环境：paddingTop=" + paddingTop + " focus=" + focus);

        System.out.println("\n=== 开头几行：贴着头部下沿开始 ===");
        // 第 0 行，行高 120
        float s0 = LyricsView.scrollFor(0f, 120f, focus, paddingTop);
        // 下限 = focus - paddingTop = 714
        check("第0行 scroll", 714f, s0);
        // 验证：行0 顶部 = focus - scroll + 0 = 1014 - 714 = 300 = paddingTop ✓
        check("第0行顶部正好在头部下沿", paddingTop, focus - s0);

        // 第 1 行（rowTop = 164: 行高120 + 间距44）
        float s1 = LyricsView.scrollFor(164f, 120f, focus, paddingTop);
        check("第1行仍受下限约束", 714f, s1);

        System.out.println("\n=== 滚动起来之后：当前行居中 ===");
        // 第 5 行 rowTop = 5*164 = 820
        float s5 = LyricsView.scrollFor(820f, 120f, focus, paddingTop);
        check("第5行 scroll", 880f, s5);
        // 行5 中心 = focus - scroll + 820 + 60 = 1014 - 880 + 880 = 1014 ✓
        check("第5行中心落在 focus", focus, focus - s5 + 820 + 60);

        // 第 20 行
        float s20 = LyricsView.scrollFor(20 * 164f, 120f, focus, paddingTop);
        check("第20行 scroll", 20 * 164f + 60f, s20);

        System.out.println("\n=== 单调性：行号越大 scroll 越大 ===");
        float prev = -1;
        boolean mono = true;
        for (int i = 0; i < 40; i++) {
            float v = LyricsView.scrollFor(i * 164f, 120f, focus, paddingTop);
            if (v < prev - 0.01f) {
                mono = false;
                System.out.println("    第 " + i + " 行倒退: " + v + " < " + prev);
            }
            prev = v;
        }
        check("scroll 单调递增", 1, mono ? 1 : 0);

        System.out.println("\n=== 控件隐藏后底部留白变小，可用高度变大 ===");
        // 控件显示时底部留 240dp(=660px)，隐藏后只留 16dp(=44px)
        float padTop = 300f;
        float screenH = 2340f;
        float bottomShown = 660f;
        float bottomHidden = 44f;

        float contentShown = screenH - padTop - bottomShown;
        float contentHidden = screenH - padTop - bottomHidden;
        float focusShown = padTop + contentShown * 0.42f;
        float focusHidden = padTop + contentHidden * 0.42f;

        System.out.printf("    控件显示: 可用 %.0f, focus %.0f%n", contentShown, focusShown);
        System.out.printf("    控件隐藏: 可用 %.0f, focus %.0f%n", contentHidden, focusHidden);
        check("隐藏后可用高度更大", 1, contentHidden > contentShown ? 1 : 0);
        check("隐藏后 focus 更靠下", 1, focusHidden > focusShown ? 1 : 0);

        // 开头第 0 行都必须贴着头部下沿（scroll = focus - padTop）
        float sShown = LyricsView.scrollFor(0f, 120f, focusShown, padTop);
        float sHidden = LyricsView.scrollFor(0f, 120f, focusHidden, padTop);
        check("显示时第0行贴头部", padTop, focusShown - sShown);
        check("隐藏时第0行贴头部", padTop, focusHidden - sHidden);
        // 关键：两种状态下第0行画的位置完全一样，都是 paddingTop
        check("状态切换后第0行位置不变", focusShown - sShown, focusHidden - sHidden);

        System.out.println("\n=== 还没定位到任何行时（歌曲刚开始）===");
        // 关键：此时 scrollY 必须是「内容顶部对齐」，不是 focus 本身
        float s0none = LyricsView.topAlignedFor(focus, paddingTop);
        check("初始 scroll = focus - paddingTop", focus - paddingTop, s0none);
        // 代回绘制公式：第 0 行顶部 = focus - scroll + 0 应该等于 paddingTop
        check("初始时第0行顶部 = paddingTop", paddingTop, focus - s0none);
        // 反例验证：旧代码把 scrollY 直接设成 focusLine()（当成画布坐标），
        // 代回绘制公式后第 0 行顶部 = focus - focus = 0，被裁剪掉；
        // 而屏幕 42% 以下才开始出现内容 —— 正是"上方空一大片"的成因。
        float oldWrong = focus;      // 旧代码的 scrollY
        float oldRowTop = focus - oldWrong;    // 第0行实际画在 0，被裁
        check("（反例）旧代码第0行画在 0 被裁掉", 0f, oldRowTop);
        check("（反例）旧代码首行实际出现在 focus 以下", 1,
                oldRowTop < paddingTop ? 1 : 0);
        // 新代码第 0 行正好在 paddingTop，不会被裁
        check("新代码第0行不被裁", 1, (focus - s0none) >= paddingTop ? 1 : 0);

        System.out.println("\n=== 第0行与「未定位」状态位置一致 ===");
        float s0row = LyricsView.scrollFor(0f, 120f, focus, paddingTop);
        check("两种状态下 scroll 相同", s0none, s0row);
        check("两种状态下第0行位置相同",
                focus - s0none, focus - s0row);

        System.out.println("\n=== 边界 ===");
        check("paddingTop 大于 focus 时不出现负 scroll", 0f,
                LyricsView.topAlignedFor(500f, 800f));
        check("focus = paddingTop 时 scroll 为 0", 0f,
                LyricsView.topAlignedFor(300f, 300f));
        // paddingTop 为 0 时下限就是 focus
        check("无头部时下限为 focus", focus,
                LyricsView.scrollFor(0f, 120f, focus, 0f));
        // 行高为 0 不崩
        check("行高 0", focus - paddingTop,
                LyricsView.scrollFor(0f, 0f, focus, paddingTop));

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
