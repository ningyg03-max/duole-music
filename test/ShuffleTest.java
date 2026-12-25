import com.minis.music.data.Track;
import com.minis.music.play.Queue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 随机模式的语义测试。
 *
 * 用户反馈的 bug：「开着随机时从列表点某一首歌，也变成随机播放了」。
 *
 * 正确语义（对齐 Apple Music）：
 *  - 用户点**某一首歌**播放 → 释放随机，从这里往后顺序播
 *  - 只有明确的「随机播放全部 / 随机播放这张专辑」入口才开随机
 */
public class ShuffleTest {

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
        System.out.println("=== 开着随机时点某一首歌 → 必须释放随机 ===");
        Queue q = new Queue(new Random(1));

        // 先开随机
        q.setList(list(10), 0, true);
        check("随机已开", true, q.isShuffle());

        // 用户从列表点了第 3 首
        q.setList(list(10), 3);
        check("点歌后随机被释放", false, q.isShuffle());
        check("顺序保持原样", "歌0,歌1,歌2,歌3,歌4,歌5,歌6,歌7,歌8,歌9", order(q));
        check("当前是点的那首", "歌3", q.current().title);
        check("下一首是列表里下一首", "歌4", q.next().title);

        System.out.println("\n=== 「随机播放全部」入口 → 保留随机 ===");
        q = new Queue(new Random(1));
        q.setList(list(10), 0, true);
        check("随机已开", true, q.isShuffle());
        check("队列数量不变", 10, q.size());
        // 随机后不应是原始顺序（10 首全打乱的概率极高）
        boolean shuffled = !order(q).equals("歌0,歌1,歌2,歌3,歌4,歌5,歌6,歌7,歌8,歌9");
        check("队列被打乱", true, shuffled);

        System.out.println("\n=== 随机被打乱后不丢歌 ===");
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Track x : q.list()) seen.add(x.title);
        check("10 首全部存在", 10, seen.size());

        System.out.println("\n=== 关随机必须恢复进入随机前的顺序，而不是按路径重排 ===");
        List<Track> custom = list(6);
        java.util.Collections.reverse(custom);
        Queue restore = new Queue(new Random(3));
        restore.setList(custom, 2);
        String originalOrder = "歌5,歌4,歌3,歌2,歌1,歌0";
        check("初始顺序保持自定义顺序", originalOrder, order(restore));
        restore.setShuffle(true);
        restore.setShuffle(false);
        check("关随机恢复自定义顺序", originalOrder, order(restore));
        check("当前歌曲仍是随机前那首", "歌3", restore.current().title);

        System.out.println("\n=== 顺序模式拖动重排后，关随机恢复重排后的稳定顺序 ===");
        Queue moved = new Queue(new Random(4));
        moved.setList(list(4), 0);
        moved.moveItem(3, 0);
        String movedOrder = order(moved);
        moved.setShuffle(true);
        moved.setShuffle(false);
        check("恢复重排后的顺序", movedOrder, order(moved));

        System.out.println("\n=== setList 第三参数显式控制 ===");
        q = new Queue(new Random(1));
        q.setList(list(5), 2, false);
        check("keepShuffle=false → 随机关", false, q.isShuffle());
        check("当前是第2首", "歌2", q.current().title);

        q.setList(list(5), 2, true);
        check("keepShuffle=true → 随机开", true, q.isShuffle());

        System.out.println("\n=== 空队列边界 ===");
        q = new Queue();
        q.setList(new ArrayList<Track>(), 0, true);
        check("空队列不崩", null, q.current());
        check("随机标志仍按参数", true, q.isShuffle());

        q = new Queue();
        q.setList(null, -1, false);
        check("null 列表不崩", null, q.current());
        check("null 时随机关", false, q.isShuffle());

        System.out.println("\n=== 随机开着的状态下「下一首」不会退回顺序 ===");
        q = new Queue(new Random(7));
        q.setList(list(20), 0, true);
        String first = q.current().title;
        String second = q.next().title;
        check("能取到下一首", true, second != null);
        check("下一首不是自己", true, !first.equals(second));
        // 从当前曲目开始，一共只会再 next() 19 次到末尾；
        // 第 20 次 next() 才绕回起点（循环行为）。
        // 注意 second 已经消耗过 1 次，所以这里只需再走 18 次。
        java.util.Set<String> visited = new java.util.HashSet<>();
        visited.add(first);
        visited.add(second);
        for (int i = 0; i < 18; i++) {
            Track x = q.next();
            if (x != null) visited.add(x.title);
        }
        check("一整圈访问到全部 20 首且不重复", 20, visited.size());
        check("再 next 一次绕回起点", first, q.next().title);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
