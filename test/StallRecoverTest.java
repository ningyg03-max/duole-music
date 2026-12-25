/**
 * 播放卡死检测的判定规则测试。
 *
 * 用户反馈："偶尔会突然停止，点击后才继续播放"。
 * 可能是 AudioTrack 欠载/被系统复位，而 playing 标志仍是 true ——
 * 界面显示"暂停键"，实际没声音。
 *
 * 判定规则要足够保守：宁可晚一点发现，也不能把正常播放误判成卡死
 * （误判会打断正在听的人，比"晚恢复两秒"更烦）。
 */
public class StallRecoverTest {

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

    /** 复刻 checkStall 的计数逻辑：返回 true 表示应触发恢复 */
    static class Stall {
        int lastPos = -1;
        int count = 0;

        /** 每 5 秒调一次 */
        boolean tick(int pos) {
            if (pos != lastPos) {        // 变了就算活跃（含 seek 回退）
                lastPos = pos;
                count = 0;
                return false;
            }
            if (count >= 1) {
                count = 0;
                return true;
            }
            count++;
            return false;
        }
    }

    public static void main(String[] a) {
        System.out.println("=== 正常播放：位置一直前进，永不误判 ===");
        Stall s = new Stall();
        int pos = 0;
        boolean fired = false;
        for (int i = 0; i < 100; i++) {
            pos += 5000;
            if (s.tick(pos)) fired = true;
        }
        check("100 个周期都不误判", false, fired);

        System.out.println("\n=== 卡死：连续两次采样不前进才恢复 ===");
        Stall s2 = new Stall();
        s2.tick(10000);                 // 基线
        check("第 1 次不动：不恢复", false, s2.tick(10000));
        check("第 2 次不动：恢复", true, s2.tick(10000));

        System.out.println("\n=== 保守性：至少等 5 秒 ===");
        // 一次采样内不动不该动作：缓冲/切歌边界都可能短暂不动
        Stall s3 = new Stall();
        s3.tick(5000);
        check("5 秒不动不恢复", false, s3.tick(5000));
        check("10 秒不动才恢复", true, s3.tick(5000));

        System.out.println("\n=== 恢复后如果位置恢复前进，重新计数 ===");
        Stall s4 = new Stall();
        s4.tick(1000);
        s4.tick(1000);
        s4.tick(1000);                  // 触发
        check("触发后计数清零", 0, s4.count);
        check("位置前进了就不恢复", false, s4.tick(6000));

        System.out.println("\n=== 位置回退（seek）不能被当成卡死 ===");
        // 用户拖回前面：pos 变小，应视为"变化了"，重新计数
        Stall s5 = new Stall();
        s5.tick(60000);
        s5.tick(60000);                 // 一次不动
        check("seek 回退不算卡死", false, s5.tick(30000));

        System.out.println("\n=== 反复拖动进度条：每次都算活跃 ===");
        Stall s7 = new Stall();
        boolean bad = false;
        int[] seeks = {10000, 40000, 20000, 50000, 30000};
        for (int p : seeks) if (s7.tick(p)) bad = true;
        check("连续 seek 不误判", false, bad);

        System.out.println("\n=== 从不播放（pos 一直 0）===");
        Stall s6 = new Stall();
        s6.tick(0);
        check("pos=0 第一次不恢复", false, s6.tick(0));
        check("pos=0 第二次恢复", true, s6.tick(0));

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
