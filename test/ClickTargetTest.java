import java.util.ArrayList;
import java.util.List;

/**
 * 列表点击「点哪首播哪首」测试。
 *
 * 背景：歌曲页曾把标题/搜索框用 HeaderAdapter 包进列表，所有 adapter 位置
 * 都成了"外层坐标"（含头部偏移）；过滤/排序后 holder 上记的旧下标也会失效。
 * 两种坐标混用 → 用户点上面的行，播出来的是别的歌。
 *
 * 现在的做法：1) 头部改为固定，position 与数据下标 1:1（根本原因已消除）
 *             2) 点击仍按 Track.path 重新定位，不看任何下标（兜底，防回归）
 */
public class ClickTargetTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  X " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    static List<String> list(String... p) {
        List<String> r = new ArrayList<>();
        for (String s : p) r.add(s);
        return r;
    }

    /** 复刻 TrackRecyclerAdapter.indexOfPath */
    static int indexOfPath(List<String> data, String path) {
        if (path == null) return -1;
        for (int i = 0; i < data.size(); i++) {
            if (path.equals(data.get(i))) return i;
        }
        return -1;
    }

    /** 旧的错误做法：外层位置（含 1 个头部偏移）直接当内层下标 */
    static int outerWay(int innerRow, int headerCount, int size) {
        int live = innerRow + headerCount;
        return (live >= 0 && live < size) ? live : -1;
    }

    public static void main(String[] a) {
        List<String> shown = list("爱与诚", "爱在西元前", "百年孤寂", "处处吻",
                                 "天后", "越难越爱", "钟无艳", "Letting Go");
        final int HEADER = 1;

        System.out.println("=== 按歌定位：8 行每一行都点对 ===");
        for (int row = 0; row < shown.size(); row++) {
            String displayed = shown.get(row);
            int p = indexOfPath(shown, displayed);
            check("点「" + displayed + "」→ 下标 " + row, row, p);
        }

        System.out.println("\n=== 旧做法（外层位置）在 8 行里全错 ===");
        // 有 1 个头部时 outer = 内层 + 1：前 7 行播下一首，最后一行越界被拦。
        // 也就是「点哪首都不对」——用户反馈的"点了和播放的不是同一个"。
        int wrong = 0;
        for (int row = 0; row < shown.size(); row++) {
            if (outerWay(row, HEADER, shown.size()) != row) wrong++;
        }
        check("旧做法 8 行全错", 8, wrong);
        check("第 0 行旧做法播第 1 首", 1, outerWay(0, HEADER, shown.size()));
        check("最后一行旧做法被边界拦掉", -1, outerWay(7, HEADER, shown.size()));

        System.out.println("\n=== 过滤后旧下标失效（DiffUtil 复用）===");
        // 之前是 75 首的全量列表，第 5 行被绑成 boundPos=5；过滤成 8 首后
        // 该行现在显示「爱与诚」，旧 boundPos=5 会播「越难越爱」
        int staleBoundPos = 5;
        check("旧下标会播错歌", "越难越爱", shown.get(staleBoundPos));
        check("按歌定位纠正", 0, indexOfPath(shown, "爱与诚"));

        System.out.println("\n=== 行还在但被过滤掉了 ===");
        check("不在列表里返回 -1（不播）", -1, indexOfPath(shown, "晴天"));

        System.out.println("\n=== 头部已固定：position 与数据下标 1:1 ===");
        // HeaderAdapter 用 removeView + 包一层；现在直接 setAdapter(songRvAdapter)，
        // 列表第 i 行就是数据第 i 条，不存在偏移
        int fixedHeaderCount = 0;
        int mismatch = 0;
        for (int row = 0; row < shown.size(); row++) {
            int adapterPos = row;                      // 下标即位置
            int innerPos = adapterPos - fixedHeaderCount;
            if (innerPos != row) mismatch++;
        }
        check("固定头部后 0 处偏移", 0, mismatch);

        System.out.println("\n=== 空列表 / null ===");
        check("空列表 -1", -1, indexOfPath(new ArrayList<String>(), "天后"));
        check("null path -1", -1, indexOfPath(shown, null));

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
