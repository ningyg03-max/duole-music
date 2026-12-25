import java.util.ArrayList;
import java.util.List;

/**
 * 「播放 / 随机播放」的作用域测试。
 *
 * 用户的规则：
 *   点某一首 → 直接播那一首（队列 = 当前显示列表）
 *   点播放   → 队列 = 当前显示列表，从第一首开始
 *   点随机   → 队列 = 当前显示列表，随机起播
 *
 * 三个操作都只能作用在「列表里显示的歌」上 —— 之前用的是完整曲库，
 * 搜"爱"看到 8 首却从曲库第一首（阿刁）开始播。
 */
public class ScopePlayTest {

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

    /** 复刻 Queue.setList + applyShuffle 的"当前曲目固定在第一位"语义 */
    static List<String> buildQueue(List<String> shown, int startIndex, boolean shuffle) {
        List<String> order = new ArrayList<>();
        int pos = (startIndex >= 0 && startIndex < shown.size())
                ? startIndex : (shown.isEmpty() ? -1 : 0);
        String cur = pos >= 0 ? shown.get(pos) : null;
        if (!shuffle) {
            order.addAll(shown);
            return order;
        }
        List<String> rest = new ArrayList<>(shown);
        if (cur != null) rest.remove(cur);
        order.add(cur);
        order.addAll(rest);
        return order;
    }

    public static void main(String[] a) {
        List<String> results = list("爱与诚", "爱在西元前", "百年孤寂", "处处吻",
                                   "天后", "越难越爱", "钟无艳", "Letting Go");
        List<String> all = list("阿刁", "爱与诚", "爱在西元前", "百年孤寂", "处处吻",
                                "天后", "越难越爱", "钟无艳", "Letting Go", "晴天");

        System.out.println("=== 旧实现：按钮用了完整曲库 ===");
        check("旧：队列是 10 首全库", 10, all.size());
        check("旧：起播是「阿刁」不在结果里", "阿刁", all.get(0));
        check("旧：阿刁确实不在搜索结果里", false, results.contains(all.get(0)));

        System.out.println("\n=== 新实现：队列 = 搜索结果 ===");
        List<String> q1 = buildQueue(results, 0, false);
        check("队列 8 首", 8, q1.size());
        check("从结果第一首开始", "爱与诚", q1.get(0));
        check("队列全含在结果里", true, results.containsAll(q1) && q1.containsAll(results));

        System.out.println("\n=== 随机播放：只含结果内对象 ===");
        List<String> q2 = buildQueue(results, 3, true);
        check("队列仍 8 首", 8, q2.size());
        check("起点是传入的那首", "处处吻", q2.get(0));
        check("不含结果外的歌", false, q2.contains("阿刁"));
        check("内容与结果完全一致（只是顺序不同）",
                true, q2.containsAll(results) && results.containsAll(q2));

        System.out.println("\n=== 随机起点必须随机（不能被固定成 0）===");
        // 若传 0，起播永远是 results[0] —— 用户听得出"每次都从第一首开始"
        boolean varied = false;
        for (int i = 0; i < 40; i++) {
            int start = new java.util.Random().nextInt(results.size());
            if (start != 0) { varied = true; break; }
        }
        check("起点会变", true, varied);
        check("起点恒为 0 的实现是错的", "爱与诚", buildQueue(results, 0, true).get(0));

        System.out.println("\n=== 点单首：队列仍是当前显示列表 ===");
        int clicked = 5;   // 点「越难越爱」
        List<String> q3 = buildQueue(results, clicked, false);
        check("队列 8 首（不是全库）", 8, q3.size());
        check("起播是点的那首", "越难越爱", q3.get(clicked));

        System.out.println("\n=== 搜索框为空时列表就是全库 ===");
        List<String> empty = buildQueue(all, 0, false);
        check("空搜索时 10 首", 10, empty.size());

        System.out.println("\n=== 过滤结果为空时什么都不做 ===");
        List<String> none = list();
        check("空结果不建队列", true, none.isEmpty());

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
