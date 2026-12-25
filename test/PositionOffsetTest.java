/**
 * 列表位置偏移测试。
 *
 * 背景：歌曲页用 HeaderAdapter 包了一层，把「大标题 + 搜索框 + 按钮」
 * 作为列表头部一起滚。代价是 holder 记录的 bindingAdapter 变成外层，
 * getBindingAdapterPosition() 返回的位置**含头部偏移**。
 *
 * 后果：搜索结果 8 条时点第 5 行拿到 6，6 < 8 通过边界检查，
 * 播出来的是下一首 —— 用户说的"点了但播的不是选中的那首"。
 */
public class PositionOffsetTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  X " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    /**
     * 复刻 TrackRecyclerAdapter.resolvePosition。
     * boundPos = onBindViewHolder 收到的内层下标（权威）
     * livePos  = getBindingAdapterPosition()（含头部偏移）
     */
    static int resolve(int boundPos, int livePos, int dataSize) {
        if (boundPos >= 0 && boundPos < dataSize) return boundPos;
        return (livePos >= 0 && livePos < dataSize) ? livePos : -1;
    }

    public static void main(String[] a) {
        final int HEADER = 1;
        final int SIZE = 8;      // 搜索结果 8 条

        System.out.println("=== 绑定位置优先（关键修复）===");
        for (int inner = 0; inner < SIZE; inner++) {
            int live = inner + HEADER;                    // 外层位置 = 内层 + 头部数
            int r = resolve(inner, live, SIZE);
            check("点第 " + inner + " 行 → 下标 " + inner, inner, r);
        }

        System.out.println("\n=== 旧实现（优先用 live）会错在哪 ===");
        int inner = 4, live = inner + HEADER;
        int oldWay = (live >= 0 && live < SIZE) ? live : inner;
        check("旧实现返回 5（错，播下一首）", 5, oldWay);
        check("旧实现 != 真实下标", true, oldWay != inner);

        System.out.println("\n=== 边界：最后一行旧实现返回 -1 ===");
        int lastInner = 7, lastLive = 8;                  // 8 不小于 SIZE=8 → 越界
        int oldLast = (lastLive >= 0 && lastLive < SIZE) ? lastLive : lastInner;
        check("旧实现最后一行回退到绑定位置", 7, oldLast);
        check("新实现最后一行", 7, resolve(lastInner, lastLive, SIZE));

        System.out.println("\n=== 数据变少后的回退 ===");
        // 数据显示 3 条，但 holder 还记着旧的 boundPos=7（越界）
        check("越界绑定位置回退到 live", 2, resolve(7, 2, 3));
        check("都越界返回 -1", -1, resolve(7, 9, 3));

        System.out.println("\n=== 空数据 ===");
        check("空列表返回 -1", -1, resolve(0, 1, 0));

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
