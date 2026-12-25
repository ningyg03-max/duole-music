import com.minis.music.data.MetaReader;

/**
 * content:// 路径 → 人能看的歌名。
 *
 * 用户截图里「上次播放」恢复出来的是：
 *   primary%3AMusic%2F%E9...
 *   %20%E6%9C%B4%E6%A0%91%5B%E6%88%8...
 * 因为 parseName 直接对 URL 编码的 URI 做 lastIndexOf('/') 和分隔符切分。
 */
public class UriNameTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  X " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    public static void main(String[] a) {
        System.out.println("=== decodePath ===");
        check("单个转义", "A", MetaReader.decodePath("%41"));
        check("中文", "爱", MetaReader.decodePath("%E7%88%B1"));
        check("混合", "爱在西元前", MetaReader.decodePath("%E7%88%B1%E5%9C%A8%E8%A5%BF%E5%85%83%E5%89%8D"));
        check("%3A %2F", "primary:Music/a.flac",
                MetaReader.decodePath("primary%3AMusic%2Fa.flac"));
        check("无转义原样返回", "/m/a.flac", MetaReader.decodePath("/m/a.flac"));
        check("null 安全", "", MetaReader.decodePath(null));
        check("不完整转义不崩", "%4", MetaReader.decodePath("%4"));

        System.out.println("\n=== 真实 SAF 路径 ===");
        String uri = "content://com.android.externalstorage.documents/tree/primary%3AMusic"
                + "/document/primary%3AMusic%2F%E7%88%B1%E5%9C%A8%E8%A5%BF%E5%85%83%E5%89%8D"
                + "%20-%20%E5%91%A8%E6%9D%B0%E4%BC%A6%5B%E8%8C%83%E7%89%B9%E8%A5%BF%5D.mp3";
        String[] r = MetaReader.parseName(uri);
        check("歌名", "爱在西元前", r[0]);
        check("歌手", "周杰伦", r[1]);
        check("专辑", "范特西", r[2]);
        check("不再含 %", false, r[0].contains("%"));
        check("不再含 primary", false, r[0].contains("primary"));

        System.out.println("\n=== 回归：普通文件路径不受影响 ===");
        r = MetaReader.parseName("/m/吴哥窟 - 吴雨霏[我本人].flac");
        check("普通路径歌名", "吴哥窟", r[0]);
        check("普通路径歌手", "吴雨霏", r[1]);
        check("普通路径专辑", "我本人", r[2]);

        System.out.println("\n=== 文件名带 % 的情况 ===");
        // 真的有个文件名里带 % 时，解码结果可能不合预期 —— 但不崩就行
        String[] r2 = MetaReader.parseName("/m/100% - 某人.mp3");
        check("不崩且非空", true, r2[0] != null && r2[0].length() > 0);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
