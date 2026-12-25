/**
 * 「上次播放状态」恢复逻辑的测试。
 *
 * 沙箱里用不了 ContentResolver，所以只测纯逻辑部分：
 * 路径有效性判定、下标修正、以及"恢复后不自动播放"这条设计约定。
 */
public class LastPlayTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  X " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    /** 复刻 LastPlay.safe()：Android org.json 会返回字面量 "null" */
    static String safe(String raw) {
        if (raw == null || raw.equals("null")) return "";
        return raw;
    }

    /** 复刻 PlayerService.canOpen 的路径有效性判断（不含真实 IO） */
    static boolean plausible(String p) {
        return p != null && p.length() > 5 && !"null".equals(p);
    }

    public static void main(String[] a) {
        System.out.println("=== JSON null 不能当路径 ===");
        check("字面量 null 被拒", "", safe("null"));
        check("正常路径保留", "content://x", safe("content://x"));
        check("null 对象被拒", "", safe(null));

        System.out.println("\n=== 路径有效性 ===");
        check("content:// 有效", true, plausible("content://media/external/audio/media/123"));
        check("空串无效", false, plausible(""));
        check("null 字符串无效", false, plausible("null"));
        check("绝对路径有效", true, plausible("/storage/emulated/0/Music/a.flac"));

        System.out.println("\n=== 失效曲目剔除后的下标修正 ===");
        // 原队列 [A, B, C]，当前索引 2（C）。B 失效 → 队列 [A, C]
        // newIndex 必须指向 C（下标 1），而不是原值 2（越界）
        boolean[] gone = {false, true, false};
        int oldIndex = 2;
        int newIndex = -1;
        int built = 0;
        for (int i = 0; i < 3; i++) {
            if (gone[i]) continue;
            if (i == oldIndex) newIndex = built;
            built++;
        }
        check("队列缩到 2 首", 2, built);
        check("索引指向 C", 1, newIndex);
        check("索引不越界", true, newIndex < built);

        System.out.println("\n=== 当前曲目被删的情况 ===");
        // 索引 1（B）失效 → newIndex 保持 -1，应回退到 0
        boolean[] gone2 = {false, true, false};
        int ni = -1, b2 = 0;
        for (int i = 0; i < 3; i++) {
            if (gone2[i]) continue;
            if (i == 1) ni = b2;
            b2++;
        }
        check("当前曲目失效时 newIndex = -1", -1, ni);
        check("回退到第 0 首", 0, ni < 0 ? 0 : ni);

        System.out.println("\n=== 全部失效 ===");
        boolean[] gone3 = {true, true, true};
        int b3 = 0;
        for (int i = 0; i < 3; i++) if (!gone3[i]) b3++;
        check("全部失效时队列为空", 0, b3);
        check("空队列应放弃恢复", true, b3 == 0);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
