import com.minis.music.data.LrcParser;

/** LRC 解析与查找测试（纯字符串，不碰 Android） */
public class LrcTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    static void checkNear(String what, int expect, int actual, int tol) {
        if (Math.abs(expect - actual) <= tol) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望约" + expect + " 实际" + actual);
        }
    }

    public static void main(String[] a) {
        System.out.println("=== 基本格式 ===");
        LrcParser.Lrc l = LrcParser.parse(
                "[ti:晴天]\n[ar:周杰伦]\n[al:叶惠美]\n"
                        + "[00:29.30]故事的小黄花\n"
                        + "[00:32.77]从出生那年就飘着\n");
        check("行数", 2, l.lines.size());
        check("ti", "晴天", l.title);
        check("ar", "周杰伦", l.artist);
        check("al", "叶惠美", l.album);
        check("第0行时间", 29300, l.lines.get(0).timeMs);
        check("第0行文本", "故事的小黄花", l.lines.get(0).text);
        check("第1行时间", 32770, l.lines.get(1).timeMs);

        System.out.println("\n=== 各种时间格式 ===");
        l = LrcParser.parse("[00:01]a\n[00:02.5]b\n[00:03.25]c\n[00:04.250]d\n"
                + "[00:05:50]e\n[01:00]f\n");
        check("[mm:ss] 1s", 1000, l.lines.get(0).timeMs);
        check("[mm:ss.x] 2.5s", 2500, l.lines.get(1).timeMs);
        check("[mm:ss.xx] 3.25s", 3250, l.lines.get(2).timeMs);
        check("[mm:ss.xxx] 4.250s", 4250, l.lines.get(3).timeMs);
        check("[mm:ss:xx] 5.50s", 5500, l.lines.get(4).timeMs);
        check("[mm:ss] 60s", 60000, l.lines.get(5).timeMs);

        System.out.println("\n=== 一行多时间标签 ===");
        l = LrcParser.parse("[00:10][01:20][02:30]副歌\n");
        check("克隆成 3 行", 3, l.lines.size());
        check("第1个时间", 10000, l.lines.get(0).timeMs);
        check("第2个时间", 80000, l.lines.get(1).timeMs);
        check("第3个时间", 150000, l.lines.get(2).timeMs);
        check("文本都一样", "副歌", l.lines.get(2).text);

        System.out.println("\n=== offset ===");
        l = LrcParser.parse("[offset:+500]\n[00:10]a\n[00:20]b\n");
        check("offset 值", 500, l.offsetMs);
        // [offset:+500] = 歌词提前 500ms，所以行时间 10000 的行在播放到 9500 时就该出现
        check("offset 生效（9500 已到第0行）", 0, l.indexAt(9500));
        check("offset 边界（9400 还未到）", -1, l.indexAt(9400));
        check("offset 后一行（19600 已到第1行）", 1, l.indexAt(19600));
        check("offset 前一瞬间仍在第0行", 0, l.indexAt(19400));

        System.out.println("\n=== 二分查找 ===");
        l = LrcParser.parse("[00:00]a\n[00:10]b\n[00:20]c\n[00:30]d\n");
        check("早于第一行", -1, l.indexAt(-100));
        check("正好第0行", 0, l.indexAt(0));
        check("第0行区间内", 0, l.indexAt(9999));
        check("正好第1行", 1, l.indexAt(10000));
        check("第2行区间内", 2, l.indexAt(25500));
        check("最后一行之后", 3, l.indexAt(999999));

        System.out.println("\n=== 空行与纯时间行 ===");
        l = LrcParser.parse("[00:10]a\n[00:20]\n[00:30]b\n");
        check("保留空文本行", 3, l.lines.size());
        check("空文本", "", l.lines.get(1).text);

        System.out.println("\n=== 乱序输入按时间排序 ===");
        l = LrcParser.parse("[00:30]c\n[00:10]a\n[00:20]b\n");
        check("排序后第0行", "a", l.lines.get(0).text);
        check("排序后第2行", "c", l.lines.get(2).text);

        System.out.println("\n=== 脏数据不崩 ===");
        check("空字符串", 0, LrcParser.parse("").lines.size());
        check("null", 0, LrcParser.parse(null).lines.size());
        check("纯文本无标签", 0, LrcParser.parse("这行没有时间标签\n另一行也没有").lines.size());
        check("只有元信息", 0, LrcParser.parse("[ti:x]\n[ar:y]").lines.size());
        check("未闭合标签", 0, LrcParser.parse("[00:10").lines.size());
        check("非法数字", 0, LrcParser.parse("[ab:cd]x").lines.size());
        // 行首空格 + BOM
        LrcParser.Lrc bom = LrcParser.parse("\uFEFF[00:05]带 BOM 的行\n");
        check("BOM 被剥离", 1, bom.lines.size());
        check("BOM 后时间正确", 5000, bom.lines.get(0).timeMs);
        check("BOM 后文本正确", "带 BOM 的行", bom.lines.get(0).text);

        System.out.println("\n=== 编码嗅探 ===");
        String cn = "[00:10]故事的小黄花";
        byte[] utf8 = cn.getBytes(java.nio.charset.Charset.forName("UTF-8"));
        check("UTF-8 解码", cn, LrcParser.decode(utf8));
        try {
            byte[] gbk = cn.getBytes(java.nio.charset.Charset.forName("GBK"));
            check("GBK 解码", cn, LrcParser.decode(gbk));
        } catch (Exception e) {
            System.out.println("  (当前 JVM 不支持 GBK，跳过)");
        }
        byte[] bomBytes = new byte[utf8.length + 3];
        bomBytes[0] = (byte) 0xEF; bomBytes[1] = (byte) 0xBB; bomBytes[2] = (byte) 0xBF;
        System.arraycopy(utf8, 0, bomBytes, 3, utf8.length);
        check("带 BOM 的 UTF-8", cn, LrcParser.decode(bomBytes));

        System.out.println("\n=== 间奏与多空行合并 ===");
        l = LrcParser.parse("[00:00]a\n[00:05]   \n[00:10]b\n");
        check("空白文本被 trim 成空串", "", l.lines.get(1).text);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
