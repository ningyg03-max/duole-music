import com.minis.music.play.PlaybackHealthMonitor;

public class PlaybackHealthMonitorTest {
    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  X " + what + " expected=" + expect + " actual=" + actual);
        }
    }

    public static void main(String[] args) {
        PlaybackHealthMonitor m = new PlaybackHealthMonitor();
        m.start(1000, 0);
        check("刚启动不误报", PlaybackHealthMonitor.ACTION_NONE,
                m.evaluate(3000, 0, true, false));

        check("位置前进后重置计时", PlaybackHealthMonitor.ACTION_NONE,
                m.evaluate(7000, 1000, true, false));
        check("前进后 4.9 秒内不误报", PlaybackHealthMonitor.ACTION_NONE,
                m.evaluate(11900, 1000, true, false));
        check("连续 5 秒不动判定卡死", PlaybackHealthMonitor.ACTION_STALL,
                m.evaluate(12000, 1000, true, false));

        m.start(20000, 0);
        check("prepare 未超时不报错", PlaybackHealthMonitor.ACTION_NONE,
                m.evaluate(29000, 0, false, true));
        check("prepare 10 秒超时", PlaybackHealthMonitor.ACTION_PREPARE_TIMEOUT,
                m.evaluate(30000, 0, false, true));

        m.start(40000, 5000);
        check("暂停状态不误判成准备超时", PlaybackHealthMonitor.ACTION_NONE,
                m.evaluate(45000, 5000, false, false));
        check("无引擎工作持续 10 秒则超时", PlaybackHealthMonitor.ACTION_PREPARE_TIMEOUT,
                m.evaluate(50000, 5000, false, false));

        m.start(60000, 0);
        check("seek 回退也算进度变化", PlaybackHealthMonitor.ACTION_NONE,
                m.evaluate(62000, 0, true, false));
        check("回退后持续不动仍能检测", PlaybackHealthMonitor.ACTION_STALL,
                m.evaluate(67000, 0, true, false));

        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
