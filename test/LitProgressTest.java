import com.minis.music.ui.LyricsView;

/**
 * 逐字高亮的进度分配测试。
 *
 * 之前按「最大行宽 × 进度」裁剪，多行歌词会算错：
 * 第一行满了、第二行还没亮完进度就到头了。改成按总字符数均摊。
 * 这里的 litCharsPerLine 就是那个分配逻辑的纯函数版本。
 */
public class LitProgressTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    static void checkArr(String what, int[] expect, int[] actual) {
        boolean ok = expect.length == actual.length;
        if (ok) {
            for (int i = 0; i < expect.length; i++) if (expect[i] != actual[i]) ok = false;
        }
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望" + java.util.Arrays.toString(expect)
                    + " 实际" + java.util.Arrays.toString(actual));
        }
    }

    public static void main(String[] a) {
        System.out.println("=== 单行：进度直接按比例 ===");
        checkArr("进度 0", new int[]{0},
                LyricsView.litCharsPerLine(new int[]{10}, 0f));
        checkArr("进度 0.5", new int[]{5},
                LyricsView.litCharsPerLine(new int[]{10}, 0.5f));
        checkArr("进度 1.0", new int[]{10},
                LyricsView.litCharsPerLine(new int[]{10}, 1f));

        System.out.println("\n=== 两行：按字符数均摊 ===");
        // 10 + 10 = 20 字，进度 0.5 → 点亮 10 字 = 第一行全亮，第二行 0
        checkArr("两行等长 进度 0.5", new int[]{10, 0},
                LyricsView.litCharsPerLine(new int[]{10, 10}, 0.5f));
        // 进度 0.75 → 15 字 = 第一行 10 + 第二行 5
        checkArr("两行等长 进度 0.75", new int[]{10, 5},
                LyricsView.litCharsPerLine(new int[]{10, 10}, 0.75f));
        checkArr("两行等长 进度 1.0", new int[]{10, 10},
                LyricsView.litCharsPerLine(new int[]{10, 10}, 1f));

        System.out.println("\n=== 两行：长度不等 ===");
        // 6 + 14 = 20，进度 0.5 → 10 字 = 第一行 6 + 第二行 4
        checkArr("6+14 进度 0.5", new int[]{6, 4},
                LyricsView.litCharsPerLine(new int[]{6, 14}, 0.5f));
        checkArr("6+14 进度 0.3", new int[]{6, 0},
                LyricsView.litCharsPerLine(new int[]{6, 14}, 0.3f));
        checkArr("6+14 进度 0.8", new int[]{6, 10},
                LyricsView.litCharsPerLine(new int[]{6, 14}, 0.8f));

        System.out.println("\n=== 三行 ===");
        // 5+5+5 = 15，进度 0.5 → 7.5 取 8 → 5,3,0
        checkArr("三行 进度 0.5", new int[]{5, 3, 0},
                LyricsView.litCharsPerLine(new int[]{5, 5, 5}, 0.5f));
        checkArr("三行 进度 1.0", new int[]{5, 5, 5},
                LyricsView.litCharsPerLine(new int[]{5, 5, 5}, 1f));
        // 5+5+5 = 15，0.9 × 15 = 13.5 → Math.round 向上取 14 → 5,5,4
        checkArr("三行 进度 0.9", new int[]{5, 5, 4},
                LyricsView.litCharsPerLine(new int[]{5, 5, 5}, 0.9f));

        System.out.println("\n=== 边界 ===");
        checkArr("进度 0 全都不亮", new int[]{0, 0},
                LyricsView.litCharsPerLine(new int[]{8, 8}, 0f));
        checkArr("进度 >1 钳到全亮", new int[]{8, 8},
                LyricsView.litCharsPerLine(new int[]{8, 8}, 1.5f));
        checkArr("进度 <0 钳到全灭", new int[]{0, 0},
                LyricsView.litCharsPerLine(new int[]{8, 8}, -0.3f));
        // 10+0+10 = 20，0.51 × 20 = 10.2 → 取 10 → 正好点完第一行，第三行为 0
        checkArr("空行不占字符", new int[]{10, 0, 0},
                LyricsView.litCharsPerLine(new int[]{10, 0, 10}, 0.51f));
        // 进度 0.8 → 16 字 → 第一行 10 + 第三行 6
        checkArr("跳过空行继续点亮第三行", new int[]{10, 0, 6},
                LyricsView.litCharsPerLine(new int[]{10, 0, 10}, 0.8f));
        checkArr("全空行不崩", new int[]{0, 0},
                LyricsView.litCharsPerLine(new int[]{0, 0}, 0.5f));
        checkArr("空数组不崩", new int[]{},
                LyricsView.litCharsPerLine(new int[]{}, 0.5f));

        System.out.println("\n=== 单调性：进度增加，点亮字数不减少 ===");
        int[] lens = {7, 12, 5};
        int prevTotal = -1;
        boolean mono = true;
        for (int i = 0; i <= 20; i++) {
            int[] r = LyricsView.litCharsPerLine(lens, i / 20f);
            int sum = 0;
            for (int v : r) sum += v;
            if (sum < prevTotal) {
                mono = false;
                System.out.println("    进度 " + (i / 20f) + " 倒退: " + sum + " < " + prevTotal);
            }
            prevTotal = sum;
        }
        check("进度递增时点亮数单调不减", true, mono);
        check("进度 1.0 时全部点亮", 24, prevTotal);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
