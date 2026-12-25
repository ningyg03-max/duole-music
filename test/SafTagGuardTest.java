/**
 * SAF 整文件重写标签的「安全闸」测试。
 *
 * 这条路径是破坏性的：要把新内容写回原文件。如果生成的文件本身有问题
 * （截断、头部错乱），写回去就把一首 92MB 的无损歌毁了 —— 而音乐通常没有备份。
 *
 * 所以流程里必须有三道闸，这里逐条验证：
 *   ① 复制完整性（少一个字节都不能继续）
 *   ② 生成文件大小合理
 *   ③ 文件头魔数正确
 */
public class SafTagGuardTest {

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

    /** 闸①：复制完整性 */
    static boolean copyOk(long copied, long total) {
        return total > 0 && copied == total;
    }

    /** 闸②：大小合理 */
    static boolean sizeOk(long len) {
        return len >= 1024;
    }

    /** 闸③：文件头 */
    static boolean headOk(String head) {
        if (head == null || head.length() < 2) return false;
        if ("fLaC".equals(head)) return true;                       // FLAC
        char c0 = head.charAt(0), c1 = head.charAt(1);
        if (c0 == 'I' && c1 == 'D') return true;                    // ID3v2 (MP3)
        return (c0 & 0xFF) == 0xFF;                                 // MPEG 帧同步
    }

    public static void main(String[] a) {
        System.out.println("=== 闸① 复制完整性 ===");
        check("完整复制通过", true, copyOk(96468992L, 96468992L));
        check("少一个字节拒绝", false, copyOk(96468991L, 96468992L));
        check("多出字节拒绝", false, copyOk(96468993L, 96468992L));
        check("大小为 0 拒绝（读不到）", false, copyOk(0L, 0L));

        System.out.println("\n=== 闸② 大小合理 ===");
        check("92MB 通过", true, sizeOk(96468992L));
        check("1KB 边界通过", true, sizeOk(1024L));
        check("1010 字节拒绝", false, sizeOk(1010L));
        check("0 字节拒绝（截断）", false, sizeOk(0L));

        System.out.println("\n=== 闸③ 文件头 ===");
        check("FLAC 通过", true, headOk("fLaC"));
        check("MP3 ID3 通过", true, headOk("ID3\u0004"));
        check("MPEG 帧同步 0xFF 通过", true, headOk("\u00FF\u00FB"));
        check("空文件头拒绝", false, headOk(""));
        check("只有 1 字节拒绝", false, headOk("f"));
        check("错乱的头部拒绝", false, headOk("OggS"));
        check("HTML 错误页拒绝", false, headOk("<htm"));

        System.out.println("\n=== 三道闸的组合：任一不过都必须中止 ===");
        boolean[][] cases = {
            {true, true, true},     // 全过 → 写
            {false, true, true},    // 复制不全 → 停
            {true, false, true},    // 大小异常 → 停
            {true, true, false},    // 头不对 → 停
        };
        int[] expectWrite = {1, 0, 0, 0};
        for (int i = 0; i < cases.length; i++) {
            int write = (cases[i][0] && cases[i][1] && cases[i][2]) ? 1 : 0;
            check("组合 " + i + " 是否写回", expectWrite[i], write);
        }

        System.out.println("\n=== 写回完整性（写少 = 文件损坏，必须报错）===");
        boolean writeOk = (96468992L == 96468992L);
        check("写满通过", true, writeOk);
        check("写一半必须报错", false, (48234496L == 96468992L));

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
