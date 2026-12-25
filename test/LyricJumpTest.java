import com.minis.music.data.LrcParser;
import com.minis.music.ui.LyricsView;

/**
 * 歌词定位测试 —— 专治「间奏/结尾时歌词跳回顶部」。
 *
 * 根因：LRC 里间奏和结尾常有「只有时间戳、没有文字」的空行，
 * 建 rows 时被跳过了。旧代码用精确相等做映射，匹配不到 → idx=-1
 * → targetScroll() 返回顶部位置 → 界面弹回最上面。
 */
public class LyricJumpTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    public static void main(String[] a) {
        System.out.println("=== 基本映射 ===");
        // rows 对应 LRC 的第 0、1、2 行（没有空行被跳过）
        int[] rows = {0, 1, 2};
        check("还没开始", -1, LyricsView.mapLineToRow(-1, rows));
        check("第0行", 0, LyricsView.mapLineToRow(0, rows));
        check("第1行", 1, LyricsView.mapLineToRow(1, rows));
        check("第2行", 2, LyricsView.mapLineToRow(2, rows));

        System.out.println("\n=== 间奏：空行被跳过 ===");
        // LRC 实际是: [0]有词 [1]有词 [2]空行(间奏) [3]有词
        // 建 rows 时跳过 [2]，所以 rowLines = {0, 1, 3}
        int[] withGap = {0, 1, 3};
        check("到 0 行", 0, LyricsView.mapLineToRow(0, withGap));
        check("到 1 行", 1, LyricsView.mapLineToRow(1, withGap));
        // 走到间奏的空行 [2]：应该**停在上一句**（row 1），不能返回 -1
        check("间奏空行停在上一句", 1, LyricsView.mapLineToRow(2, withGap));
        check("间奏后第一句", 2, LyricsView.mapLineToRow(3, withGap));

        System.out.println("\n=== 结尾空行 ===");
        // [0][1][2] 有词，[3] 是结尾的空时间戳
        int[] tail = {0, 1, 2};
        check("最后一句", 2, LyricsView.mapLineToRow(2, tail));
        check("结尾空行仍停在最后一句", 2, LyricsView.mapLineToRow(3, tail));
        check("超出更多也不变", 2, LyricsView.mapLineToRow(99, tail));

        System.out.println("\n=== 开头空行 ===");
        // [0] 是空行（前奏），[1][2] 有词 → rowLines = {1, 2}
        int[] head = {1, 2};
        check("前奏空行时还没开始", -1, LyricsView.mapLineToRow(0, head));
        check("第一句", 0, LyricsView.mapLineToRow(1, head));

        System.out.println("\n=== 连续多个空行 ===");
        int[] many = {0, 4, 5};
        check("连续空行停在 row0", 0, LyricsView.mapLineToRow(3, many));
        check("空行结束进 row1", 1, LyricsView.mapLineToRow(4, many));

        System.out.println("\n=== 边界 ===");
        check("空数组", -1, LyricsView.mapLineToRow(5, new int[]{}));
        check("null", -1, LyricsView.mapLineToRow(5, null));
        check("lineIdx 负", -1, LyricsView.mapLineToRow(-2, new int[]{0, 1}));

        System.out.println("\n=== 真实 LRC 解析后再映射 ===");
        String lrc = "[00:10.00]第一句\n[00:20.00]第二句\n[00:25.00]\n"
                + "[00:40.00]第三句\n[00:50.00]\n";
        LrcParser.Lrc l = LrcParser.parse(lrc);
        check("解析出 5 行（含 2 个空行）", 5, l.lines.size());
        // 模拟建 rows：跳过文本为空的行
        java.util.List<Integer> keep = new java.util.ArrayList<>();
        for (int i = 0; i < l.lines.size(); i++) {
            if (l.lines.get(i).text.trim().length() > 0) keep.add(i);
        }
        int[] rl = new int[keep.size()];
        for (int i = 0; i < rl.length; i++) rl[i] = keep.get(i);
        check("rows 只有 3 行", 3, rl.length);

        // 时间轴 → 行号 → rows 下标
        check("10s 在第0句", 0, LyricsView.mapLineToRow(l.indexAt(10000), rl));
        check("22s（间奏）仍在第1句", 1, LyricsView.mapLineToRow(l.indexAt(22000), rl));
        check("30s（间奏中段）仍在第1句", 1, LyricsView.mapLineToRow(l.indexAt(30000), rl));
        check("45s 到第3句", 2, LyricsView.mapLineToRow(l.indexAt(45000), rl));
        check("55s（结尾空行）仍在最后一句", 2, LyricsView.mapLineToRow(l.indexAt(55000), rl));
        check("9s（未开始）", -1, LyricsView.mapLineToRow(l.indexAt(9000), rl));

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
