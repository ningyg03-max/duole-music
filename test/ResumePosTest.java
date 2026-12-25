/**
 * 「停止后再点播放，应该接着放而不是从头」的回归测试。
 *
 * 真实日志证据（10-30 06:54）：
 *   06:54:01  toggle: 无就绪通路，重新 play
 *   06:54:01  play 入口: 春风十里
 *   06:54:05  Play 计时 pos=3880     ← 从 0 开始
 * 用户已经在 06:54:20 听过一遍并计数，再点播放却从 0 重来 ——
 * 体感就是"停了，而且我刚才听的进度没了"。
 */
public class ResumePosTest {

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

    /** 被测：播放状态机的最小模型 */
    static class Player {
        int lastKnownPos = 0;
        boolean hiresActive = false, mpReady = false, playing = false;
        boolean hiresPrepared = false;
        int seekTarget = -1;
        int currentPos = 0;

        /** 换歌：位置清零 */
        void playFrom() {
            lastKnownPos = 0;
            currentPos = 0;
        }

        /** 每 5 秒的 tick */
        void tick() {
            if (currentPos > 0) lastKnownPos = currentPos;
        }

        /** 复刻 toggle 的分支 */
        String toggle() {
            if (playing) return "pause";
            if (hiresActive && hiresPrepared) { playing = true; return "hires-resume"; }
            if (mpReady) { playing = true; return "mp-resume"; }
            // 无就绪通路：重播但要接着原位置
            int resume = lastKnownPos;
            playFrom();
            if (resume > 3000) { seekTarget = resume; currentPos = resume; }
            playing = true;
            return "full-play-from-" + (resume > 3000 ? resume : 0);
        }
    }

    public static void main(String[] a) {
        System.out.println("=== 播放到 3 分钟后音频通道死掉 ===");
        Player p = new Player();
        p.hiresActive = true;
        p.hiresPrepared = true;
        p.playing = true;
        p.currentPos = 180000;
        p.tick();                       // 记住 180s
        // 通道死掉
        p.hiresActive = false;
        p.hiresPrepared = false;
        p.playing = false;
        String r = p.toggle();
        check("从 180 秒继续", "full-play-from-180000", r);
        check("seek 到 180 秒", 180000, p.seekTarget);

        System.out.println("\n=== 只播了 2 秒就停：不值得续播，从头开始 ===");
        Player p2 = new Player();
        p2.currentPos = 2000;
        p2.tick();
        p2.playing = false;
        String r2 = p2.toggle();
        check("从头开始", "full-play-from-0", r2);
        check("不 seek", -1, p2.seekTarget);

        System.out.println("\n=== 正常暂停/继续不受影响 ===");
        Player p3 = new Player();
        p3.hiresActive = true;
        p3.hiresPrepared = true;
        p3.playing = true;
        p3.currentPos = 60000;
        p3.tick();
        p3.playing = false;             // 暂停（通道还活着）
        check("走高解析续播", "hires-resume", p3.toggle());
        check("不需要 seek", -1, p3.seekTarget);

        System.out.println("\n=== 换歌后不能带着上一首的位置 ===");
        Player p4 = new Player();
        p4.currentPos = 200000;
        p4.tick();
        check("记住了 200s", 200000, p4.lastKnownPos);
        p4.playFrom();                  // 换歌
        check("换歌后位置清零", 0, p4.lastKnownPos);
        p4.playing = false;
        String r4 = p4.toggle();
        check("新歌从头开始", "full-play-from-0", r4);

        System.out.println("\n=== 没播过任何东西（位置 0）===");
        Player p5 = new Player();
        p5.playing = false;
        check("从头开始", "full-play-from-0", p5.toggle());

        System.out.println("\n=== 播放中点暂停键，不会被误判成无就绪通路 ===");
        Player p6 = new Player();
        p6.playing = true;
        check("是暂停", "pause", p6.toggle());

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
