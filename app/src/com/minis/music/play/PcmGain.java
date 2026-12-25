package com.minis.music.play;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 把增益作用到 PCM 数据上。
 *
 * 为什么不用 AudioTrack.setVolume()：它只能衰减（0..1），**不能放大**。
 * 响度均衡最常见的需求恰恰是给老录音提电平，所以必须自己处理样本。
 *
 * 所有方法都是纯函数（输入输出都是 byte[]），可以在 JVM 单测里跑。
 *
 * 关于精度：整数格式做乘法必然引入量化误差。16bit 乘完还能保住 ~15bit 有效精度，
 * 听不出来；但**开了响度均衡就不再是 bit-perfect** —— 这是功能本身的代价，
 * 所以必须做成需用户主动打开的开关，不能默认开。
 */
public final class PcmGain {

    private PcmGain() {}

    /** 增益的合理范围：再大就不是"均衡"而是"失真"了 */
    public static final float MAX_DB = 12f;
    public static final float MIN_DB = -12f;

    /** 防止削波再留一点余量（-0.2 dBFS），比顶着 0 好听 */
    private static final float CEILING = 0.977f;   // ≈ -0.2 dBFS

    /** dB → 线性倍数 */
    public static float toLinear(float db) {
        if (db == 0f) return 1f;
        return (float) Math.pow(10.0, db / 20.0);
    }

    /** 把增益夹在合理范围内；非有限值一律当 0（不加不减） */
    public static float clampDb(float db) {
        if (Float.isNaN(db) || Float.isInfinite(db)) return 0f;
        if (db > MAX_DB) return MAX_DB;
        if (db < MIN_DB) return MIN_DB;
        return db;
    }

    /**
     * 增益后会不会削波？
     *
     * @param peakLinear 原始峰值（0..1，1 表示满刻度）
     * @param gainDb     想加的增益
     * @return 安全的增益（不会超过 ceiling）
     */
    public static float safeGainDb(float peakLinear, float gainDb) {
        float db = clampDb(gainDb);
        if (peakLinear <= 0f) return db;
        // 用 dB 比较避免乘爆
        float headroomDb = (float) (20.0 * Math.log10(CEILING / peakLinear));
        if (db > headroomDb) db = headroomDb;
        return Math.max(MIN_DB, db);
    }

    // ------------------------------------------------------------ float32

    /** 就地应用增益到 float 样本 */
    public static void applyFloat(byte[] data, int size, float linear) {
        if (data == null || linear == 1f || size < 4) return;
        int n = (size / 4) * 4;
        FloatBufferView v = new FloatBufferView(data);
        for (int i = 0; i < n / 4; i++) {
            float s = v.get(i) * linear;
            if (s > 1f) s = 1f;
            else if (s < -1f) s = -1f;
            v.set(i, s);
        }
    }

    // ------------------------------------------------------------- 16bit

    /** 就地应用增益到 16bit 小端样本 */
    public static void apply16(byte[] data, int size, float linear) {
        if (data == null || linear == 1f || size < 2) return;
        int n = (size / 2) * 2;
        for (int i = 0; i < n; i += 2) {
            int lo = data[i] & 0xFF;
            int hi = data[i + 1];
            int s = (hi << 8) | lo;                 // 有符号 short
            int v = Math.round(s * linear);
            if (v > 32767) v = 32767;
            else if (v < -32768) v = -32768;
            data[i] = (byte) (v & 0xFF);
            data[i + 1] = (byte) ((v >> 8) & 0xFF);
        }
    }

    // ------------------------------------------------------ 24bit packed

    /** 就地应用增益到 24bit packed 小端样本（每样本 3 字节） */
    public static void apply24(byte[] data, int size, float linear) {
        if (data == null || linear == 1f || size < 3) return;
        int n = (size / 3) * 3;
        for (int i = 0; i < n; i += 3) {
            int s = (data[i] & 0xFF)
                    | ((data[i + 1] & 0xFF) << 8)
                    | (data[i + 2] << 16);          // 最高字节带符号
            int v = Math.round(s * linear);
            if (v > 8388607) v = 8388607;
            else if (v < -8388608) v = -8388608;
            data[i] = (byte) (v & 0xFF);
            data[i + 1] = (byte) ((v >> 8) & 0xFF);
            data[i + 2] = (byte) ((v >> 16) & 0xFF);
        }
    }

    // ------------------------------------------------------------- 32bit

    /** 就地应用增益到 32bit 小端整数样本 */
    public static void apply32(byte[] data, int size, float linear) {
        if (data == null || linear == 1f || size < 4) return;
        int n = (size / 4) * 4;
        ByteBuffer b = ByteBuffer.wrap(data, 0, n).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < n; i += 4) {
            int s = b.getInt(i);
            long v = Math.round(s * (double) linear);
            if (v > Integer.MAX_VALUE) v = Integer.MAX_VALUE;
            else if (v < Integer.MIN_VALUE) v = Integer.MIN_VALUE;
            b.putInt(i, (int) v);
        }
    }

    /**
     * 按编码类型分派。
     *
     * @param encoding AudioFormat.ENCODING_* 之一
     */
    public static void apply(byte[] data, int size, float linear, int encoding) {
        if (linear == 1f || data == null || size <= 0) return;
        switch (encoding) {
            case android.media.AudioFormat.ENCODING_PCM_FLOAT:
                applyFloat(data, size, linear);
                break;
            case android.media.AudioFormat.ENCODING_PCM_16BIT:
                apply16(data, size, linear);
                break;
            case android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED:
                apply24(data, size, linear);
                break;
            case android.media.AudioFormat.ENCODING_PCM_32BIT:
                apply32(data, size, linear);
                break;
            default:
                break;      // 8bit / 未知编码：不做处理，宁可不动也不弄坏
        }
    }

    /** 小工具：把 byte[] 当 float 数组读写，避免额外分配 */
    private static final class FloatBufferView {
        private final ByteBuffer buf;

        FloatBufferView(byte[] data) {
            buf = ByteBuffer.wrap(data).order(ByteOrder.nativeOrder());
        }

        float get(int i) {
            return buf.getFloat(i * 4);
        }

        void set(int i, float v) {
            buf.putFloat(i * 4, v);
        }
    }
}
