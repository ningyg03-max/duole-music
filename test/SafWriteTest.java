import com.minis.music.data.SafWriter;

/**
 * SAF 写入的路径推导测试。
 *
 * 真实写入要 ContentResolver（沙箱跑不了），但「从音频 URI 推出
 * 同目录、同名的 lrc/jpg 该叫什么」是纯字符串逻辑 —— 这块最容易错，
 * 而且错了会静默写错地方。
 */
public class SafWriteTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    /** 复刻 SafWriter 里 parentOf / baseName 的逻辑（private，测试里重写一份） */
    static String parentOf(String docId) {
        if (docId == null) return null;
        int i = docId.lastIndexOf('/');
        if (i <= 0) return null;
        return docId.substring(0, i);
    }

    static String baseName(String docId) {
        if (docId == null) return "";
        int i = docId.lastIndexOf('/');
        String n = i >= 0 ? docId.substring(i + 1) : docId;
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    public static void main(String[] a) {
        System.out.println("=== 根目录下的文件 ===");
        String id = "primary:Music/晴天.flac";
        check("父目录", "primary:Music", parentOf(id));
        check("basename", "晴天", baseName(id));
        check("lrc 名", "晴天.lrc", baseName(id) + ".lrc");
        check("jpg 名", "晴天.jpg", baseName(id) + ".jpg");

        System.out.println("\n=== 子目录里的文件 ===");
        String id2 = "primary:Music/周杰伦/晴天.flac";
        check("父目录", "primary:Music/周杰伦", parentOf(id2));
        check("basename", "晴天", baseName(id2));

        System.out.println("\n=== 文件名带点号 ===");
        String id3 = "primary:Music/周杰伦 - 晴天 (Live 版).flac";
        check("只去掉最后一段扩展名",
                "周杰伦 - 晴天 (Live 版)", baseName(id3));
        String id4 = "primary:Music/Test.v2.flac";
        check("多个点号", "Test.v2", baseName(id4));

        System.out.println("\n=== 边界：根目录本身 ===");
        check("没有父目录", null, parentOf("primary:Music"));
        // 根目录本身不是文件，baseName 会原样返回 —— 这是对的：
        // 它只会在「给音频找同名 sidecar」时被调用，根目录永远不会走这条路。
        check("根 basename 原样返回", "primary:Music", baseName("primary:Music"));

        System.out.println("\n=== 边界：空与 null ===");
        check("null 父目录", null, parentOf(null));
        check("null basename", "", baseName(null));
        check("空串", "", baseName(""));

        System.out.println("\n=== 无扩展名 ===");
        check("没有点号时返回全名", "noext", baseName("primary:Music/noext"));

        System.out.println("\n=== Result 默认值 ===");
        SafWriter.Result r = new SafWriter.Result();
        check("默认不成功", false, r.ok);
        check("默认空消息", "", r.message);
        check("默认空 uri", "", r.uri);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
