import com.minis.music.data.Track;
import com.minis.music.play.Queue;

import java.util.ArrayList;
import java.util.List;

/**
 * 「通知 → 回调 → 再通知」无限递归的回归测试（用真实的 Queue）。
 *
 * 真实事故（0.17.3，日志为证）：
 *   06:42:16  Restore  队列元信息已补齐      ← 同一秒内几百条
 *   06:42:16  Soft  listener.onTrackChanged: StackOverflowError - stack size 8188KB
 * 主线程被递归堵死，用户看到的就是「卡了」。
 *
 * 成因链：
 *   BootGate → patchQueue → notifyTrackChanged()
 *     → MainActivity.onTrackChanged（旧版在这里调 patchCurrent/patchQueue）
 *       → 再次 notifyTrackChanged()
 *         → 无限嵌套
 *   注意 post() 在主线程上**同步执行**，所以这是真正的栈递归，不是消息循环。
 *
 * 本测试验证：即使监听方是「恶意的」（每次回调都试图再触发通知），
 * 也不会加深调用栈 —— 这是结构性保证，不依赖调用方自觉。
 */
public class NotifyLoopTest {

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

    static Track mk(String p, String t) {
        Track x = new Track();
        x.path = p;
        x.title = t;
        return x;
    }

    /** 被测：复刻修复后的 notifyTrackChanged + patchQueue */
    static class Player {
        final Queue queue = new Queue();
        final List<Track> library = new ArrayList<>();
        Track current;

        boolean pending = false;
        boolean dispatching = false;
        int notifyCount = 0;
        int patchCount = 0;
        int maxDepth = 0;
        int depth = 0;

        Runnable listener;      // 模拟 MainActivity.onTrackChanged

        void post(Runnable r) { r.run(); }      // 主线程：同步执行

        void notifyTrackChanged() {
            if (pending || dispatching) return;
            pending = true;
            notifyCount++;
            post(new Runnable() {
                @Override
                public void run() {
                    pending = false;
                    final Track t = current;
                    dispatching = true;
                    depth++;
                    if (depth > maxDepth) maxDepth = depth;
                    try {
                        if (listener != null) listener.run();
                    } finally {
                        dispatching = false;
                        depth--;
                    }
                    if (current != t) notifyTrackChanged();
                }
            });
        }

        Track findByPath(String p) {
            for (Track x : library) if (x.path.equals(p)) return x;
            return null;
        }

        void patchQueue() {
            List<Track> cur = queue.list();
            boolean changed = false;
            for (int i = 0; i < cur.size(); i++) {
                Track real = findByPath(cur.get(i).path);
                if (real != null && real != cur.get(i)) {
                    queue.replaceAt(i, real);
                    changed = true;
                }
            }
            if (changed) {
                patchCount++;
                Track before = current;
                current = queue.current();
                if (current != before) notifyTrackChanged();
            }
        }

        void patchCurrent(Track real) {
            if (real == null || current == null) return;
            if (!real.path.equals(current.path)) return;
            if (current == real) return;
            current = real;
            queue.replaceCurrent(real);
            notifyTrackChanged();
        }
    }

    static Player build() {
        Player p = new Player();
        p.library.add(mk("p1", "晴天"));
        p.library.add(mk("p2", "红豆"));
        List<Track> ph = new ArrayList<>();
        ph.add(mk("p1", "p1"));
        ph.add(mk("p2", "p2"));
        p.queue.setList(ph, 0, false);
        p.current = p.queue.current();
        return p;
    }

    public static void main(String[] a) {
        System.out.println("=== 恶意监听方：每次回调都试图再触发通知 ===");
        Player evil = build();
        evil.listener = new Runnable() {
            @Override
            public void run() {
                evil.notifyTrackChanged();      // 一直被丢弃
                evil.patchQueue();              // 幂等，第二次不再通知
            }
        };
        try {
            evil.patchQueue();
            evil.notifyTrackChanged();
        } catch (StackOverflowError e) {
            check("不应爆栈", false, true);
        }
        check("递归深度不超过 2", true, evil.maxDepth <= 2);
        System.out.println("    实际最大深度 " + evil.maxDepth
                + " · 通知 " + evil.notifyCount + " 次 · 补齐 " + evil.patchCount + " 次");

        System.out.println("\n=== 旧式监听方（在回调里打补丁）也不会加深栈 ===");
        Player old = build();
        old.listener = new Runnable() {
            @Override
            public void run() {
                Track real = old.findByPath(old.current.path);
                if (real != null && real != old.current) old.patchCurrent(real);
                old.patchQueue();
            }
        };
        try {
            old.patchQueue();
        } catch (StackOverflowError e) {
            check("不应爆栈", false, true);
        }
        check("深度有界", true, old.maxDepth <= 3);

        System.out.println("\n=== 正常路径：占位曲目被换成真实对象 ===");
        Player ok = build();
        ok.patchQueue();
        check("当前曲目是曲库对象", true, ok.current == ok.library.get(0));
        check("队列第 2 首也是", true, ok.queue.list().get(1) == ok.library.get(1));

        System.out.println("\n=== 重复 patch 是幂等的 ===");
        int before = ok.notifyCount;
        ok.patchQueue();
        ok.patchQueue();
        check("不再发通知", before, ok.notifyCount);

        System.out.println("\n=== patchCurrent 幂等 ===");
        Player p2 = build();
        p2.current = p2.library.get(0);
        int n2 = p2.notifyCount;
        p2.patchCurrent(p2.library.get(0));
        check("同一个对象不通知", n2, p2.notifyCount);

        System.out.println("\n=== 派发期间的通知被丢弃 ===");
        Player p3 = build();
        p3.dispatching = true;
        int n3 = p3.notifyCount;
        p3.notifyTrackChanged();
        check("派发中不投递", n3, p3.notifyCount);
        p3.dispatching = false;
        p3.notifyTrackChanged();
        check("派发结束恢复", n3 + 1, p3.notifyCount);

        System.out.println("\n=== 连续两次通知只投递一条 ===");
        Player p4 = build();
        p4.pending = false;
        p4.dispatching = true;          // 模拟"上一条还在路上"
        p4.notifyTrackChanged();
        p4.notifyTrackChanged();
        check("只投递 1 条", 0, p4.notifyCount);
        p4.dispatching = false;

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
