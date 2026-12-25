import com.minis.music.net.Chinese;
import com.minis.music.net.NetFetch;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * 「按歌名找艺人」的打分逻辑测试。
 *
 * 这块改错过两次：
 *   1. 时长精确匹配时还按版本标签降权 → 标了 (Live) 的正确录音被压下去
 *   2. 重复命中用 c.score 做 max → 加成自乘，分数指数膨胀，翻唱刷分
 * 所以核心公式抽成纯函数在这里锁住。
 */
public class ArtistPickTest {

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
        System.out.println("=== 时长是强信号 ===");
        // 歌名完全相同，时长差 0 秒
        checkNear("差 0 秒 → +0.90", 1.90, NetFetch.scoreOne(1.0, 259, 259, false, false), 0.01);
        checkNear("差 1 秒 → +0.90", 1.90, NetFetch.scoreOne(1.0, 260, 259, false, false), 0.01);
        checkNear("差 3 秒 → +0.65", 1.65, NetFetch.scoreOne(1.0, 262, 259, false, false), 0.01);
        checkNear("差 6 秒 → +0.30", 1.30, NetFetch.scoreOne(1.0, 265, 259, false, false), 0.01);
        checkNear("差 12 秒 → +0.08", 1.08, NetFetch.scoreOne(1.0, 271, 259, false, false), 0.01);
        // 差 45 秒以上，明显不是同一版本
        checkNear("差 45 秒 → -0.55", 0.45, NetFetch.scoreOne(1.0, 304, 259, false, false), 0.01);

        System.out.println("\n=== 版本标签只在时长对不上时降权 ===");
        // 时长完全对上：即便是 (Live) 也不降权（iTunes 常把正式版标成 Live）
        checkNear("时长对上 + 版本标签 → 不降权", 1.90,
                NetFetch.scoreOne(1.0, 229, 229, true, false), 0.01);
        // 时长差得远：版本标签要降权
        checkNear("时长差 12 秒 + 版本标签 → 降权", 0.594,
                NetFetch.scoreOne(1.0, 271, 259, true, false), 0.01);
        checkNear("时长未知 + 版本标签 → 降权", 0.55,
                NetFetch.scoreOne(1.0, 0, 259, true, false), 0.01);

        System.out.println("\n=== 曲库已有艺人 → 大幅加分 ===");
        checkNear("在曲库里 +1.5", 3.40, NetFetch.scoreOne(1.0, 259, 259, false, true), 0.01);
        // 这正是「红玫瑰」那个案例：全球发行翻唱 2.30 vs 曲库已有原唱 3.40
        double cover = NetFetch.scoreOne(1.0, 240, 240, false, false) + NetFetch.regionBonus(3);
        double original = NetFetch.scoreOne(1.0, 239, 240, false, true) + NetFetch.regionBonus(2);
        System.out.printf("    翻唱(3区)=%.2f  原唱(曲库已有,2区)=%.2f%n", cover, original);
        check("曲库一致性胜过地区数量", true, original > cover);

        System.out.println("\n=== 重复命中不能自乘 ===");
        // 一个翻唱者发了 3 个版本，原始分都是 0.55，最终不应超过 0.55+0.18
        checkNear("hits=1", 0.55, NetFetch.aggregate(0.55, 1), 0.01);
        checkNear("hits=2", 0.61, NetFetch.aggregate(0.55, 2), 0.01);
        checkNear("hits=3", 0.67, NetFetch.aggregate(0.55, 3), 0.01);
        checkNear("hits=9 有上限", 0.73, NetFetch.aggregate(0.55, 9), 0.01);
        // 关键：多版本刷分的上限必须低于「一次时长精确命中」
        check("刷 9 个版本也压不过一次精确时长命中", true,
                NetFetch.aggregate(0.55, 9) < NetFetch.scoreOne(1.0, 259, 259, false, false));

        System.out.println("\n=== 跨地区加成不能太强 ===");
        checkNear("1 区", 0.0, NetFetch.regionBonus(1), 0.001);
        checkNear("2 区", 0.12, NetFetch.regionBonus(2), 0.001);
        checkNear("3 区", 0.22, NetFetch.regionBonus(3), 0.001);
        checkNear("5 区封顶", 0.22, NetFetch.regionBonus(5), 0.001);

        System.out.println("\n=== 版本后缀剥离 ===");
        check("(Live)", "够钟", NetFetch.stripVersionTags("够钟 (Live)"));
        check("【伴奏】", "晴天", NetFetch.stripVersionTags("晴天【伴奏】"));
        check("[女声版]", "红玫瑰", NetFetch.stripVersionTags("红玫瑰[女声版]"));
        check("（深情版）", "晴天", NetFetch.stripVersionTags("晴天（深情版）"));
        check("没有后缀不变", "富士山下", NetFetch.stripVersionTags("富士山下"));
        check("剥完为空则保留原串", "(Live)", NetFetch.stripVersionTags("(Live)"));

        System.out.println("\n=== 曲库艺人匹配（繁简 / 别名） ===");
        Set<String> known = new HashSet<>(Arrays.asList("陈奕迅", "周杰伦", "宋冬野"));
        check("繁体候选匹配简体曲库", true, NetFetch.matchesKnown("陳奕迅", known));
        check("简体对简体", true, NetFetch.matchesKnown("周杰伦", known));
        check("繁体对繁体曲库", true,
                NetFetch.matchesKnown("宋冬野", new HashSet<>(Arrays.asList("宋冬野"))));
        check("无关艺人不匹配", false, NetFetch.matchesKnown("Lily Peach Wang", known));
        check("空串不匹配", false, NetFetch.matchesKnown("", known));
        check("null 不匹配", false, NetFetch.matchesKnown(null, known));
        check("带别名的串能匹配", true,
                NetFetch.matchesKnown("陈奕迅 Eason Chan", known));
        check("曲库为空不崩", false, NetFetch.matchesKnown("陈奕迅", new HashSet<String>()));
        check("known 为 null 不崩", false, NetFetch.matchesKnown("陈奕迅", null));

        System.out.println("\n=== 组合场景：真实曲库的 8 首歌 ===");
        // 模拟三种典型情况，确认排序不会被翻唱抢走
        Object[][] cases = {
            // {歌名相似度, 候选时长, 本地时长, 是版本, 曲库已有, 跨区数, 说明, 期望胜出}
            {1.0, 259, 259, false, true, 2, "富士山下/陈奕迅", true},
            {1.0, 240, 240, false, false, 3, "红玫瑰/翻唱", false},
            {0.85, 186, 229, false, false, 1, "够钟/无关歌曲", false},
        };
        // 自动采用门槛 2.5：必须「时长精确对上 + 曲库已有该艺人」量级的证据。
        // 全球发行的翻唱能到 2.1，所以 2.0 太低 —— 填错比不填更糟。
        double AUTO = 2.5;
        for (Object[] c : cases) {
            double sc = NetFetch.scoreOne((Double) c[0], (Integer) c[1], (Integer) c[2],
                    (Boolean) c[3], (Boolean) c[4]) + NetFetch.regionBonus((Integer) c[5]);
            boolean strong = sc >= AUTO;
            System.out.printf("    %-22s score=%.2f  %s%n", c[6], sc,
                    strong ? "可自动采用" : "需人工确认");
            check(c[6] + " 判定", c[7], strong);
        }

        System.out.println("\n=== 门槛校验：翻唱不能混进自动采用 ===");
        double coverScore = NetFetch.scoreOne(1.0, 240, 240, false, false)
                + NetFetch.regionBonus(3);
        System.out.printf("    全球发行翻唱 = %.2f（门槛 %.1f）%n", coverScore, AUTO);
        check("翻唱不应自动采用", true, coverScore < AUTO);
        double originalInLib = NetFetch.scoreOne(1.0, 239, 240, false, true)
                + NetFetch.regionBonus(2);
        System.out.printf("    曲库已有的原唱 = %.2f%n", originalInLib);
        check("曲库已有的原唱应自动采用", true, originalInLib >= AUTO);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
