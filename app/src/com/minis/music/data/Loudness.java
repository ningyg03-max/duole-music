package com.minis.music.data;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Build;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/**
 * 响度分析：算出每首歌该加多少 dB，让切歌时音量别差那么多。
 *
 * 为什么需要：曲库横跨几十年，母带电平差异很大 ——
 * 1999 年的专辑整体偏轻，现代流媒体母带压得很响。同一台设备同一个音量，
 * 切歌时能差 6~10 dB。流媒体平台有响度归一，本地播放没有。
 *
 * 算法用的是简化的 RMS 归一（接近 ReplayGain 的思路）：
 *   1. 解码整首歌，累加平方和 → 得 RMS
 *   2. 同时记录峰值，用来防止增益后削波
 *   3. 增益 = 目标 RMS - 本曲 RMS，再被峰值余量夹住
 *
 * 为什么要峰值：只按 RMS 提电平，动态大的歌会在最强的那一下爆掉。
 * 所以最终增益取 min(RMS 需要的, 峰值允许的)。
 *
 * 分析很便宜（85MB 的 FLAC 解码不到 1 秒），但仍然放后台做，
 * 播一首算一首，不阻塞任何东西。
 */
public final class Loudness {

    /** 目标 RMS（dBFS）。比常见 ReplayGain 目标略低，留动态余地 */
    private static final float TARGET_RMS_DB = -18f;

    /** 分析期间静音的阈值：整首都比这个安静就说明是静音文件，别硬提 */
    private static final float SILENCE_RMS_DB = -60f;

    private Loudness() {}

    /** 分析结果 */
    public static final class Gain {
        public float rmsDb = 0f;
        public float peakDb = 0f;
        /** 建议增益（已经过削波保护） */
        public float gainDb = 0f;
        public boolean ok = false;
    }

    /**
     * 分析一个音频文件，返回建议增益。
     *
     * 这是耗时操作（要完整解码一遍），**必须在后台线程调用**。
     */
    public static Gain analyze(Context c, String path) {
        Gain g = new Gain();
        MediaExtractor ex = null;
        MediaCodec codec = null;
        try {
            ex = new MediaExtractor();
            if (path != null && path.startsWith("content://")) {
                ex.setDataSource(c, Uri.parse(path), null);
            } else {
                ex.setDataSource(path);
            }

            int trackIndex = -1;
            MediaFormat format = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    trackIndex = i;
                    format = f;
                    break;
                }
            }
            if (trackIndex < 0 || format == null) return g;
            ex.selectTrack(trackIndex);

            String mime = format.getString(MediaFormat.KEY_MIME);
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(format, null, null, 0);
            codec.start();

            Accum acc = new Accum();
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            int guard = 0;
            final long startedAt = System.currentTimeMillis();

            while (true) {
                if (guard++ > 4_000_000) break;      // 防御：正常文件远达不到
                // 墙钟上限：超长/超大文件不硬啃。宁可这次不调电平，
                // 也不能让一个文件把后台线程占住几十秒。
                if ((guard & 0x3F) == 0
                        && System.currentTimeMillis() - startedAt > ANALYZE_TIMEOUT_MS) {
                    com.minis.music.util.CrashLog.log("Loudness", "分析超时，放弃");
                    break;
                }

                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(10000);
                    if (inIdx >= 0) {
                        ByteBuffer in = codec.getInputBuffer(inIdx);
                        int n = in == null ? -1 : ex.readSampleData(in, 0);
                        if (n < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            long pts = ex.getSampleTime();
                            codec.queueInputBuffer(inIdx, 0, n, pts, 0);
                            ex.advance();
                        }
                    }
                }

                int outIdx = codec.dequeueOutputBuffer(bi, 10000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    acc.setFormat(codec.getOutputFormat());
                } else if (outIdx >= 0) {
                    ByteBuffer out = codec.getOutputBuffer(outIdx);
                    if (out != null && bi.size > 0) {
                        out.position(bi.offset);
                        out.limit(bi.offset + bi.size);
                        acc.feed(out, bi.size);
                    }
                    // 只取前 60 秒（presentationTimeUs 单位是微秒）
                    if (bi.presentationTimeUs > ANALYZE_WINDOW_MS * 1000) {
                        break;
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (inputDone && acc.samples == 0) break;    // 空文件
                }
            }

            return acc.finish();
        } catch (Throwable e) {
            com.minis.music.util.CrashLog.soft("loudness", e);
            return g;
        } finally {
            try { if (codec != null) { codec.stop(); codec.release(); } } catch (Throwable ignored) {}
            try { if (ex != null) ex.release(); } catch (Throwable ignored) {}
        }
    }

    /** 累加器：边解码边算平方和与峰值，不存整首歌 */
    private static final class Accum {
        long samples;
        double sumSquares;
        double peak = 0;
        int encoding = -1;

        void setFormat(MediaFormat f) {
            if (f == null) return;
            int enc = -1;
            if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                enc = f.getInteger(MediaFormat.KEY_PCM_ENCODING);
            }
            encoding = enc;
        }

        void feed(ByteBuffer buf, int size) {
            // 按编码解析成 -1..1 的浮点
            if (encoding == android.media.AudioFormat.ENCODING_PCM_FLOAT) {
                float[] f = new float[size / 4];
                ByteBuffer b = buf.duplicate().order(ByteOrder.nativeOrder());
                b.asFloatBuffer().get(f, 0, f.length);
                for (float v : f) accumulate(v);
            } else if (encoding == android.media.AudioFormat.ENCODING_PCM_8BIT) {
                for (int i = 0; i < size; i++) {
                    float v = ((buf.get(i) & 0xFF) - 128) / 128f;
                    accumulate(v);
                }
            } else if (encoding == android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED) {
                int n = (size / 3) * 3;
                for (int i = 0; i < n; i += 3) {
                    int v = (buf.get(i) & 0xFF)
                            | ((buf.get(i + 1) & 0xFF) << 8)
                            | (buf.get(i + 2) << 16);
                    accumulate(v / 8388608f);
                }
            } else if (encoding == android.media.AudioFormat.ENCODING_PCM_32BIT) {
                ByteBuffer b = buf.duplicate().order(ByteOrder.LITTLE_ENDIAN);
                for (int i = 0; i + 4 <= size; i += 4) {
                    accumulate((float) (b.getInt(i) / 2147483648.0));
                }
            } else {
                // 默认按 16bit 处理（绝大多数解码器输出）
                ByteBuffer b = buf.duplicate().order(ByteOrder.LITTLE_ENDIAN);
                for (int i = 0; i + 2 <= size; i += 2) {
                    accumulate(b.getShort(i) / 32768f);
                }
            }
        }

        private void accumulate(float v) {
            if (v > 1f) v = 1f;
            else if (v < -1f) v = -1f;
            sumSquares += (double) v * v;
            double a = Math.abs(v);
            if (a > peak) peak = a;
            samples++;
        }

        Gain finish() {
            Gain g = new Gain();
            if (samples <= 0) return g;
            double rms = Math.sqrt(sumSquares / samples);
            if (rms <= 1e-7) return g;                    // 全静音

            g.rmsDb = (float) (20.0 * Math.log10(rms));
            g.peakDb = (float) (20.0 * Math.log10(peak <= 0 ? 1e-7 : peak));

            if (g.rmsDb < SILENCE_RMS_DB) return g;       // 几乎没声音，不动它

            float want = TARGET_RMS_DB - g.rmsDb;
            // 峰值余量：加了不能超过 -0.2 dBFS
            float headroom = -0.2f - g.peakDb;
            float gain = Math.min(want, headroom);
            g.gainDb = com.minis.music.play.PcmGain.safeGainDb((float) peak, gain);
            g.ok = true;
            return g;
        }
    }

    // ------------------------------------------------------------ 后台队列

    /**
     * 扫描期间不分析。
     *
     * 两个重活同时干会互相拖：扫描要读 100 多个文件，分析要整首解码，
     * 一起跑会把存储和 CPU 全占满 —— 用户遇到的就是扫描卡死。
     * 扫描完再分析，反正增益是"下次播放生效"，不急这一会儿。
     */
    private static volatile boolean scanning = false;

    /**
     * 播放中标志。
     *
     * ★ 播放期间**绝对不做分析**。原因：分析要自己开一个 MediaCodec
     *   去解码整个文件，而播放那边已经占着一个。很多设备（尤其是三星）
     *   同时可用的硬件解码器实例很少，第二个实例起来后第一个会被暂停/复位 ——
     *   表现就是「音乐偶尔突然停了，点一下又能继续」。
     *   日志里反复出现「Loudness 分析超时」也印证了它在和播放抢资源。
     */
    private static volatile boolean playing = false;

    public static void setPlaying(boolean on) {
        playing = on;
        if (!on) wake();        // 暂停了，可以把积压的分析跑掉
    }

    private static final Object WAKE = new Object();

    private static void wake() {
        synchronized (WAKE) {
            WAKE.notifyAll();
        }
    }

    public static void setScanning(boolean on) {
        scanning = on;
    }

    /** 单首分析的墙钟上限：超时就放弃（当作"不需要增益"） */
    private static final long ANALYZE_TIMEOUT_MS = 8000L;

    /**
     * 只分析前多少秒。
     *
     * 不需要整首：前 60 秒足够算出稳定的 RMS 估计，
     * 而且解码量小了 4~10 倍，对播放的干扰几乎为零。
     * 之前分析整首 100MB 的 FLAC 要好几秒，正是"偶尔卡一下/停一下"的来源。
     */
    private static final long ANALYZE_WINDOW_MS = 60_000L;

    private static Thread worker;
    private static final java.util.Set<String> PENDING =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    /**
     * 后台分析排队。
     *
     * 设计成"播到哪首算哪首"而不是"启动时全扫一遍"：
     * 75 首一口气分析要几十秒，用户开机就想听歌，不能等。
     * 慢慢播，增益数据自然累积，第二遍听的时候就已经生效了。
     */
    public static void request(final Context c, final String path) {
        if (path == null || path.length() == 0) return;
        if (scanning) return;                              // 扫描期间不掺和
        if (playing) return;                               // 播放期间不掺和（会抢解码器）

        if (!PENDING.add(path)) return;                    // 已在队列里

        synchronized (Loudness.class) {
            if (worker == null || !worker.isAlive()) {
                worker = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        drain(c);
                    }
                }, "loudness-worker");
                worker.setPriority(Thread.MIN_PRIORITY);   // 别抢播放的 CPU
                worker.start();
            }
        }
    }

    private static void drain(Context c) {
        while (true) {
            String path;
            synchronized (PENDING) {
                if (PENDING.isEmpty()) return;
                path = PENDING.iterator().next();
                PENDING.remove(path);
            }
            // 等播放停下来再干活
            int guard = 0;
            while ((playing || scanning) && guard++ < 600) {
                synchronized (WAKE) {
                    try {
                        WAKE.wait(500);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
            if (playing || scanning) continue;      // 等太久就放弃这一轮

            try {
                Track t = LibraryHolder.find(c, path);
                if (t == null) continue;
                if (t.gainDb != Float.MIN_VALUE) continue;   // 已经算过
                Gain g = analyze(c, path);
                if (!g.ok) {
                    // 分析失败也要标记，否则每次播放都会重试
                    t.gainDb = 0f;
                } else {
                    t.gainDb = g.gainDb;
                }
                LibraryHolder.persist(c);
            } catch (Throwable e) {
                com.minis.music.util.CrashLog.soft("loudness.drain", e);
            }
        }
    }

    /**
     * 分析器需要"找到曲目对象并存回缓存"，但它不该硬依赖 Library 单例。
     * 这里留一个可替换的钩子：App 启动时把真实实现塞进来。
     */
    public interface Holder {
        Track find(Context c, String path);
        void persist(Context c);
    }

    private static Holder holder = new Holder() {
        @Override public Track find(Context c, String path) { return null; }
        @Override public void persist(Context c) {}
    };

    public static void setHolder(Holder h) {
        if (h != null) holder = h;
    }

    /** 内部转发，省掉调用方的空判断 */
    private static final class LibraryHolder {
        static Track find(Context c, String path) { return holder.find(c, path); }
        static void persist(Context c) { holder.persist(c); }
    }
}
