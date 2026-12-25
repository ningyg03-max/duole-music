import com.minis.music.play.HiResPlayer;

import android.media.AudioFormat;

/**
 * 音频格式选择测试 —— 专门针对「乱唱」那个 bug。
 *
 * 根因：拿 AudioTrack 的编码去解读码器缓冲区。解码器实际输出格式必须由
 * INFO_OUTPUT_FORMAT_CHANGED 决定，猜错一位就是一片噪音。
 */
public class AudioFormatTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    static void checkArr(String what, int[] expect, int[] actual) {
        boolean ok = expect.length == actual.length;
        if (ok) for (int i = 0; i < expect.length; i++) if (expect[i] != actual[i]) ok = false;
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + java.util.Arrays.toString(expect)
                    + "] 实际[" + java.util.Arrays.toString(actual) + "]");
        }
    }

    public static void main(String[] a) {
        System.out.println("=== 解码器已告知格式时必须听它的 ===");

        // 解码器输出 16bit / 44.1k，源标签写的是 192k/24bit（很多 FLAC 就是这样）
        checkArr("16bit 44.1k 优先于源标签 192k",
                new int[]{44100, 2, AudioFormat.ENCODING_PCM_16BIT},
                HiResPlayer.pickFormat(true, 44100, 2, AudioFormat.ENCODING_PCM_16BIT,
                        192000, 2));

        // 解码器输出 float 32bit
        checkArr("float 输出要原样保留",
                new int[]{96000, 2, AudioFormat.ENCODING_PCM_FLOAT},
                HiResPlayer.pickFormat(true, 96000, 2, AudioFormat.ENCODING_PCM_FLOAT,
                        96000, 2));

        // 解码器输出真 24bit
        checkArr("24bit packed 原样保留",
                new int[]{192000, 2, AudioFormat.ENCODING_PCM_24BIT_PACKED},
                HiResPlayer.pickFormat(true, 192000, 2,
                        AudioFormat.ENCODING_PCM_24BIT_PACKED, 192000, 2));

        // 单声道文件
        checkArr("单声道",
                new int[]{48000, 1, AudioFormat.ENCODING_PCM_16BIT},
                HiResPlayer.pickFormat(true, 48000, 1, AudioFormat.ENCODING_PCM_16BIT,
                        48000, 1));

        System.out.println("\n=== 格式未知时用源信息兜底 ===");
        checkArr("未知 → 源采样率 + 16bit",
                new int[]{192000, 2, AudioFormat.ENCODING_PCM_16BIT},
                HiResPlayer.pickFormat(false, 0, 0, 0, 192000, 2));

        checkArr("未知且源声道为 0 → 双声道",
                new int[]{44100, 2, AudioFormat.ENCODING_PCM_16BIT},
                HiResPlayer.pickFormat(false, 0, 0, 0, 44100, 0));

        System.out.println("\n=== 每采样字节数 ===");
        check("8bit", 1, HiResPlayer.bytesPerSample(AudioFormat.ENCODING_PCM_8BIT));
        check("16bit", 2, HiResPlayer.bytesPerSample(AudioFormat.ENCODING_PCM_16BIT));
        check("24bit packed", 3,
                HiResPlayer.bytesPerSample(AudioFormat.ENCODING_PCM_24BIT_PACKED));
        check("32bit", 4, HiResPlayer.bytesPerSample(AudioFormat.ENCODING_PCM_32BIT));
        check("float", 4, HiResPlayer.bytesPerSample(AudioFormat.ENCODING_PCM_FLOAT));

        System.out.println("\n=== 写入长度对齐到帧边界 ===");
        // 立体声 16bit，每帧 4 字节
        check("16bit 立体声 1000 → 1000", 1000,
                HiResPlayer.alignLength(1000, AudioFormat.ENCODING_PCM_16BIT, 2));
        check("16bit 立体声 999 → 996", 996,
                HiResPlayer.alignLength(999, AudioFormat.ENCODING_PCM_16BIT, 2));
        check("16bit 立体声 1001 → 1000", 1000,
                HiResPlayer.alignLength(1001, AudioFormat.ENCODING_PCM_16BIT, 2));

        // 立体声 24bit，每帧 6 字节
        check("24bit 立体声 1200 → 1200", 1200,
                HiResPlayer.alignLength(1200, AudioFormat.ENCODING_PCM_24BIT_PACKED, 2));
        check("24bit 立体声 1201 → 1200", 1200,
                HiResPlayer.alignLength(1201, AudioFormat.ENCODING_PCM_24BIT_PACKED, 2));
        check("24bit 立体声 1205 → 1200", 1200,
                HiResPlayer.alignLength(1205, AudioFormat.ENCODING_PCM_24BIT_PACKED, 2));

        // 单声道 16bit，每帧 2 字节
        check("16bit 单声道 1001 → 1000", 1000,
                HiResPlayer.alignLength(1001, AudioFormat.ENCODING_PCM_16BIT, 1));

        // float 立体声，每帧 8 字节
        check("float 立体声 8001 → 8000", 8000,
                HiResPlayer.alignLength(8001, AudioFormat.ENCODING_PCM_FLOAT, 2));

        System.out.println("\n=== 边界 ===");
        check("长度 0", 0,
                HiResPlayer.alignLength(0, AudioFormat.ENCODING_PCM_16BIT, 2));
        check("声道为 0 不崩", 100,
                HiResPlayer.alignLength(100, AudioFormat.ENCODING_PCM_16BIT, 0));

        System.out.println("\n=== 采样率显示（44.1 不能显示成 44）===");
        check("44100", "44.1kHz", HiResPlayer.OutputInfo.khz(44100));
        check("48000", "48kHz", HiResPlayer.OutputInfo.khz(48000));
        check("96000", "96kHz", HiResPlayer.OutputInfo.khz(96000));
        check("192000", "192kHz", HiResPlayer.OutputInfo.khz(192000));
        check("88200", "88.2kHz", HiResPlayer.OutputInfo.khz(88200));
        check("176400", "176.4kHz", HiResPlayer.OutputInfo.khz(176400));
        check("22050", "22.1kHz", HiResPlayer.OutputInfo.khz(22050));
        check("0 不崩", "?kHz", HiResPlayer.OutputInfo.khz(0));
        check("负数不崩", "?kHz", HiResPlayer.OutputInfo.khz(-1));

        System.out.println("\n=== 播放位置推算 ===");
        // 从 0 开始，head 走了 44100 帧（1 秒）
        check("起始 0 + 1 秒", 1000,
                HiResPlayer.computePositionMs(0, 44100, 0, 44100));
        check("起始 0 + 2 秒", 2000,
                HiResPlayer.computePositionMs(0, 88200, 0, 44100));

        // seek 到 60 秒：headAtSeek 记录当时的 head（比如 44100），之后又走了 44100 帧
        check("seek 到 60s 后又播 1 秒", 61000,
                HiResPlayer.computePositionMs(60000000L, 88200, 44100, 44100));

        // head 比基准还小（flush 边界）不能算出负数
        check("head 小于基准时钳到起始", 60000,
                HiResPlayer.computePositionMs(60000000L, 10000, 44100, 44100));

        // 192kHz 下 192000 帧 = 1 秒
        check("192kHz 1 秒", 1000,
                HiResPlayer.computePositionMs(0, 192000, 0, 192000));
        check("sampleRate 为 0 不崩", 500,
                HiResPlayer.computePositionMs(500000, 999, 0, 0));

        System.out.println("\n=== 缓冲大小（限制 seek 延迟）===");
        // 公式：max(minBuf, min(minBuf*2, 250ms数据量))
        // 250ms 数据量 = rate * 每帧字节 / 4

        // 44.1k 16bit 立体声：每帧 4 字节 → 250ms = 44100 字节
        // 情况 A：minBuf 很小，minBuf*2 都没到 250ms → 取 minBuf*2
        check("A: minBuf*2 未超上限", 8000,
                HiResPlayer.pickBufferBytes(4000, 44100, 2,
                        AudioFormat.ENCODING_PCM_16BIT));

        // 情况 B：minBuf 在 [125ms, 250ms] 之间，minBuf*2 超上限 → 被裁到 250ms
        check("B: minBuf*2 超上限时裁到 250ms", 44100,
                HiResPlayer.pickBufferBytes(30000, 44100, 2,
                        AudioFormat.ENCODING_PCM_16BIT));

        // 情况 C：minBuf 自己就超过 250ms → 必须听系统的，不能比它小
        check("C: minBuf 已超上限时听系统的", 200000,
                HiResPlayer.pickBufferBytes(200000, 44100, 2,
                        AudioFormat.ENCODING_PCM_16BIT));

        // 192k float 立体声：每帧 8 字节 → 250ms = 384000 字节
        check("192k float: minBuf*2", 16384,
                HiResPlayer.pickBufferBytes(8192, 192000, 2,
                        AudioFormat.ENCODING_PCM_FLOAT));
        check("192k float: 超上限时裁到 384000", 384000,
                HiResPlayer.pickBufferBytes(200000, 192000, 2,
                        AudioFormat.ENCODING_PCM_FLOAT));

        // 单声道 16bit：每帧 2 字节 → 250ms = 22050
        check("单声道 250ms", 22050,
                HiResPlayer.pickBufferBytes(15000, 44100, 1,
                        AudioFormat.ENCODING_PCM_16BIT));

        check("rate 为 0 不崩", true,
                HiResPlayer.pickBufferBytes(4096, 0, 2, AudioFormat.ENCODING_PCM_16BIT) >= 4096);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
