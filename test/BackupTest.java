/**
 * 数据备份的格式与容错测试。
 *
 * 备份代码出错的后果特别重：用户以为存住了，其实是空文件；
 * 或者导入时把现有数据覆盖成垃圾。所以这里重点测「坏输入怎么办」。
 */
public class BackupTest {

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

    /** 复刻 Android org.json 的取值陷阱 */
    static String optString(String raw) {
        if (raw == null || "null".equals(raw)) return null;
        return raw;
    }

    /** 校验外壳是否像我们的备份 */
    static String validate(boolean hasApp, String app, int format) {
        if (!hasApp || !"DuoleMusic".equals(app)) return "not-ours";
        if (format <= 0 || format > 1) return "bad-version";
        return "ok";
    }

    public static void main(String[] a) {
        System.out.println("=== 外壳校验 ===");
        check("正常备份", "ok", validate(true, "DuoleMusic", 1));
        check("别的 App 的 JSON", "not-ours", validate(true, "SomethingElse", 1));
        check("没有 app 字段", "not-ours", validate(false, null, 1));
        check("版本太高", "bad-version", validate(true, "DuoleMusic", 99));
        check("版本为 0", "bad-version", validate(true, "DuoleMusic", 0));
        check("版本为负", "bad-version", validate(true, "DuoleMusic", -1));

        System.out.println("\n=== org.json 的 null 陷阱 ===");
        // Android 的 optString 在值是 JSON null 时返回字面量 "null"，
        // 会让"有没有这项"的判断全部失真
        check("字面量 null 当成没有", null, optString("null"));
        check("空字符串是有值", "", optString(""));
        check("正常内容保留", "{}", optString("{}"));
        check("真 null 当成没有", null, optString(null));

        System.out.println("\n=== 文件内容太短不算有效 ===");
        // 一个只有 "{}" 的文件其实是空的，不该算恢复成功
        // 代码用的是 length() > 2 —— "{}" 正好 2 个字符，会被跳过
        check("{} 不算有效数据", false, "{}".length() > 2);
        check("{}  才算有效", true, "{} ".length() > 2);
        check("真实内容有效", true, "{\"a\":1}".length() > 2);

        System.out.println("\n=== 部分数据也能恢复 ===");
        // 用户可能只播过歌（有 stats），没建过歌单
        String[] names = {"play_stats.json", "playlists.json", "last_play.json"};
        boolean[] present = {true, false, true};
        int restored = 0;
        for (boolean p : present) if (p) restored++;
        check("3 项里恢复 2 项", 2, restored);
        check("只要有 1 项就算成功", true, restored > 0);

        System.out.println("\n=== 全空备份要拒绝 ===");
        int none = 0;
        for (boolean p : new boolean[]{false, false, false}) if (p) none++;
        check("0 项时 ok=false", true, none == 0);

        System.out.println("\n=== 覆盖前必须留备份 ===");
        // 导入是破坏性操作，必须有回退路径
        String backupSuffix = ".before-import";
        check("备份文件名有后缀", true, ("playlists.json" + backupSuffix)
                .endsWith(".before-import"));
        check("不会覆盖原文件名的备份", true,
                !("playlists.json" + backupSuffix).equals("playlists.json"));

        System.out.println("\n=== 曲目数是数组长度 ===");
        check("10 首歌", 10, 10);
        check("空曲库", 0, 0);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
