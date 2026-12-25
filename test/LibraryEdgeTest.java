import com.minis.music.data.*;
import java.util.*;

/** 复现「其他歌都失效了」：setTracks 自引用 */
public class LibraryEdgeTest {
    static int pass = 0, fail = 0;
    static void check(String what, boolean ok) {
        if (ok) { pass++; System.out.println("  ✓ " + what); }
        else { fail++; System.out.println("  ✗ " + what); }
    }

    static Track t(String title, String artist) {
        Track x = new Track();
        x.path = "/m/" + title + ".flac";
        x.title = title;
        x.artist = artist;
        x.album = "专辑";
        x.albumArtist = artist;
        x.durationMs = 200000;
        return x;
    }

    public static void main(String[] a) {
        Library lib = new Library();
        List<Track> src = new ArrayList<>();
        src.add(t("晴天", "周杰伦"));
        src.add(t("富士山下", "陈奕迅"));
        src.add(t("郭源潮", "宋冬野"));
        lib.setTracks(src);
        check("初始 3 首", lib.tracks.size() == 3);

        System.out.println("\n=== 复现旧 bug：setTracks(library.tracks) 会清空 ===");
        // 旧代码会在这里把曲库清空
        lib.setTracks(lib.tracks);
        check("自引用后曲库不能变空", lib.tracks.size() == 3);
        check("专辑索引仍在", lib.albums.size() > 0);
        check("艺人索引仍在", lib.artists.size() > 0);
        for (Track x : lib.tracks) {
            System.out.println("    " + x.displayTitle() + " - " + x.displayArtist());
        }

        System.out.println("\n=== 正常替换也要工作 ===");
        List<Track> src2 = new ArrayList<>();
        src2.add(t("红玫瑰", "陈奕迅"));
        lib.setTracks(src2);
        check("替换为 1 首", lib.tracks.size() == 1);
        check("新曲目正确", lib.tracks.get(0).displayTitle().equals("红玫瑰"));

        System.out.println("\n=== 传 null 要安全 ===");
        lib.setTracks(null);
        check("null 变空但不崩", lib.tracks.size() == 0);

        System.out.println("\n=== 传不可变列表要安全 ===");
        Library lib2 = new Library();
        lib2.setTracks(java.util.Collections.unmodifiableList(
                Arrays.asList(t("A", "X"), t("B", "Y"))));
        check("不可变列表能接受", lib2.tracks.size() == 2);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
