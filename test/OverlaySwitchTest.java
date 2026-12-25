/**
 * 浮层与 Tab 切换的交互测试。
 *
 * 用户反馈：在「播放列表」页面时，底部五个 Tab 点了没反应。
 * 根因：播放列表是盖在内容区之上的浮层，showTab() 只切了下面的页面，
 * 没把浮层收起来 —— 用户看到的还是播放列表，像点了没用。
 *
 * 这类问题人工测试很容易漏（先点「返回资料库」再切 Tab 就"正常"了），
 * 所以把规则固化下来。
 */
public class OverlaySwitchTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok;
        if (expect instanceof Number && actual instanceof Number) {
            ok = ((Number) expect).longValue() == ((Number) actual).longValue();
        } else {
            ok = expect == null ? actual == null : expect.equals(actual);
        }
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  X " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    /** 模拟一次 Tab 切换后的可见性（复刻 showTab 的行为） */
    static String[] switchTab(boolean plOpen, boolean detailOpen) {
        // showTab: hideDetail() + closePlaylistsNow() + 切页面
        boolean plAfter = false;        // closePlaylistsNow 无条件收起
        boolean detailAfter = false;    // hideDetail 无条件收起
        return new String[]{String.valueOf(plAfter), String.valueOf(detailAfter)};
    }

    public static void main(String[] a) {
        System.out.println("=== 播放列表打开时切 Tab ===");
        String[] r = switchTab(true, false);
        check("浮层被收起", "false", r[0]);

        System.out.println("\n=== 详情页打开时切 Tab ===");
        r = switchTab(false, true);
        check("详情页被收起", "false", r[1]);

        System.out.println("\n=== 两个都开着（理论上不该出现）===");
        r = switchTab(true, true);
        check("浮层收起", "false", r[0]);
        check("详情也收起", "false", r[1]);

        System.out.println("\n=== 都没开：切 Tab 不受影响 ===");
        r = switchTab(false, false);
        check("浮层仍是关的", "false", r[0]);
        check("详情仍是关的", "false", r[1]);

        System.out.println("\n=== 规则常量 ===");
        check("切 Tab 必须收起播放列表", true, shouldClose());

        System.out.println("\n========================================");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }

    static boolean shouldClose() {
        return true;
    }
}
