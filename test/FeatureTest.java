import com.minis.music.data.LrcParser;
import com.minis.music.data.Playlist;

/**
 * 两个新功能的测试：
 *   1. Enhanced LRC 逐字时间轴（<mm:ss.xx> 标签）
 *   2. 播放列表拖动重排
 */
public class FeatureTest {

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
        System.out.println("=== Enhanced LRC：逐字时间轴 ===");
        LrcParser.Lrc l = LrcParser.parse("[00:10.00]<00:10.00>一<00:10.50>二<00:11.00>三\n");
        check("有 1 行", 1, l.lines.size());
        LrcParser.Line line = l.lines.get(0);
        check("文本剔除了标签", "一二三", line.text);
        check("有逐字时间轴", true, line.hasWordTiming());
        check("三个时间点", 3, line.wordTimes.length);
        check("第0字在0位", 0, line.wordTimes[0][0]);
        check("第1字在1位", 1, line.wordTimes[1][0]);
        check("第2字在2位", 2, line.wordTimes[2][0]);
        check("第0字时间 10000", 10000, line.wordTimes[0][1]);
        check("第1字时间 10500", 10500, line.wordTimes[1][1]);
        check("第2字时间 11000", 11000, line.wordTimes[2][1]);

        System.out.println("\n=== progressAt：精确查表 ===");
        checkNear("开头 0", 0.0, line.progressAt(10000), 0.01);
        checkNear("第0字中间", 0.5 / 3, line.progressAt(10250), 0.05);
        checkNear("第1字开头", 1.0 / 3, line.progressAt(10500), 0.02);
        checkNear("第2字开头", 2.0 / 3, line.progressAt(11000), 0.05);
        checkNear("最后字之后继续推进", 1.0, line.progressAt(11500), 0.15);

        System.out.println("\n=== 没有逐字标签时退回插值 ===");
        LrcParser.Lrc plain = LrcParser.parse("[00:10.00]一二三\n[00:13.00]下一行\n");
        check("无逐字时间轴", false, plain.lines.get(0).hasWordTiming());
        check("progressAt 返回 -1（让上层插值）",
                "-1.0", String.valueOf(plain.lines.get(0).progressAt(11000)));

        System.out.println("\n=== 逐字标签与行标签混用 ===");
        LrcParser.Lrc mix = LrcParser.parse("[00:05.00]<00:05.00>Hello <00:06.00>world\n");
        check("文本正确", "Hello world", mix.lines.get(0).text);
        check("有时间轴", true, mix.lines.get(0).hasWordTiming());
        check("第2个标记位置 = 6（Hello + 空格）", 6, mix.lines.get(0).wordTimes[1][0]);

        System.out.println("\n=== 播放列表拖动重排 ===");
        Playlist p = new Playlist("测试");
        p.addAll(java.util.Arrays.asList("/m/a", "/m/b", "/m/c", "/m/d"));

        p.moveItem(0, 3);
        check("a 到末尾", "/m/b,/m/c,/m/d,/m/a", String.join(",", p.paths));

        p.moveItem(3, 0);
        check("a 回最前", "/m/a,/m/b,/m/c,/m/d", String.join(",", p.paths));

        p.moveItem(1, 1);
        check("原地不动", "/m/a,/m/b,/m/c,/m/d", String.join(",", p.paths));

        p.moveItem(-1, 2);
        check("负下标不变", "/m/a,/m/b,/m/c,/m/d", String.join(",", p.paths));
        p.moveItem(0, 99);
        check("越界不变", "/m/a,/m/b,/m/c,/m/d", String.join(",", p.paths));

        System.out.println("\n=== 重排后数量不变、内容不丢 ===");
        Playlist p2 = new Playlist("x");
        for (int i = 0; i < 10; i++) {
            p2.addAll(java.util.Collections.singletonList("/m/" + i));
        }
        p2.moveItem(0, 9);
        check("数量仍是 10", 10, p2.size());
        java.util.Set<String> s2 = new java.util.HashSet<>(p2.paths);
        check("内容不丢", 10, s2.size());

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
