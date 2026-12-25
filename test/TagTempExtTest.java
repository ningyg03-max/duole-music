/**
 * 「临时文件必须保留原扩展名」的回归测试。
 *
 * 真实事故（0.18.2）：SAF 兜底路径把音频复制成 tagw_123.tmp，
 * 再交给 TagWriter 写标签 —— 而 TagWriter 是按**扩展名**分派格式的：
 *   .flac → writeFlac，.mp3 → writeMp3，其他 → "暂不支持写这种格式的标签"
 * 于是整条路径从一开始就不可能成功，用户看到的就是"没有成功"。
 *
 * 教训：按扩展名分派的代码，输入文件名必须保持语义。
 */
public class TagTempExtTest {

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

    /** 复刻 extOf：从 URI 末段取扩展名 */
    static String extOf(String uri) {
        try {
            String u = java.net.URLDecoder.decode(uri, "UTF-8");
            int slash = u.lastIndexOf('/');
            String name = slash >= 0 ? u.substring(slash + 1) : u;
            int dot = name.lastIndexOf('.');
            if (dot > 0 && name.length() - dot <= 6) {
                return name.substring(dot).toLowerCase();
            }
        } catch (Throwable ignored) {}
        return ".bin";
    }

    /** 复刻 TagWriter 的分派 */
    static String route(String fileName) {
        String lower = fileName.toLowerCase();
        if (lower.endsWith(".flac")) return "flac";
        if (lower.endsWith(".mp3")) return "mp3";
        return "unsupported";
    }

    public static void main(String[] a) {
        System.out.println("=== 从真实 SAF URI 取扩展名 ===");
        String flacUri = "content://com.android.externalstorage.documents/tree/primary%3AMusic"
                + "/document/primary%3AMusic%2F%E5%92%8C%E4%BD%A0.flac";
        check("中文文件名 .flac", ".flac", extOf(flacUri));
        check("普通 .mp3", ".mp3", extOf(
                "content://com.android.externalstorage.documents/document/primary%3AMusic%2Fa.mp3"));
        check("大写 .FLAC 转小写", ".flac", extOf(
                "content://media/external/audio/media/1/x.FLAC"));

        System.out.println("\n=== 异常输入不猜（返回 .bin，TagWriter 会明确报不支持）===");
        check("没有扩展名", ".bin", extOf("content://media/external/audio/media/123"));
        check("空串", ".bin", extOf(""));
        check("扩展名过长（不是真扩展名）", ".bin",
                extOf("content://a/b.filenameisverylong"));

        System.out.println("\n=== 修复前：.tmp 会被拒绝 ===");
        check("tagw_1.tmp 无法写标签", "unsupported", route("tagw_1699999999.tmp"));

        System.out.println("=== 修复后：保留扩展名就能正确分派 ===");
        check("tagw_1.flac 走 FLAC 分支", "flac", route("tagw_1699999999.flac"));
        check("tagw_1.mp3 走 MP3 分支", "mp3", route("tagw_1699999999.mp3"));

        System.out.println("\n=== 端到端：URI → 扩展名 → 临时文件 → 分派 ===");
        String tmpName = "tagw_" + System.currentTimeMillis() + extOf(flacUri);
        check("临时文件扩展名正确", true, tmpName.endsWith(".flac"));
        check("能被 TagWriter 接受", "flac", route(tmpName));

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
