import com.minis.music.ui.LyricsView;

/**
 * 歌词排版参数测试。
 *
 * 这块容易算错的地方：字号/透明度的层级、当前行定位比例。
 * 参数都是照参考截图量的，用测试锁住，以后调参不会调歪。
 */
public class LayoutTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok;
        if (expect instanceof Number && actual instanceof Number) {
            ok = Math.abs(((Number) expect).doubleValue()
                    - ((Number) actual).doubleValue()) < 0.01;
        } else {
            ok = expect == null ? actual == null : expect.equals(actual);
        }
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    public static void main(String[] a) throws Exception {
        System.out.println("=== 字号层级（30 / 24 / 23 / 22 sp @ density 2.75）===");
        float d = 2.75f;
        check("当前行 30sp", 30 * 2.75, LyricsView.textSizePx(0, d));
        check("相邻行 24sp", 24 * 2.75, LyricsView.textSizePx(1, d));
        check("第2行 23sp（中间档）", 23 * 2.75, LyricsView.textSizePx(2, d));
        check("更远 22sp", 22 * 2.75, LyricsView.textSizePx(5, d));
        // 当前行必须明显大于上下文（>= 6sp），否则没有聚焦感
        float gap = LyricsView.textSizePx(0, d) - LyricsView.textSizePx(1, d);
        check("当前行与相邻行差距 >= 6sp", true, gap >= 6 * d - 0.01f);
        check("负数当成当前行", 30 * 2.75, LyricsView.textSizePx(-1, d));

        System.out.println("\n=== 字号单调递减 ===");
        float prev = Float.MAX_VALUE;
        for (int i = 0; i < 4; i++) {
            float v = LyricsView.textSizePx(i, d);
            check("第 " + i + " 行不超过上一行", true, v <= prev + 0.01f);
            prev = v;
        }

        System.out.println("\n=== 透明度层级（100/52/33/22/12%）===");
        check("当前行 255", 0xFF, LyricsView.alphaForDist(0));
        check("相邻行 0x85(52%)", 0x85, LyricsView.alphaForDist(1));
        check("第2行 0x55(33%)", 0x55, LyricsView.alphaForDist(2));
        check("第3行 0x38(22%)", 0x38, LyricsView.alphaForDist(3));
        check("第4行 0x1F(12%)", 0x1F, LyricsView.alphaForDist(4));
        check("更远不再变", 0x1F, LyricsView.alphaForDist(10));
        check("负数当当前行", 0xFF, LyricsView.alphaForDist(-1));

        System.out.println("\n=== 透明度严格递减 ===");
        int prevA = 256;
        for (int i = 0; i < 6; i++) {
            int v = LyricsView.alphaForDist(i);
            check("第 " + i + " 行不比上一行亮", true, v <= prevA);
            prevA = v;
        }

        System.out.println("\n=== 对比度检查（正文可读性）===");
        double a1 = 0x85 / 255.0;
        double lum1 = 0.05 + a1 * (1.0 - 0.05);
        check("第1行亮度 > 0.5（可读）", true, lum1 > 0.5);
        double a4 = 0x1F / 255.0;
        double lum4 = 0.05 + a4 * (1.0 - 0.05);
        check("第4行亮度 < 0.3（弱化）", true, lum4 < 0.3);

        System.out.println("\n=== 常量与参考截图一致 ===");
        Class<?> c = LyricsView.class;
        check("当前行字号常量 30sp", 30f, getStatic(c, "CUR_SP"));
        check("相邻行字号常量 24sp", 24f, getStatic(c, "OTHER_SP"));
        check("远端行字号常量 22sp", 22f, getStatic(c, "FAR_SP"));
        check("句间距 26dp（原来 44 太松散）", 26f, getStatic(c, "GAP_DP"));
        check("左右边距 30dp", 30f, getStatic(c, "PAD_DP"));
        check("当前行定位 42%", 0.42f, getStatic(c, "FOCUS_RATIO"));

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }

    static float getStatic(Class<?> c, String name) throws Exception {
        java.lang.reflect.Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f.getFloat(null);
    }
}
