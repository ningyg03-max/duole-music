import com.minis.music.net.Chinese;

/**
 * 歌词兜底源的匹配质量测试。
 *
 * 场景：LRCLIB 搜不到（中文歌覆盖不全 / 503 繁忙）时，退到网易云。
 * 但网易云搜索会返回一堆同名翻唱、伴奏、Live，必须严格筛，
 * 否则会把「别人的歌词」写进用户的文件 —— 那比没有歌词更糟。
 *
 * 这里只测打分的**逻辑**（不联网），阈值和 NetFetch.score 一致。
 */
public class LyricFallbackTest {

    static int pass = 0, fail = 0;

    static void check(String what, boolean ok) {
        if (ok) pass++;
        else { fail++; System.out.println("  ✗ " + what); }
    }

    static String norm(String s) {
        if (s == null) return "";
        // 与 NetFetch.norm 一致：先繁转简。
        // 网易云的繁体歌名（鐘無艷 / 謝安琪）必须能对上简体文件名，
        // 否则中文歌会大面积匹配失败。
        String x = Chinese.toSimplified(s).toLowerCase();
        x = x.replaceAll("\\([^)]*\\)|（[^）]*）|\\[[^\\]]*\\]|【[^】]*】", " ");
        x = x.replaceAll("[\\s\\-_.,·、'\"’“”！!?？~&+/]", "");
        return x;
    }

    static double similar(String a, String b) {
        String x = norm(a), y = norm(b);
        if (x.length() == 0 || y.length() == 0) return 0;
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

    /** 复刻 NetFetch.score */
    static double score(String ct, String ca, String title, String artist,
                        boolean wantVersion) {
        boolean hasArtist = artist.length() > 0 && ca != null && ca.length() > 0;
        double st = similar(title, ct);
        double sa = hasArtist ? similar(artist, ca) : 0;
        double s = hasArtist ? 0.62 * st + 0.38 * sa : st;
        if (hasArtist && sa < 0.45) s *= 0.45;
        java.util.regex.Pattern V = java.util.regex.Pattern.compile(
                "(live|伴奏|钢琴|吉他|女声|男声|深情|remix|dj|翻唱|纯音乐|原唱|cover"
                        + "|instrumental|acoustic|demo|slowed|sped up|版)",
                java.util.regex.Pattern.CASE_INSENSITIVE);
        if (!wantVersion && V.matcher(ct == null ? "" : ct).find()) s *= 0.6;
        return s;
    }

    public static void main(String[] a) {
        final double THRESHOLD = 0.6;

        System.out.println("=== 能搜到的两首（用户实际缺歌词的）===");
        double s1 = score("主角", "王菲", "主角", "王菲", false);
        check("王菲《主角》原唱通过门槛 (" + String.format("%.2f", s1) + ")", s1 >= THRESHOLD);

        double s2 = score("钟无艳", "谢安琪", "钟无艳", "谢安琪", false);
        check("谢安琪《钟无艳》原唱通过门槛 (" + String.format("%.2f", s2) + ")", s2 >= THRESHOLD);

        System.out.println("\n=== 必须被挡掉的翻唱 / 同名异曲 ===");
        double c1 = score("主角", "音乐制造机", "主角", "王菲", false);
        check("'王菲 主角 - 音乐制造机' 被挡 (" + String.format("%.2f", c1) + ")", c1 < THRESHOLD);

        double c2 = score("主角", "番茄OST", "主角", "王菲", false);
        check("'主角 - 番茄OST' 被挡 (" + String.format("%.2f", c2) + ")", c2 < THRESHOLD);

        System.out.println("\n=== 版本标签降权 ===");
        double v1 = score("钟无艳 (Live in Hong Kong/ 2009)", "谢安琪", "钟无艳", "谢安琪", false);
        double v2 = score("钟无艳", "谢安琪", "钟无艳", "谢安琪", false);
        check("Live 版分数低于原版", v1 < v2);
        check("但 Live 版仍可能过门槛（同歌手同曲）", v1 >= THRESHOLD);
        System.out.println("    Live=" + String.format("%.2f", v1)
                + "  原版=" + String.format("%.2f", v2));

        System.out.println("\n=== 文件名里就带 Live 时，不该降权 ===");
        double w1 = score("钟无艳 (Live)", "谢安琪", "钟无艳", "谢安琪", true);
        double w2 = score("钟无艳", "谢安琪", "钟无艳", "谢安琪", true);
        check("wantVersion=true 时不降权", Math.abs(w1 - w2) < 0.001);

        System.out.println("\n=== 繁体 / 简体 ===");
        double t1 = score("鐘無艷", "謝安琪", "钟无艳", "谢安琪", false);
        check("繁体歌词标题能匹配 (" + String.format("%.2f", t1) + ")", t1 >= THRESHOLD);

        System.out.println("\n=== 完全不同：必须 0 分 ===");
        double z1 = score("晴天", "周杰伦", "钟无艳", "谢安琪", false);
        check("完全不同的歌被挡 (" + String.format("%.2f", z1) + ")", z1 < THRESHOLD);

        System.out.println("\n=== 缺歌手信息时只用标题 ===");
        double n1 = score("主角", "", "主角", "", false);
        check("无歌手时标题全等 = 1.0", Math.abs(n1 - 1.0) < 0.001);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
