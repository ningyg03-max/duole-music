import com.minis.music.data.EmbeddedLyrics;
import com.minis.music.data.LrcParser;
import java.io.File;

public class EmbTest {
    static int pass = 0, fail = 0;
    static void check(String what, boolean ok) {
        if (ok) { pass++; System.out.println("  ✓ " + what); }
        else { fail++; System.out.println("  ✗ " + what); }
    }

    public static void main(String[] a) throws Exception {
        // 需要测试夹具（内嵌歌词的 flac）。没有就明确跳过，
        // 不要当成失败 —— 这些文件是临时造的，换机器就没有了。
        if (!new File("/tmp/embtest/t.flac").isFile()
                || !new File("/var/minis/mounts/Music/晴天.flac").isFile()) {
            System.out.println("(跳过：缺少测试用音频文件)");
            return;
        }
        System.out.println("=== FLAC LYRICS 标签 ===");
        String got = EmbeddedLyrics.read("/tmp/embtest/t.flac");
        check("能读出内嵌歌词", got != null);
        if (got != null) {
            System.out.println("    内容: " + got.trim().replace("\n", " / "));
            check("内容正确", got.contains("测试第一行"));
            LrcParser.Lrc l = LrcParser.parse(got);
            check("能被 LRC 解析成 2 行", l.lines.size() == 2);
            if (l.lines.size() == 2) {
                check("第一行 10000ms", l.lines.get(0).timeMs == 10000);
            }
        }

        System.out.println("\n=== 晴天.flac 有内嵌纯文本歌词（意外发现）===");
        String sun = EmbeddedLyrics.read("/var/minis/mounts/Music/晴天.flac");
        check("能读出纯文本歌词", sun != null && sun.contains("故事的小黃花"));
        check("确实没有时间标签", sun != null && !sun.contains("[00:"));
        LrcParser.Lrc sunLrc = LrcParser.parse(sun);
        check("纯文本不会被误解析成 0 行以外的东西", sunLrc.isEmpty());
        LrcParser.Lrc est = LrcParser.parsePlain(sun, 270000);
        check("parsePlain 能生成伪时间轴", !est.isEmpty());
        check("标记为 estimated", est.estimated);
        check("时间轴递增", est.lines.get(1).timeMs > est.lines.get(0).timeMs);
        System.out.println("    均分后共 " + est.lines.size() + " 行，每行约 "
                + (270000 / Math.max(1, est.lines.size())) + "ms");

        System.out.println("\n=== 异常输入 ===");
        check("null 不崩", EmbeddedLyrics.read(null) == null);
        check("不存在文件不崩", EmbeddedLyrics.read("/nope/x.flac") == null);
        check("非音频文件不崩", EmbeddedLyrics.read("/etc/hostname") == null);
        check("空文件不崩", mkEmpty() != null && EmbeddedLyrics.read(mkEmpty()) == null);

        System.out.println("\n=== load() 优先级 ===");
        // /tmp/embtest/t.flac 旁边没有 .lrc，应该走内嵌
        LrcParser.Lrc l2 = LrcParser.load("/tmp/embtest/t.flac");
        check("load 回退到内嵌", l2 != null && l2.lines.size() == 2);
        // 有 .lrc 的文件优先用 .lrc
        LrcParser.Lrc l3 = LrcParser.load("/var/minis/mounts/Music/晴天.flac");
        check("晴天用旁挂 .lrc", l3 != null && l3.lines.size() == 44);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }

    static String mkEmpty() throws Exception {
        File f = new File("/tmp/embtest/empty.flac");
        if (!f.exists()) f.createNewFile();
        return f.getAbsolutePath();
    }
}
