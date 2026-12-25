import com.minis.music.data.Track;
import com.minis.music.play.Queue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 队列拖动重排测试。
 *
 * 最容易错的是「重排后当前播放位置怎么变」：
 *  - 拖的是当前曲目 → pos 跟着走
 *  - 从前面拖到后面 → pos 要减 1
 *  - 从后面拖到前面 → pos 要加 1
 * 算错的话，界面上拖动一下，"下一首"就跳到别的歌了。
 */
public class QueueMoveTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    static Track t(int i) {
        Track x = new Track();
        x.path = "/m/" + i + ".flac";
        x.title = "歌" + i;
        x.artist = "艺人";
        x.album = "专辑";
        return x;
    }

    static List<Track> list(int n) {
        List<Track> l = new ArrayList<>();
        for (int i = 0; i < n; i++) l.add(t(i));
        return l;
    }

    static String order(Queue q) {
        StringBuilder sb = new StringBuilder();
        for (Track x : q.list()) {
            if (sb.length() > 0) sb.append(',');
            sb.append(x.title);
        }
        return sb.toString();
    }

    public static void main(String[] a) {
        System.out.println("=== 拖动非当前曲目：pos 跟着修正 ===");
        Queue q = new Queue(new Random(1));
        q.setList(list(5), 2);
        check("初始当前", "歌2", q.current().title);
        check("初始 pos", 2, q.index());
        q.moveItem(0, 3);
        check("顺序", "歌1,歌2,歌3,歌0,歌4", order(q));
        check("当前曲目仍是 歌2", "歌2", q.current().title);
        check("pos 修正为 1", 1, q.index());

        System.out.println("\n=== 拖动当前曲目：pos 跟着走 ===");
        q = new Queue(new Random(1));
        q.setList(list(5), 2);
        q.moveItem(2, 4);
        check("顺序", "歌0,歌1,歌3,歌4,歌2", order(q));
        check("当前曲目仍是 歌2", "歌2", q.current().title);
        check("pos = 4", 4, q.index());

        System.out.println("\n=== 从后往前拖 ===");
        q = new Queue(new Random(1));
        q.setList(list(5), 3);
        q.moveItem(4, 0);
        check("顺序", "歌4,歌0,歌1,歌2,歌3", order(q));
        check("当前曲目仍是 歌3", "歌3", q.current().title);
        check("pos = 4", 4, q.index());

        System.out.println("\n=== 相邻交换 ===");
        q = new Queue(new Random(1));
        q.setList(list(3), 1);
        q.moveItem(1, 2);
        check("顺序", "歌0,歌2,歌1", order(q));
        check("当前仍是 歌1", "歌1", q.current().title);
        check("pos = 2", 2, q.index());

        q = new Queue(new Random(1));
        q.setList(list(3), 1);
        q.moveItem(2, 1);
        check("顺序", "歌0,歌2,歌1", order(q));
        check("当前仍是 歌1", "歌1", q.current().title);
        check("pos = 2", 2, q.index());

        System.out.println("\n=== 边界 ===");
        q = new Queue(new Random(1));
        q.setList(list(3), 0);
        int before = q.index();
        q.moveItem(-1, 0);
        check("负下标不改变 pos", before, q.index());
        q.moveItem(0, 99);
        check("越界不改变 pos", before, q.index());
        check("越界不改变顺序", "歌0,歌1,歌2", order(q));

        System.out.println("\n=== 空队列 ===");
        Queue empty = new Queue();
        empty.setList(new ArrayList<Track>(), 0);
        empty.moveItem(0, 1);
        check("空队列不崩", null, empty.current());

        System.out.println("\n=== 重排后「下一首」走向正确 ===");
        q = new Queue(new Random(1));
        q.setList(list(5), 2);
        q.moveItem(4, 0);
        check("顺序确认", "歌4,歌0,歌1,歌2,歌3", order(q));
        check("下一首是 歌3", "歌3", q.next().title);
        check("再下一首绕回 歌4", "歌4", q.next().title);

        System.out.println("\n=== 多次连续重排 ===");
        q = new Queue(new Random(1));
        q.setList(list(5), 0);
        q.moveItem(0, 1);
        q.moveItem(1, 2);
        q.moveItem(2, 3);
        check("当前曲目始终是 歌0", "歌0", q.current().title);
        check("顺序", "歌1,歌2,歌3,歌0,歌4", order(q));
        check("pos = 3", 3, q.index());

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
