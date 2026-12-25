import com.minis.music.data.SafWriter;

/**
 * 歌词内容有效性测试。
 *
 * 背景：Android 的 org.json 在值为 JSON null 时，optString 返回**字符串 "null"**
 * （不是空串），导致字面量 "null" 被当成歌词写进了 .lrc 文件（4 字节）。
 * 这些断言把这个坑固定住。
 */
public class NullLyricTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    public static void main(String[] a) {
        System.out.println("=== 字面量 null 必须拒绝 ===");
        check("null 字符串", false, SafWriter.isUsableLyric("null"));
        check("Null 大小写", false, SafWriter.isUsableLyric("Null"));
        check("NULL 全大写", false, SafWriter.isUsableLyric("NULL"));
        check("带空格的 null", false, SafWriter.isUsableLyric("  null  "));
        check("Java null", false, SafWriter.isUsableLyric(null));

        System.out.println("\n=== 空内容与空容器 ===");
        check("空串", false, SafWriter.isUsableLyric(""));
        check("纯空白", false, SafWriter.isUsableLyric("   \n\t  "));
        check("空数组", false, SafWriter.isUsableLyric("[]"));
        check("空对象", false, SafWriter.isUsableLyric("{}"));
        check("太短（<8 字符）", false, SafWriter.isUsableLyric("abc"));

        System.out.println("\n=== 正常歌词必须通过 ===");
        check("带时间轴", true,
                SafWriter.isUsableLyric("[00:01.00]为寂寞的夜空画上一个月亮\n[00:05.00]第二行"));
        check("纯文本多行", true,
                SafWriter.isUsableLyric("第一行歌词\n第二行歌词\n第三行"));
        check("网易云头部", true,
                SafWriter.isUsableLyric("[00:00.000] 作词 : 赵雷\n[00:01.000] 作曲 : 赵雷"));
        check("刚好 8 字符", true, SafWriter.isUsableLyric("12345678"));

        System.out.println("\n=== 边界：7 字符 vs 8 字符 ===");
        check("7 字符拒绝", false, SafWriter.isUsableLyric("1234567"));
        check("8 字符通过", true, SafWriter.isUsableLyric("12345678"));

        System.out.println("\n=== 真实案例：赵雷「画」的正确歌词 ===");
        String real = "[00:00.000] 作词 : 赵雷\n[00:01.000] 作曲 : 赵雷\n"
                + "[00:17.290]为寂寞的夜空画上一个月亮\n[00:22.710]把我画在那月亮下面歌唱";
        check("真实歌词通过", true, SafWriter.isUsableLyric(real));
        check("长度合理", true, real.length() > 50);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
