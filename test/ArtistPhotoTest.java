/**
 * 歌手写真兜底的打分逻辑测试。
 *
 * 兜底场景：专辑封面搜不到 → 用歌手名查写真。
 * 关键是不能把**别人的照片**当成本歌手的 —— 门槛不严就会张冠李戴。
 *
 * 打分部分（similar / 门槛判定）是纯逻辑，可以在 JVM 跑。
 */
import com.minis.music.net.Chinese;

public class ArtistPhotoTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    /** 复刻 NetFetch.similar */
    static double similar(String a, String b) {
        String x = norm(a), y = norm(b);
        if (x.isEmpty() || y.isEmpty()) return 0;
        if (x.equals(y)) return 1.0;
        if (x.contains(y) || y.contains(x)) return 0.85;
        if (x.length() < 2 || y.length() < 2) return 0;
        java.util.Set<String> ga = new java.util.HashSet<>();
        java.util.Set<String> gb = new java.util.HashSet<>();
        for (int i = 0; i + 1 < x.length(); i++) ga.add(x.substring(i, i + 2));
        for (int i = 0; i + 1 < y.length(); i++) gb.add(y.substring(i, i + 2));
        if (ga.isEmpty() || gb.isEmpty()) return 0;
        int inter = 0;
        for (String g : ga) if (gb.contains(g)) inter++;
        return 2.0 * inter / (ga.size() + gb.size());
    }

    static String norm(String s) {
        if (s == null) return "";
        // 与 NetFetch.norm 一致：先繁转简，否则「陈奕迅」和「陳奕迅」匹配不上
        String x = Chinese.toSimplified(s).toLowerCase();
        x = x.replaceAll("\\([^)]*\\)|（[^）]*）|\\[[^\\]]*\\]|【[^】]*】", " ");
        x = x.replaceAll("[\\s\\-_.,·、'\"’“”！!?？~&+/]", "");
        return x;
    }

    public static void main(String[] a) {
        System.out.println("=== 完全匹配 ===");
        check("陈奕迅 = 陈奕迅", 1.0, similar("陈奕迅", "陈奕迅"));
        check("Eason Chan = eason chan", 1.0, similar("Eason Chan", "eason chan"));

        System.out.println("\n=== 包含关系（0.85）===");
        check("陈奕迅 Eason Chan 含 陈奕迅", 0.85, similar("陈奕迅", "陈奕迅 Eason Chan"));
        check("括号被去掉后变成相等", 1.0, similar("五月天", "五月天 (Mayday)"));

        System.out.println("\n=== 不同歌手：必须低于门槛 0.6 ===");
        // 如果这两个被判高分，就会把别人照片用上 —— 最严重的问题
        check("陈奕迅 vs 陈柏宇 低分", true, similar("陈奕迅", "陈柏宇") < 0.6);
        check("周杰伦 vs 周柏豪 低分", true, similar("周杰伦", "周柏豪") < 0.6);
        check("陈奕迅 vs 张学友 低分", true, similar("陈奕迅", "张学友") < 0.6);
        check("五月天 vs 五月天（翻唱版）通过", true,
                similar("五月天", "五月天（翻唱版）") >= 0.6);

        System.out.println("\n=== 门槛判定（NetFetch 用 0.6）===");
        double threshold = 0.6;
        String[][] cases = {
                {"陈奕迅", "陈奕迅", "same"},
                {"陈奕迅", "陳奕迅", "trad"},           // 繁体不算同一串，靠 bigram
                {"Eason Chan", "Eason Chan", "same"},
                {"周杰伦", "蔡依林", "diff"},
        };
        for (String[] c : cases) {
            double sc = similar(c[0], c[1]);
            boolean accept = sc >= threshold;
            boolean expect = !"diff".equals(c[2]);
            check(c[0] + " vs " + c[1] + " (" + c[2] + ")", expect, accept);
        }

        System.out.println("\n=== 边界 ===");
        check("空串返回 0", 0.0, similar("", "陈奕迅"));
        check("null 返回 0", 0.0, similar(null, "陈奕迅"));
        check("单字被包含算 0.85", 0.85, similar("陈", "陈奕迅"));

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
