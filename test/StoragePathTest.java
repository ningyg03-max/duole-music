/**
 * content:// URI → 真实文件路径 的解析规则测试。
 *
 * 这条链路的每一环都可能出错，而且出错的表现很危险：
 * 解析错了 → 会去改「另一个文件」的标签，把正常歌曲的元信息写坏。
 * 所以宁可解析失败返回 null（退回"只存在应用内"），也不能猜。
 */
public class StoragePathTest {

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

    /**
     * 复刻 externalstorage 的 documentId 解析：
     * docId 形如 "primary:Music/爱在西元前.flac"
     */
    static String fromDocId(String docId, String rootPrimary) {
        if (docId == null) return null;
        int colon = docId.indexOf(':');
        if (colon < 0) return null;
        String volume = docId.substring(0, colon);
        String rel = docId.substring(colon + 1);
        String root;
        if ("primary".equalsIgnoreCase(volume)) {
            root = rootPrimary;
        } else if ("home".equalsIgnoreCase(volume)) {
            root = rootPrimary + "/Documents";
        } else {
            root = "/storage/" + volume;
        }
        return root + "/" + rel;
    }

    /**
     * 复刻 MediaStore docId 解析："audio:12345" → 去查数据库要 id=12345
     */
    static String mediaStoreId(String docId) {
        if (docId == null) return null;
        String[] parts = docId.split(":");
        if (parts.length == 2 && "audio".equals(parts[0])) return parts[1];
        return null;
    }

    public static void main(String[] a) {
        final String PRIMARY = "/storage/emulated/0";

        System.out.println("=== 主存储（最常见）===");
        check("普通文件",
                "/storage/emulated/0/Music/晴天 - 周杰伦[叶惠美].flac",
                fromDocId("primary:Music/晴天 - 周杰伦[叶惠美].flac", PRIMARY));
        check("根目录文件", "/storage/emulated/0/a.flac",
                fromDocId("primary:a.flac", PRIMARY));
        check("深层目录", "/storage/emulated/0/Music/周杰伦/范特西/爱在西元前.flac",
                fromDocId("primary:Music/周杰伦/范特西/爱在西元前.flac", PRIMARY));

        System.out.println("\n=== home 卷（指向 Documents）===");
        check("home 卷加 Documents 前缀", "/storage/emulated/0/Documents/music/a.flac",
                fromDocId("home:music/a.flac", PRIMARY));

        System.out.println("\n=== SD 卡 ===");
        check("可移动存储", "/storage/1234-5678/Music/a.flac",
                fromDocId("1234-5678:Music/a.flac", PRIMARY));

        System.out.println("\n=== 异常输入：必须返回 null，不能猜 ===");
        check("没有冒号的 docId", null, fromDocId("primaryMusic/a.flac", PRIMARY));
        check("null", null, fromDocId(null, PRIMARY));
        check("空串", null, fromDocId("", PRIMARY));

        System.out.println("\n=== MediaStore docId ===");
        check("audio 前缀返回 id", "12345", mediaStoreId("audio:12345"));
        check("image 前缀不处理", null, mediaStoreId("image:12345"));
        check("多段不猜", null, mediaStoreId("audio:1:2"));
        check("null", null, mediaStoreId(null));

        System.out.println("\n=== 真实 SAF URI 里的 docId 提取 ===");
        // content://com.android.externalstorage.documents/tree/primary%3AMusic/document/primary%3AMusic%2F...
        String uri = "content://com.android.externalstorage.documents/tree/primary%3AMusic"
                + "/document/primary%3AMusic%2F%E7%88%B1%E5%9C%A8%E8%A5%BF%E5%85%83%E5%89%8D.flac";
        int idx = uri.lastIndexOf("/document/");
        String encoded = uri.substring(idx + "/document/".length());
        // 这里只是提取，解码由系统 API 做（Document/document id 已是解码后的形式）
        check("能切出 document 段", true, encoded.startsWith("primary%3AMusic"));

        System.out.println("\n=== 安全原则：解析失败必须返回 null ===");
        // 路径拼接不能产生 "null/xxx" 这种字符串 —— 那样 new File() 会造出假路径
        String bad = fromDocId(":", PRIMARY);
        check("空相对路径不产生 null/ 前缀", true,
                bad == null || !bad.contains("null"));

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
