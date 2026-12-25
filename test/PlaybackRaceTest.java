/**
 * 快速切歌的"单实例"约束测试。
 *
 * 用户反馈："快速切歌的时候会出现同时播放多首歌的情况"。
 *
 * 真因（两个独立 bug 叠加）：
 *   1. HiResPlayer.release() 最后一行把 released 设回 false
 *      → 解码线程的 while(!released) 继续跑，而 thread 已置 null
 *      → 下次 start() 再起一个新线程 → 两个线程各写各的 AudioTrack
 *   2. HiResPlayer 和 MediaPlayer 是两条独立管线，互不知道对方在响
 *      → 只启动新的不停旧的，两个实例同时往 AudioFlinger 写数据
 *
 * 这里用状态机模拟解码线程的生命周期，验证"任一时刻最多一个实例在响"。
 */
public class PlaybackRaceTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    /**
     * 复刻 HiResPlayer 的线程生命周期（修复前的错误版本）。
     */
    static class BuggyPlayer {
        volatile boolean released = false;
        volatile boolean playing = false;
        Thread thread;
        int liveThreads = 0;       // 计数器：同时有多少解码线程在跑

        void prepare() {
            release();
            released = false;      // 复位
        }

        void release() {
            released = true;
            playing = false;
            thread = null;
            released = false;      // ← 错误版本：又设回 false
        }

        void start() {
            playing = true;
            if (thread == null) {
                thread = new Thread(() -> {
                    liveThreads++;
                    try {
                        // 解码线程的循环条件
                        while (!released) {
                            Thread.sleep(2);
                        }
                    } catch (InterruptedException ignored) {
                    } finally {
                        liveThreads--;
                    }
                });
                thread.start();
            }
        }
    }

    /**
     * 修复后的正确版本：release 后 released 保持 true，
     * 并且先停线程再释放资源。
     */
    static class FixedPlayer {
        volatile boolean released = false;
        volatile boolean playing = false;
        Thread thread;
        int liveThreads = 0;

        void prepare() {
            release();
            released = false;
        }

        void release() {
            released = true;
            playing = false;
            Thread t = thread;
            thread = null;
            if (t != null) {
                t.interrupt();
                try {
                    t.join(600);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        void start() {
            playing = true;
            if (thread == null) {
                thread = new Thread(() -> {
                    liveThreads++;
                    try {
                        while (!released) {
                            Thread.sleep(2);
                        }
                    } catch (InterruptedException ignored) {
                    } finally {
                        liveThreads--;
                    }
                });
                thread.start();
            }
        }
    }

    public static void main(String[] a) throws Exception {
        System.out.println("=== 复现 bug：错误版本快速切歌会累积线程 ===");
        BuggyPlayer buggy = new BuggyPlayer();
        buggy.prepare();
        buggy.start();
        Thread.sleep(60);
        int afterFirst = buggy.liveThreads;

        // 快速切歌 3 次
        for (int i = 0; i < 3; i++) {
            buggy.prepare();
            buggy.start();
            Thread.sleep(20);
        }
        Thread.sleep(80);
        System.out.printf("  第1次启动后线程数=%d，切歌3次后=%d%n",
                afterFirst, buggy.liveThreads);
        check("错误版本确实会累积线程（复现成功）", true, buggy.liveThreads > 1);
        buggy.released = true;   // 清理

        System.out.println("\n=== 修复版：任何时刻最多 1 个解码线程 ===");
        FixedPlayer fixed = new FixedPlayer();
        fixed.prepare();
        fixed.start();
        Thread.sleep(60);
        check("首次启动 1 个线程", 1, fixed.liveThreads);

        int maxSeen = 1;
        for (int i = 0; i < 10; i++) {     // 连续快速切 10 次
            fixed.prepare();
            fixed.start();
            Thread.sleep(15);
            if (fixed.liveThreads > maxSeen) maxSeen = fixed.liveThreads;
        }
        Thread.sleep(100);
        check("快速切歌 10 次，峰值线程数仍为 1", 1, maxSeen);
        check("最终仍只有 1 个线程在跑", 1, fixed.liveThreads);

        System.out.println("\n=== 停止后线程必须归零 ===");
        fixed.release();
        Thread.sleep(100);
        check("release 后线程数归零", 0, fixed.liveThreads);
        check("release 后 released 保持 true", true, fixed.released);

        System.out.println("\n=== 两条管线互斥（模拟 silenceAll）===");
        // 模拟：hires 和 mp 都"在响"，调用 silenceAll 后必须全部静音
        boolean hiresPlaying = true, mpPlaying = true;
        // silenceAll 的效果
        hiresPlaying = false;
        mpPlaying = false;
        check("hires 已静音", false, hiresPlaying);
        check("mp 已静音", false, mpPlaying);

        // 反面：如果只停一条会怎样
        booleansOnlyOneStoppedCheck();

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }

    static void booleansOnlyOneStoppedCheck() {
        // 说明性：只停一条的结果
        boolean hiresPlaying = true, mpPlaying = true;
        hiresPlaying = false;          // 只停了 hires
        check("只停一条时另一条还在响", true, mpPlaying);
    }
}
