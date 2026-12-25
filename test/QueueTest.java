import com.minis.music.data.Album;
import com.minis.music.data.Artist;
import com.minis.music.data.Library;
import com.minis.music.data.Track;
import com.minis.music.play.Queue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** 播放队列 + 曲库聚合 + 搜索的纯逻辑测试 */
public class QueueTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    static Track t(int i, String title, String artist, String album, int dur, long mtime) {
        Track x = new Track();
        x.path = "/m/" + title + ".flac";
        x.title = title;
        x.artist = artist;
        x.album = album;
        x.albumArtist = artist;
        x.durationMs = dur;
        x.mtime = mtime;
        x.trackNo = i;
        return x;
    }

    public static void main(String[] a) {
        // 确定性的随机源
        Queue q = new Queue(new Random(42));
        List<Track> list = new ArrayList<>();
        for (int i = 0; i < 5; i++) list.add(t(i + 1, "歌" + i, "艺人", "专辑", 200000, 1000 + i));

        System.out.println("=== 顺序播放 ===");
        q.setList(list, 0);
        check("起点", "歌0", q.current().title);
        check("下一首", "歌1", q.next().title);
        check("再下一首", "歌2", q.next().title);

        System.out.println("=== 上一首 ===");
        check("上一首", "歌1", q.prev().title);
        check("回到开头", "歌0", q.prev().title);
        // repeat=ALL 时，从第 0 首继续 prev 应该绕到末尾
        check("绕到末尾", "歌4", q.prev().title);

        System.out.println("=== 全部循环 ===");
        q.setList(list, 4);
        q.setRepeat(Queue.REPEAT_ALL);
        check("末尾 next 绕回开头", "歌0", q.next().title);

        System.out.println("=== 不循环 ===");
        q.setList(list, 4);
        q.setRepeat(Queue.REPEAT_OFF);
        check("末尾 next 返回 null", null, q.next());
        q.setList(list, 0);
        check("开头 prev 返回 null", null, q.prev());

        System.out.println("=== 单曲循环 ===");
        q.setList(list, 2);
        q.setRepeat(Queue.REPEAT_ONE);
        check("播完仍是本曲", "歌2", q.advanceAuto().title);
        check("仍停在原位", "歌2", q.current().title);
        check("用户点下一首还是要换", "歌3", q.next().title);

        System.out.println("=== 随机 ===");
        Queue q2 = new Queue(new Random(7));
        q2.setList(list, 2);
        Track before = q2.current();
        q2.setShuffle(true);
        check("随机后当前曲不变", before.title, q2.current().title);
        check("随机后数量不变", 5, q2.size());
        // 五首各不相同
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < 5; i++) seen.add(q2.at(i).title);
        check("随机不丢歌也不重复", 5, seen.size());
        q2.setShuffle(false);
        check("关随机后当前曲不变", before.title, q2.current().title);

        System.out.println("=== 空队列不崩 ===");
        Queue empty = new Queue();
        empty.setList(new ArrayList<Track>(), 0);
        check("空队列 current", null, empty.current());
        check("空队列 next", null, empty.next());
        check("空队列 prev", null, empty.prev());

        // ---------------- 曲库聚合 ----------------
        System.out.println("\n=== 专辑 / 艺人聚合 ===");
        List<Track> lib = new ArrayList<>();
        lib.add(t(1, "晴天", "周杰伦", "叶惠美", 270000, 500));
        lib.add(t(2, "以父之名", "周杰伦", "叶惠美", 340000, 500));
        lib.add(t(3, "十年", "陈奕迅", "黑白灰", 210000, 900));
        lib.add(t(4, "富士山下", "陈奕迅", "认了吧", 259000, 800));
        lib.add(t(5, "红玫瑰", "陈奕迅", "认了吧", 240000, 800));
        lib.add(t(6, "无标签歌", "陈奕迅", "", 100000, 100));

        Library L = new Library();
        L.setTracks(lib);
        check("曲目数", 6, L.tracks.size());
        check("专辑数", 4, L.albums.size());     // 叶惠美 / 黑白灰 / 认了吧 / 未知专辑
        check("艺人数", 2, L.artists.size());

        Album ye = null;
        for (Album x : L.albums) if ("叶惠美".equals(x.name)) ye = x;
        check("叶惠美曲目数", 2, ye == null ? -1 : ye.count());
        check("叶惠美封面取第一首", "晴天", ye.cover().title);

        // 无标签专辑名兜底
        Album unknown = null;
        for (Album x : L.albums) if ("未知专辑".equals(x.name)) unknown = x;
        check("空专辑名归到未知专辑", 1, unknown == null ? -1 : unknown.count());

        Artist eason = null;
        for (Artist x : L.artists) if ("陈奕迅".equals(x.name)) eason = x;
        check("陈奕迅曲目数", 4, eason.tracks.size());
        check("陈奕迅专辑数", 3, eason.albums.size());

        System.out.println("=== 最近添加 ===");
        List<Album> recent = L.recentAlbums(2);
        check("最近添加取 2 张", 2, recent.size());
        check("最新的是黑白灰", "黑白灰", recent.get(0).name);

        System.out.println("=== 搜索 ===");
        check("搜歌名", 1, L.search("晴天").size());
        check("搜艺人", 4, L.search("陈奕迅").size());
        check("搜专辑", 2, L.search("认了吧").size());
        check("搜不到返回空", 0, L.search("不存在的歌").size());
        check("空关键词返回空", 0, L.search("").size());
        // 封面歌名精确匹配要排第一
        check("精确匹配优先", "晴天", L.search("晴天").get(0).title);
        check("部分匹配也能搜到", 1, L.search("富士").size());

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
