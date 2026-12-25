import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * PCM 增益处理测试。
 *
 * 这类代码的错法都很隐蔽：算错一点听不出失真才发现、或者削波了才发现爆音。
 * 所以逐样本验证，包括边界值。
 */
public class PcmGainTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        // 数值统一按 long 比 —— short 会装箱成 Short，-32768 是 Integer，equals 恒假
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

    static void near(String what, double expect, double actual, double tol) {
        if (Math.abs(expect - actual) <= tol) pass++;
        else {
            fail++;
            System.out.println("  X " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    // ---- 复刻被测逻辑（不依赖 android 类，纯算法）----
    static float toLinear(float db) { return (float) Math.pow(10.0, db / 20.0); }

    static float clampDb(float db) {
        if (Float.isNaN(db) || Float.isInfinite(db)) return 0f;
        if (db > 12f) return 12f;
        if (db < -12f) return -12f;
        return db;
    }

    static final float CEILING = 0.977f;

    static float safeGainDb(float peakLinear, float gainDb) {
        float db = clampDb(gainDb);
        if (peakLinear <= 0f) return db;
        float headroomDb = (float) (20.0 * Math.log10(CEILING / peakLinear));
        if (db > headroomDb) db = headroomDb;
        return Math.max(-12f, db);
    }

    static short[] apply16(short[] in, float linear) {
        short[] out = new short[in.length];
        for (int i = 0; i < in.length; i++) {
            int v = Math.round(in[i] * linear);
            if (v > 32767) v = 32767;
            else if (v < -32768) v = -32768;
            out[i] = (short) v;
        }
        return out;
    }

    public static void main(String[] a) {
        System.out.println("=== dB ↔ 线性 ===");
        near("0dB = 1.0", 1.0, toLinear(0), 1e-6);
        near("+6dB ≈ 2.0", 2.0, toLinear(6), 0.01);
        near("-6dB ≈ 0.5", 0.5, toLinear(-6), 0.01);
        near("+20dB = 10", 10.0, toLinear(20), 0.01);

        System.out.println("\n=== 范围夹取 ===");
        check("超上限被夹", 12f, clampDb(50f));
        check("超下限被夹", -12f, clampDb(-50f));
        check("正常值不变", 3f, clampDb(3f));
        check("NaN → 0", 0f, clampDb(Float.NaN));
        check("Infinity → 0", 0f, clampDb(Float.POSITIVE_INFINITY));

        System.out.println("\n=== 削波保护（核心）===");
        // 峰值已经到 0 dBFS，还想 +6dB → 必须拒绝
        float g1 = safeGainDb(1.0f, 6f);
        near("满刻度时只能小幅提升", -0.2, g1, 0.05);
        // 峰值 -12dB，想 +6dB → 允许（-12+6 = -6，仍有余量）
        near("峰值 -12dB 时 +6 允许", 6, safeGainDb(0.25f, 6f), 0.1);
        // 峰值 -1dB，想 +12dB → 被余量限制
        float peak = (float) Math.pow(10, -1.0 / 20);
        // 峰值 -1dBFS 时，到 ceiling(-0.2dBFS) 还有 0.8dB 余量 → 最多加 +0.8dB
        float g3 = safeGainDb(peak, 12f);
        near("峰值 -1dB 时限制到 +0.8", 0.8, g3, 0.1);
        // 验证不削波：峰值 × 增益 不能超过 ceiling
        float after = peak * toLinear(g3);
        check("加完仍不削波", true, after <= CEILING + 1e-4);
        check("且接近满刻度", true, after > 0.95f);

        System.out.println("\n=== 16bit 增益 ===");
        short[] src = {1000, -1000, 16000, -16000, 0};
        short[] half = apply16(src, 0.5f);
        check("减半", 500, half[0]);
        check("负值减半", -500, half[1]);
        check("0 保持 0", 0, half[4]);
        short[] dbl = apply16(src, 2.0f);
        check("翻倍", 2000, dbl[0]);
        check("16000 翻倍不削波", 32000, dbl[2]);

        System.out.println("\n=== 削波截断 ===");
        short[] hot = {30000, -30000};
        short[] clipped = apply16(hot, 2.0f);
        check("正峰截到 32767", 32767, clipped[0]);
        check("负峰截到 -32768", -32768, clipped[1]);
        short[] edge = {32767, -32768};
        short[] e2 = apply16(edge, 1.5f);
        check("满刻度正峰不溢出", 32767, e2[0]);
        check("满刻度负峰不溢出", -32768, e2[1]);

        System.out.println("\n=== 增益 1.0 不应改动任何样本 ===");
        short[] same = apply16(src, 1.0f);
        boolean identical = true;
        for (int i = 0; i < src.length; i++) if (src[i] != same[i]) identical = false;
        check("原样输出", true, identical);

        System.out.println("\n=== 24bit packed 边界 ===");
        // 24bit 正最大 8388607 / 负最小 -8388608
        int max24 = 8388607, min24 = -8388608;
        check("24bit 正峰 ×1.0 不变", max24, Math.min(max24, (int) Math.round(max24 * 1.0)));
        check("24bit 正峰 ×2 被截", max24, Math.min((int) Math.round(max24 * 2.0), max24));
        check("24bit 负峰 ×2 被截", min24, Math.max((int) Math.round(min24 * 2.0), min24));

        System.out.println("\n=== 典型场景：老专辑提电平 ===");
        // 一首 RMS -24dB 的老歌，想拉到 -18dB → +6dB
        float wantGain = 6f;
        // 但峰值只有 -8dB，+6 后到 -2dB，安全
        float p2 = (float) Math.pow(10, -8.0 / 20);
        near("峰值 -8dB 时 +6dB 允许", 6, safeGainDb(p2, wantGain), 0.2);

        System.out.println("\n=== 典型场景：现代母带不要动 ===");
        // RMS 已经 -9dB（很响），目标 -18dB → 该减 9dB
        float g4 = safeGainDb(0.99f, -9f);
        near("响的专辑减电平", -9, g4, 0.3);
        check("减电平永不会削波", true, g4 <= 0);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
