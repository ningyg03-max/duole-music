import com.minis.music.data.SimilarTracks;
import com.minis.music.data.Track;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** 自动播放相似歌曲的排序/过滤测试。 */
public class SimilarTracksTest {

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

    static Track t(String path, String artist, String genre, int playCount) {
        Track x = new Track();
        x.path = path;
        x.title = path;
        x.artist = artist;
        x.genre = genre;
        x.album = "Album";
        x.playCount = playCount;
        return x;
    }

    public static void main(String[] a) {
        System.out.println("=== 相似度排序 ===");
        Track seed = t("seed", "Elena", "R&B", 5);
        Track sameArtist = t("same-artist", "Elena", "Pop", 0);
        Track sameGenre = t("same-genre", "Other", "R&B", 0);
        Track unrelated = t("unrelated", "Nobody", "Metal", 0);
        List<Track> lib = new ArrayList<Track>(Arrays.asList(seed, sameArtist, sameGenre, unrelated));

        List<Track> picked = SimilarTracks.pick(lib, seed, null, 10, new Random(1));
        check("排除当前歌曲", 3, picked.size());
        check("同艺人排第一", "same-artist", picked.get(0).path);
        check("同流派排第二", "same-genre", picked.get(1).path);
        check("不相关排最后", "unrelated", picked.get(2).path);

        System.out.println("=== 排除已播 ===");
        Set<String> played = new HashSet<String>();
        played.add("seed");
        played.add("same-artist");
        List<Track> rest = SimilarTracks.pick(lib, seed, played, 10, new Random(2));
        check("已播歌曲被排除", 2, rest.size());
        check("剩余第一个是同流派", "same-genre", rest.get(0).path);

        System.out.println("=== 上限与边界 ===");
        check("limit=0 返回空", 0, SimilarTracks.pick(lib, seed, null, 0, null).size());
        check("limit=1 只给 1 首", 1, SimilarTracks.pick(lib, seed, null, 1, null).size());
        check("空曲库返回空", 0, SimilarTracks.pick(new ArrayList<Track>(), seed, null, 5, null).size());
        check("seed 为空返回空", 0, SimilarTracks.pick(lib, null, null, 5, null).size());
        check("曲库只有自己返回空", 0,
                SimilarTracks.pick(new ArrayList<Track>(Arrays.asList(seed)), seed, null, 5, null).size());

        System.out.println("=== 相同 random 可复现 ===");
        List<Track> a1 = SimilarTracks.pick(lib, seed, null, 10, new Random(42));
        List<Track> a2 = SimilarTracks.pick(lib, seed, null, 10, new Random(42));
        check("同种子顺序一致", a1.get(0).path + "," + a1.get(1).path,
                a2.get(0).path + "," + a2.get(1).path);

        System.out.println("=== 未知流派不误判为相似 ===");
        Track s2 = t("s2", "未知艺人", "未知", 0);
        Track u1 = t("u1", "未知艺人", "未知", 0);
        Track u2 = t("u2", "某人", "民谣", 0);
        List<Track> unknownLib = new ArrayList<Track>(Arrays.asList(s2, u1, u2));
        List<Track> r = SimilarTracks.pick(unknownLib, s2, null, 10, new Random(3));
        check("未知流派不会互相加分但仍可返回", 2, r.size());

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
