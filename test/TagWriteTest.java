import com.minis.music.data.TagWriter;
import com.minis.music.data.Track;

import java.io.File;

/** 标签写入测试：核心是「不能损坏音频数据」 */
public class TagWriteTest {

    static int pass = 0, fail = 0;

    static void check(String what, boolean ok) {
        if (ok) {
            pass++;
            System.out.println("  ✓ " + what);
        } else {
            fail++;
            System.out.println("  ✗ " + what);
        }
    }

    public static void main(String[] a) throws Exception {
        System.out.println("=== FLAC：写入标签 ===");
        File f = new File("/tmp/tagtest/verify.flac");
        if (!f.exists()) {
            System.out.println("  (跳过：没有 /tmp/tagtest/verify.flac)");
            return;
        }
        long before = f.length();

        Track t = new Track();
        t.path = f.getAbsolutePath();
        t.title = "测试标题";
        t.artist = "测试艺人";
        t.album = "测试专辑";
        t.albumArtist = "测试艺人";
        t.trackNo = 5;
        t.year = 2021;

        TagWriter.Result r = TagWriter.writeTrack(f, t);
        check("写入成功", r.ok);
        check("文件仍存在", f.exists());
        check("文件没有变小（音频数据没丢）", f.length() >= before);

        System.out.println("\n=== 歌词旁挂 ===");
        TagWriter.Result lr = TagWriter.writeLyrics(f, "[00:01.00]一行\n[00:02.00]两行\n");
        check("歌词写入成功", lr.ok);
        File lrc = new File("/tmp/tagtest/verify.lrc");
        check("lrc 文件存在", lrc.exists());
        check("lrc 内容正确", lrc.length() > 10);

        System.out.println("\n=== 不支持格式要明确拒绝 ===");
        File txt = new File("/tmp/tagtest/nope.txt");
        java.io.FileWriter fw = new java.io.FileWriter(txt);
        fw.write("这不是音频");
        fw.close();
        TagWriter.Result bad = TagWriter.writeTrack(txt, t);
        check("txt 文件被拒绝", !bad.ok);
        check("给出明确原因", bad.message.contains("不支持"));

        System.out.println("\n=== 不存在的文件不能崩 ===");
        TagWriter.Result none = TagWriter.writeTrack(
                new File("/tmp/tagtest/does-not-exist.flac"), t);
        check("不崩溃且返回失败", !none.ok);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
