import com.minis.music.data.MetaReader;
import com.minis.music.data.Track;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 第二种曲库：模拟「歌手 - 歌名」写法 + 标签证据，验证不会判反 */
public class LibraryTest {

    static int pass = 0, fail = 0;

    static void check(String what, String expect, String actual) {
        if (expect == null ? actual == null : expect.equals(actual)) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    public static void main(String[] a) throws Exception {
        // 一个「歌手 - 歌名」风格的中文库 + 一首有标签的歌
        String[] files = {
                "/m/周杰伦 - 晴天.flac",
                "/m/周杰伦 - 稻香.flac",
                "/m/陈奕迅 - 十年.flac",
                "/m/陈奕迅 - 浮夸.flac",
                "/m/五月天 - 温柔.flac",
                "/m/未知歌手 - 孤单北半球.flac",
                "/m/05. A-Lin - 给我一个理由忘记.flac",
                "/m/Radiohead - Creep.mp3",
                "/m/Radiohead - Karma Police.mp3",
        };

        List<Track> need = new ArrayList<>();
        Set<String> tagged = new HashSet<>();
        for (String f : files) {
            String[] p = MetaReader.parseName(f);
            Track t = new Track();
            t.path = f;
            t.rawLeft = p[0];
            t.rawRight = p[1];
            t.album = p[2];
            need.add(t);
        }
        tagged.add("周杰伦");     // 假设库里另有一首歌带真实 artist 标签

        Method m = Class.forName("com.minis.music.data.Scanner")
                .getDeclaredMethod("resolveNames", List.class, Set.class);
        m.setAccessible(true);
        m.invoke(null, need, tagged);

        for (Track t : need) {
            System.out.println(String.format("  %-40s -> 歌名[%s] 艺人[%s]",
                    t.nameOnly(), t.title, t.artist));
        }
        System.out.println();

        check("周杰伦-晴天 歌名", "晴天", find(need, "晴天").title);
        check("周杰伦-晴天 艺人", "周杰伦", find(need, "晴天").artist);
        check("陈奕迅-十年 歌名", "十年", find(need, "十年").title);
        check("陈奕迅-十年 艺人", "陈奕迅", find(need, "十年").artist);
        check("五月天-温柔 歌名", "温柔", find(need, "温柔").title);
        check("五月天-温柔 艺人", "五月天", find(need, "温柔").artist);
        check("带轨号 歌名", "给我一个理由忘记", find(need, "A-Lin").title);
        check("带轨号 艺人", "A-Lin", find(need, "A-Lin").artist);
        check("英文 歌名", "Creep", find(need, "Creep").title);
        check("英文 艺人", "Radiohead", find(need, "Creep").artist);
        check("英文2 歌名", "Karma Police", find(need, "Karma").title);

        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }

    static Track find(List<Track> l, String k) {
        for (Track t : l) if (t.nameOnly().contains(k)) return t;
        throw new IllegalStateException(k);
    }
}
