import com.minis.music.data.MetaReader;
import com.minis.music.data.Track;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** 纯逻辑测试：拿用户真实的 11 个文件名验证解析 + 全库投票 */
public class ParseTest {

    static int pass = 0, fail = 0;

    static void check(String what, String expect, String actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) {
            pass++;
        } else {
            fail++;
            System.out.println("  ✗ " + what + "\n      期望 [" + expect + "] 实际 [" + actual + "]");
        }
    }

    public static void main(String[] args) throws Exception {
        // 用户 /storage/emulated/0/Music 下的真实文件名
        String[] files = {
                "/m/你瞒我瞒.flac",
                "/m/吴哥窟 - 吴雨霏[我本人].flac",
                "/m/喜帖街 - 谢安琪[Binary].flac",
                "/m/够钟.flac",
                "/m/安和桥 - 宋冬野[安和桥北].flac",
                "/m/富士山下 - 陈奕迅[What's Going On…_].flac",
                "/m/志明与春娇.flac",
                "/m/晴天.flac",
                "/m/海屿你 - 马也_Crabbit[海屿你].flac",
                "/m/红玫瑰 - 陈奕迅[认了吧].flac",
                "/m/郭源潮 - 宋冬野[郭源潮].flac",
                // 边界
                "/m/01 - 海底.mp3",
                "/m/03. 稻香.flac",
                "/m/Taylor Swift - Blank Space.m4a",
                "/m/aespa - Whiplash (Official Audio).mp3",
        };

        System.out.println("=== parseName ===");
        for (String f : files) {
            String[] r = MetaReader.parseName(f);
            System.out.println(String.format("  %-52s -> 左[%s] 右[%s] 专辑[%s] 轨[%s]",
                    f.substring(3), r[0], r[1], r[2], r[3]));
        }

        // 逐项断言
        String[] r;

        r = MetaReader.parseName("/m/吴哥窟 - 吴雨霏[我本人].flac");
        check("吴哥窟 左", "吴哥窟", r[0]);
        check("吴哥窟 右", "吴雨霏", r[1]);
        check("吴哥窟 专辑", "我本人", r[2]);

        r = MetaReader.parseName("/m/你瞒我瞒.flac");
        check("无分隔 左", "你瞒我瞒", r[0]);
        check("无分隔 右为空", "", r[1]);

        r = MetaReader.parseName("/m/01 - 海底.mp3");
        check("轨道号剥离后 左", "海底", r[0]);
        check("轨道号", "1", r[3]);

        r = MetaReader.parseName("/m/03. 稻香.flac");
        check("03. 剥离 左", "稻香", r[0]);
        check("03. 轨道号", "3", r[3]);

        r = MetaReader.parseName("/m/富士山下 - 陈奕迅[What's Going On…_].flac");
        check("带空格专辑 左", "富士山下", r[0]);
        check("带空格专辑 右", "陈奕迅", r[1]);

        r = MetaReader.parseName("/m/Taylor Swift - Blank Space.m4a");
        check("英文 左", "Taylor Swift", r[0]);
        check("英文 右", "Blank Space", r[1]);

        r = MetaReader.parseName("/m/aespa - Whiplash (Official Audio).mp3");
        check("括号当专辑 专辑", "Official Audio", r[2]);
        check("括号当专辑 左", "aespa", r[0]);

        // ---------- 全库投票 ----------
        System.out.println("\n=== resolveNames（全库词频投票，右边当艺人）===");
        List<Track> need = new ArrayList<>();
        for (String f : files) {
            if (f.contains("晴天") || f.contains("够钟") || f.contains("志明")
                    || f.contains("你瞒我瞒")) continue;   // 模拟《晴天》有标签的情况
            String[] p = MetaReader.parseName(f);
            Track t = new Track();
            t.path = f;
            t.rawLeft = p[0];
            t.rawRight = p[1];
            t.album = p[2];
            need.add(t);
        }
        java.util.Set<String> tagged = new java.util.HashSet<>();
        tagged.add("周杰伦");                      // 晴天.flac 的真实 tag
        Method m = Class.forName("com.minis.music.data.Scanner")
                .getDeclaredMethod("resolveNames", List.class, java.util.Set.class);
        m.setAccessible(true);
        m.invoke(null, need, tagged);

        for (Track t : need) {
            System.out.println(String.format("  %-46s -> 歌名[%s] 艺人[%s]",
                    t.nameOnly(), t.title, t.artist));
        }

        Track wgk = find(need, "吴哥窟");
        check("吴哥窟 歌名", "吴哥窟", wgk.title);
        check("吴哥窟 艺人", "吴雨霏", wgk.artist);
        check("吴哥窟 专辑保留", "我本人", wgk.album);

        Track ahq = find(need, "安和桥");
        check("安和桥 歌名", "安和桥", ahq.title);
        check("安和桥 艺人", "宋冬野", ahq.artist);

        Track gyc = find(need, "郭源潮");
        check("郭源潮 歌名", "郭源潮", gyc.title);
        check("郭源潮 艺人", "宋冬野", gyc.artist);

        Track hy = find(need, "海屿你");
        check("海屿你 歌名", "海屿你", hy.title);
        check("海屿你 艺人", "马也_Crabbit", hy.artist);

        Track blank = find(need, "Taylor Swift");
        check("英文 歌名", "Blank Space", blank.title);
        check("英文 艺人", "Taylor Swift", blank.artist);

        Track wh = find(need, "aespa");
        check("英文后缀 歌名", "Whiplash", wh.title);
        check("英文后缀 艺人", "aespa", wh.artist);

        // 专辑 key 归并
        System.out.println("\n=== albumKey 归并 ===");
        Track a1 = new Track(); a1.album = "认了吧"; a1.albumArtist = "陈奕迅";
        Track a2 = new Track(); a2.album = "认了吧"; a2.albumArtist = "陈奕迅";
        Track a3 = new Track(); a3.album = "认了吧"; a3.albumArtist = "张学友";
        check("同专辑同艺人 合并", a1.albumKey(), a2.albumKey());
        if (a1.albumKey().equals(a3.albumKey())) {
            fail++;
            System.out.println("  ✗ 不同艺人的同名专辑不该合并");
        } else pass++;

        // 时长格式化
        System.out.println("\n=== formatDuration ===");
        check("0", "--:--", Track.formatDuration(0));
        check("45s", "0:45", Track.formatDuration(45100));
        check("3:45", "3:45", Track.formatDuration(225000));
        check("1:02:03", "1:02:03", Track.formatDuration(3723000));

        // looksLikeArtist
        check("数字开场不算艺人", "false", String.valueOf(
                MetaReader.looksLikeArtist("2 Soon")));

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }

    static Track find(List<Track> list, String name) {
        for (Track t : list) if (t.nameOnly().contains(name)) return t;
        throw new IllegalStateException("找不到 " + name);
    }
}
