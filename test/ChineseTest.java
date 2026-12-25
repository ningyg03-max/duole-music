import com.minis.music.net.Chinese;

public class ChineseTest {
    static int pass = 0, fail = 0;
    static void check(String what, String expect, String actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) { pass++; System.out.println("  ✓ " + what + " → " + actual); }
        else { fail++; System.out.println("  ✗ " + what + " 期望[" + expect + "] 实际[" + actual + "]"); }
    }
    public static void main(String[] a) {
        System.out.println("=== 繁 → 简 ===");
        check("紅玫瑰", "红玫瑰", Chinese.toSimplified("紅玫瑰"));
        check("囍帖街", "喜帖街", Chinese.toSimplified("囍帖街"));
        check("陳奕迅", "陈奕迅", Chinese.toSimplified("陳奕迅"));
        check("吳雨霏", "吴雨霏", Chinese.toSimplified("吳雨霏"));
        check("謝安琪", "谢安琪", Chinese.toSimplified("謝安琪"));
        check("周杰倫", "周杰伦", Chinese.toSimplified("周杰倫"));
        check("飄著", "飘着", Chinese.toSimplified("飄著"));
        check("富士山下", "富士山下", Chinese.toSimplified("富士山下"));

        System.out.println("\n=== 简 → 繁 ===");
        check("红玫瑰 → 繁", "紅玫瑰", Chinese.toTraditional("红玫瑰"));
        check("陈奕迅 → 繁", "陳奕迅", Chinese.toTraditional("陈奕迅"));
        check("喜帖街 → 繁 不应变囍", "喜帖街", Chinese.toTraditional("喜帖街"));
        check("着 不应反推成 著", "着", Chinese.toSimplified(Chinese.toTraditional("着")));
        check("飘着 → 繁 → 简 保真", "飘着",
                Chinese.toSimplified(Chinese.toTraditional("飘着")));

        System.out.println("\n=== 之前在生成的表里漏掉的字 ===");
        check("与 → 與", "志明與春嬌", Chinese.toTraditional("志明与春娇"));
        check("與 → 与", "志明与春娇", Chinese.toSimplified("志明與春嬌"));
        check("为 → 為", "為了", Chinese.toTraditional("为了"));
        check("声 → 聲", "聲音", Chinese.toTraditional("声音"));
        check("听 → 聽", "聽話", Chinese.toTraditional("听话"));
        check("爱 → 愛", "愛情", Chinese.toTraditional("爱情"));
        check("时间 → 時間", "時間", Chinese.toTraditional("时间"));
        check("难过 → 難過", "難過", Chinese.toTraditional("难过"));

        System.out.println("\n=== 幂等 / 空值 ===");
        String s = Chinese.toSimplified("晴天");
        check("简体再转还是简体", "晴天", Chinese.toSimplified(s));
        check("空串", "", Chinese.toSimplified(""));
        check("null", null, Chinese.toSimplified(null));
        check("纯英文", "abc", Chinese.toSimplified("abc"));

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
