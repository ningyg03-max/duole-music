package com.minis.music.play;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Build;
import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 高解析播放内核：MediaCodec 解码 → float PCM → AudioTrack。
 *
 * 为什么不用 MediaPlayer：
 *   MediaPlayer 的输出被系统混音器限制在 16bit / 设备默认采样率（通常 48kHz），
 *   192kHz/24bit 的 FLAC 走它会被降规。这里走 MediaCodec 直出 PCM，
 *   Android 14+ 还能用 setPreferredMixerAttributes() 申请 192kHz/24bit/float。
 *
 * 能拿到什么、拿不到什么（说清楚，别过度承诺）：
 *   - 24bit 精度能保住（float PCM 通路）
 *   - 采样率能向系统申请源文件的值，但**系统可以拒绝**，拒绝就自动降
 *   - **做不到 bit-perfect**：Android 不给第三方 App USB 独占
 *   - 蓝牙链路上没有任何意义（耳机侧必然重新有损编码）
 */
public class HiResPlayer {

    private static final String TAG = "HiResPlayer";

    /** 实际生效的输出格式，给界面显示 */
    public static class OutputInfo {
        public int sampleRate;
        public int channels;
        public int encoding;
        public int srcSampleRate;
        public int srcBits;
        public String srcMime = "";
        public boolean hiResRequested;
        public boolean hiResGranted;
        public int mixerBehavior;
        public String deviceName = "";

        /** 是真·位完美（需要 USB DAC 且系统同意） */
        public boolean isBitPerfect() {
            return hiResGranted && mixerBehavior
                    == android.media.AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT;
        }

        public String encodingName() {
            if (encoding == AudioFormat.ENCODING_PCM_FLOAT) return "FLOAT";
            if (encoding == AudioFormat.ENCODING_PCM_24BIT_PACKED) return "24bit";
            if (encoding == AudioFormat.ENCODING_PCM_32BIT) return "32bit";
            if (encoding == AudioFormat.ENCODING_PCM_16BIT) return "16bit";
            if (encoding == AudioFormat.ENCODING_PCM_8BIT) return "8bit";
            return "?";
        }

        public String describe() {
            return khz(sampleRate) + " / " + encodingName();
        }

        public String sourceDescribe() {
            if (srcSampleRate <= 0) return "";
            return khz(srcSampleRate) + "/" + srcBits + "bit";
        }

        /** 44100 要显示成 44.1kHz，不是 44kHz —— 整数除法会丢掉那 0.1 */
        public static String khz(int hz) {
            if (hz <= 0) return "?kHz";
            if (hz % 1000 == 0) return (hz / 1000) + "kHz";
            return String.format(java.util.Locale.US, "%.1fkHz", hz / 1000.0);
        }

        /** 是解码器降的采样率，还是混音器降的？两种原因不一样 */
        public boolean downgradeByDecoder() {
            return srcSampleRate > 0 && sampleRate < srcSampleRate;
        }

        /** 是否被降规（源规格高于实际输出） */
        public boolean isDowngraded() {
            if (srcSampleRate <= 0) return false;
            return sampleRate < srcSampleRate
                    || (srcBits > 16 && encoding != AudioFormat.ENCODING_PCM_FLOAT);
        }
    }

    public interface Listener {
        void onPrepared(OutputInfo info, int durationMs);

        void onProgress(int positionMs);

        void onCompleted();

        void onError(String msg);
    }

    private final Listener listener;

    private MediaExtractor extractor;
    private MediaCodec codec;
    /**
     * 「当前这首歌」是否真的准备好了。
     *
     * ★ 不能用 codec != null 判断：stopSilently() 故意不释放 codec
     *   （省掉重复创建开销），于是切歌后 codec 还指着**上一首**，
     *   isPrepared() 仍然返回 true → toggle() 去 start 那个旧 codec，
     *   表现为"点了播放没反应"或"播的是上一首"。
     */
    private boolean prepared;

    /**
     * 响度均衡的线性增益（1.0 = 不动）。
     * 由 PlayerService 在 play() 时按歌曲和自己的开关设置好。
     */
    private float gainLinear = 1f;
    private AudioTrack track;
    private Thread thread;
    private volatile boolean playing = false;
    private volatile boolean released = false;
    /**
     * seek 请求。UI 线程只置这个标志，真正的 flush 由解码线程在轮次开始时自己做。
     *
     * 为什么不在 UI 线程直接 flush：MediaCodec.flush() 与解码线程并发操作不安全；
     * 而如果拿锁去等，就会堵在 track.write(WRITE_BLOCKING) 上 ——
     * 这就是之前"拖进度条声音卡住"的原因。
     */
    private volatile boolean seekRequested = false;
    private volatile int seekTargetMs = 0;
    private final Object seekLock = new Object();

    /** 解码进度标志提升为成员，seek 之后要重置 */
    /** seek 后需要做一次淡入，避免爆音 */
    private volatile boolean needVolumeRamp = false;
    private volatile boolean inputDone = false;
    private volatile boolean outputDone = false;

    /** 解码器真实输出的格式。AudioTrack 必须严格按这个建 —— 不做任何转换。 */
    private int decEncoding = AudioFormat.ENCODING_PCM_16BIT;
    private int decSampleRate = 44100;
    private int decChannels = 2;
    private boolean decFormatKnown = false;

    private android.media.AudioManager am;
    private android.content.Context appCtx;

    private long durationUs = 0;
    private long startUs = 0;
    /** 最后一次 seek 时的 AudioTrack head position（flush 后它不会归零，要自己扣） */
    private long headAtSeek = 0;
    private int sampleRate = 48000;
    private int channels = 2;
    private final OutputInfo info = new OutputInfo();

    public HiResPlayer(Listener l) {
        this.listener = l;
    }

    public OutputInfo outputInfo() {
        return info;
    }

    // ---------------------------------------------------------------- 加载
    public boolean prepare(String path) {
        release();
        // release() 之后 released 保持 true（用于让旧解码线程退出），
        // 开始新一次播放前必须复位，否则 start() 起的新线程会立刻退出。
        released = false;
        decFormatKnown = false;
        decEncoding = AudioFormat.ENCODING_PCM_16BIT;
        seekRequested = false;
        inputDone = false;
        outputDone = false;
        needVolumeRamp = false;
        headAtSeek = 0;
        try {
            extractor = new MediaExtractor();
            // SAF 下是 content:// —— MediaExtractor 需要 Context 版本（API 23+）
            if (path.startsWith("content://")) {
                extractor.setDataSource(appCtx, android.net.Uri.parse(path), null);
            } else {
                extractor.setDataSource(path);
            }

            int trackIndex = -1;
            MediaFormat format = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    trackIndex = i;
                    format = f;
                    break;
                }
            }
            if (trackIndex < 0 || format == null) {
                fail("这个文件里没有音频轨");
                return false;
            }
            extractor.selectTrack(trackIndex);

            String mime = format.getString(MediaFormat.KEY_MIME);
            info.srcMime = mime == null ? "" : mime;
            sampleRate = getInt(format, MediaFormat.KEY_SAMPLE_RATE, 44100);
            channels = getInt(format, MediaFormat.KEY_CHANNEL_COUNT, 2);
            info.srcSampleRate = sampleRate;

            int enc = getInt(format, MediaFormat.KEY_PCM_ENCODING, -1);
            info.srcBits = enc == AudioFormat.ENCODING_PCM_FLOAT ? 32 : 16;
            // 解码器报的位深不可靠，用源采样率 + 常见规律推测：>=88.2kHz 基本都是 24bit
            if (info.srcBits <= 16 && sampleRate >= 88200) info.srcBits = 24;

            if (format.containsKey(MediaFormat.KEY_DURATION)) {
                durationUs = format.getLong(MediaFormat.KEY_DURATION);
            }

            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(format, null, null, 0);
            codec.start();

            // AudioTrack 不在这里建：要等解码器通过 INFO_OUTPUT_FORMAT_CHANGED
            // 告诉我们它到底输出什么格式（16bit / 32bit / float），
            // 按猜测的格式建会得到一片噪音。

            prepared = true;
            if (listener != null) {
                listener.onPrepared(info, (int) (durationUs / 1000));
            }
            return true;
        } catch (Throwable e) {
            Log.w(TAG, "prepare failed", e);
            // ★ 失败也要收干净：codec 可能已经 create 出来但 configure/start 失败，
            //   留着它会让 isPrepared() 返回 true（见 prepared 的注释）
            prepared = false;
            try {
                if (codec != null) {
                    codec.stop();
                    codec.release();
                }
            } catch (Throwable ignored) {}
            codec = null;
            fail("打不开这个文件：" + e.getClass().getSimpleName());
            return false;
        }
    }

    private static int getInt(MediaFormat f, String key, int def) {
        try {
            if (!f.containsKey(key)) return def;
            return f.getInteger(key);
        } catch (Throwable e) {
            return def;
        }
    }

    /**
     * 用解码器的真实输出格式建 AudioTrack —— **不做任何位深/采样率转换**。
     *
     * 之前这里犯了个错：按「我给 AudioTrack 设置的编码」去解读码器缓冲区，
     * 而解码器实际输出可能是 16bit / 32bit / float。格式一对不上就是一片噪音，
     * 听起来就是"乱唱"。所以 AudioTrack 的格式必须等于解码器输出格式。
     *
     * setPreferredMixerAttributes 是另一回事：那是告诉系统混音器
     * 「我希望这一路用 192kHz/24bit 且不做重采样」，属于混音器层面，
     * 与 AudioTrack 的数据容器格式无关。申请失败也不影响正常播放。
     */
    /** 选择 AudioTrack 应当使用的格式：{rate, channels, encoding} */
    public static int[] pickFormat(boolean decKnown, int decRate, int decCh, int decEnc,
                                   int srcRate, int srcCh) {
        if (decKnown) {
            // 解码器说了算 —— 它就是实际输出的格式
            return new int[]{decRate, decCh, decEnc};
        }
        // 还没收到格式变更通知时用源信息兜底
        return new int[]{srcRate, srcCh > 0 ? srcCh : 2,
                AudioFormat.ENCODING_PCM_16BIT};
    }

    /**
     * 选 AudioTrack 缓冲大小。
     *
     * 上限取「系统最小值×2」和「250ms 数据量」中的较小者，再与最小值取大。
     * 为什么限制上限：缓冲越大，seek 之后要重新填满才出声，延迟越明显。
     * 192kHz float 立体声的系统最小缓冲可能到 1.5MB，乘 2 就是 3MB。
     */
    public static int pickBufferBytes(int minBuf, int rate, int channels, int encoding) {
        int bytesPerFrame = bytesPerSample(encoding) * Math.max(1, channels);
        int quarterSecond = rate * bytesPerFrame / 4;
        if (quarterSecond <= 0) return Math.max(minBuf, 4096);
        return Math.max(minBuf, Math.min(minBuf * 2, quarterSecond));
    }

    /** 播放位置推算：result = startUs/1000 + (head - headAtSeek) * 1000 / rate */
    public static int computePositionMs(long startUs, long head, long headAtSeek, int sampleRate) {
        if (sampleRate <= 0) return (int) (startUs / 1000);
        long played = head - headAtSeek;
        if (played < 0) played = 0;
        return (int) (startUs / 1000 + played * 1000L / sampleRate);
    }

    /** 每个采样占几个字节（用来校验写入长度是否对齐） */
    public static int bytesPerSample(int encoding) {
        if (encoding == AudioFormat.ENCODING_PCM_8BIT) return 1;
        if (encoding == AudioFormat.ENCODING_PCM_16BIT) return 2;
        if (encoding == AudioFormat.ENCODING_PCM_24BIT_PACKED) return 3;
        if (encoding == AudioFormat.ENCODING_PCM_FLOAT) return 4;
        if (encoding == AudioFormat.ENCODING_PCM_32BIT) return 4;
        return 2;
    }

    /** 写入前把长度裁到帧边界，避免 AudioTrack 拒收或播出错位声音 */
    public static int alignLength(int size, int encoding, int channels) {
        int unit = bytesPerSample(encoding) * Math.max(1, channels);
        if (unit <= 0) return size;
        return size - (size % unit);
    }

    private void createAudioTrack() {
        int[] sel = pickFormat(decFormatKnown, decSampleRate, decChannels, decEncoding,
                sampleRate, channels);
        int rate = sel[0];
        int ch = sel[1];
        int enc = sel[2];

        int minBuf = AudioTrack.getMinBufferSize(rate, channelMask(ch), enc);
        if (minBuf <= 0) {
            // 这个组合不被接受：退回 16bit 同采样率
            enc = AudioFormat.ENCODING_PCM_16BIT;
            minBuf = AudioTrack.getMinBufferSize(rate, channelMask(ch), enc);
        }
        if (minBuf <= 0) {
            rate = 48000;
            enc = AudioFormat.ENCODING_PCM_16BIT;
            minBuf = AudioTrack.getMinBufferSize(rate, channelMask(ch), enc);
        }
        if (minBuf <= 0) minBuf = 48000 * 2 * 2;

        // 缓冲越大，seek 之后要重新填满才出声，延迟越明显。
        // 192kHz float 立体声的 minBuf 可能到 1.5MB，乘 2 就是 3MB —— 太夸张了。
        // 限制在 250ms 以内，取两者较大值（不能低于系统要求的最小值）。
        int bufBytes = pickBufferBytes(minBuf, rate, ch, enc);

        AudioFormat fmt = new AudioFormat.Builder()
                .setEncoding(enc)
                .setSampleRate(rate)
                .setChannelMask(channelMask(ch))
                .build();

        AudioTrack old = track;
        AudioTrack created = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build())
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(bufBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        if (created.getState() != AudioTrack.STATE_INITIALIZED) {
            int state = created.getState();
            try {
                created.release();
            } catch (Throwable ignored) {}
            throw new IllegalStateException("AudioTrack 初始化失败 state=" + state
                    + " rate=" + rate + " enc=" + enc);
        }
        track = created;
        if (old != null) {
            try {
                old.release();
            } catch (Throwable ignored) {}
        }

        info.sampleRate = rate;
        info.channels = ch;
        info.encoding = enc;

        // 单独向系统申请高解析混音（申请不到也照样播，只是拿不到位完美）
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                applyHiResMixer(ch);
            } catch (Throwable e) {
                Log.w(TAG, "setPreferredMixerAttributes failed", e);
                info.hiResRequested = false;
            }
        }
    }

    /** 向系统申请：源采样率 + 24bit + bit-perfect 混音。失败只影响"位完美"标记。 */
    private void applyHiResMixer(int outChannels) {
        if (am == null && appCtx != null) {
            am = (android.media.AudioManager)
                    appCtx.getSystemService(android.content.Context.AUDIO_SERVICE);
        }
        if (am == null) return;

        android.media.AudioDeviceInfo device = currentOutputDevice();
        if (device == null) return;

        // 用解码器的实际输出采样率去申请，不是源文件的。
        // 因为送进混音器的数据就是解码器输出的那个采样率；
        // 拿 192kHz 去申请、数据却是 44.1kHz，只会被拒，还拿不到"不重采样"这个好处。
        int reqRate = decFormatKnown && decSampleRate > 0 ? decSampleRate : sampleRate;
        AudioFormat want = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_24BIT_PACKED)
                .setSampleRate(reqRate)
                .setChannelMask(channelMask(outChannels))
                .build();

        android.media.AudioMixerAttributes mixer =
                new android.media.AudioMixerAttributes.Builder(want)
                        .setMixerBehavior(
                                android.media.AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT)
                        .build();

        AudioAttributes attr = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();

        info.hiResRequested = true;
        try {
            info.hiResGranted = am.setPreferredMixerAttributes(attr, device, mixer);
        } catch (Throwable e) {
            info.hiResGranted = false;
        }
        info.mixerBehavior = info.hiResGranted
                ? android.media.AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
                : android.media.AudioMixerAttributes.MIXER_BEHAVIOR_DEFAULT;
        info.deviceName = deviceName(device);
        Log.i(TAG, "mixer granted=" + info.hiResGranted + " req=" + reqRate
                + "Hz  actual=" + info.describe() + " src=" + info.sourceDescribe());
    }

    public void setContext(android.content.Context c) {
        appCtx = c.getApplicationContext();
    }

    private android.media.AudioDeviceInfo currentOutputDevice() {
        try {
            android.media.AudioDeviceInfo[] all =
                    am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS);
            if (all == null) return null;
            android.media.AudioDeviceInfo best = null;
            int bestScore = -1;
            for (android.media.AudioDeviceInfo d : all) {
                int score;
                switch (d.getType()) {
                    case android.media.AudioDeviceInfo.TYPE_USB_HEADSET:
                    case android.media.AudioDeviceInfo.TYPE_USB_DEVICE:
                        score = 3;
                        break;
                    case android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
                    case android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET:
                        score = 2;
                        break;
                    case android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER:
                        score = 1;
                        break;
                    default:
                        score = 0;
                }
                if (score > bestScore) {
                    bestScore = score;
                    best = d;
                }
            }
            return best;
        } catch (Throwable e) {
            return null;
        }
    }

    private static String deviceName(android.media.AudioDeviceInfo d) {
        if (d == null) return "";
        try {
            CharSequence n = d.getProductName();
            String name = n == null ? "" : n.toString();
            switch (d.getType()) {
                case android.media.AudioDeviceInfo.TYPE_USB_HEADSET:
                case android.media.AudioDeviceInfo.TYPE_USB_DEVICE:
                    return name.length() > 0 ? "USB " + name : "USB DAC";
                case android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
                case android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET:
                    return "有线耳机";
                case android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER:
                    return "扬声器";
                case android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
                    return "蓝牙";
                default:
                    return name.length() > 0 ? name : "音频设备";
            }
        } catch (Throwable e) {
            return "";
        }
    }

    private static int channelMask(int ch) {
        return ch == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
    }

    private void fail(final String msg) {
        postToMain(new Runnable() {
            @Override
            public void run() {
                if (listener != null) listener.onError(msg);
            }
        });
    }

    // ---------------------------------------------------------------- 播放
    public void start() {
        lastPausedPos = 0;
        // 上一首放到结尾会把 outputDone 置 true，重播前必须清掉
        if (outputDone && !playing) {
            outputDone = false;
            inputDone = false;
        }
        // 注意：这里不能依赖 track != null。
        // AudioTrack 要等解码器发出 INFO_OUTPUT_FORMAT_CHANGED 之后才创建
        // （因为必须按解码器的真实输出格式建，否则就是噪音）。
        // 所以只要解码器在就启动解码线程，AudioTrack 由 decodeLoop 建好后自己 play()。
        if (codec == null) return;
        if (playing) return;
        playing = true;
        if (thread == null) {
            thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    decodeLoop();
                }
            }, "hires-decode");
            thread.start();
        }
        // 若 track 已存在（seek 后重播），直接续播
        try {
            if (track != null) track.play();
        } catch (Throwable ignored) {}
    }

    /**
     * 立即静音并停掉解码线程，但**不释放** codec/extractor。
     *
     * 用途：切歌前先让旧歌彻底闭嘴。紧接着的 prepare() 会调 release()
     * 做真正的资源回收 —— 这里只要"不再出声"就够了。
     * 不在这里 release 是为了避免 prepare→release→prepare 的重复开销。
     */
    public void stopSilently() {
        // 先通知解码线程退出，再碰 AudioTrack。反序会出现主线程 flush/stop
        // 与解码线程 write 并发，严重时 write 永久阻塞或 native 崩溃。
        playing = false;
        prepared = false;
        released = true;
        Thread t = thread;
        thread = null;
        if (t != null) {
            t.interrupt();
            awaitQuietly(t, 800);
        }
        try {
            if (track != null) {
                track.pause();
                track.flush();
                track.stop();
            }
        } catch (Throwable ignored) {}
    }

    /**
     * 设置响度均衡增益。
     *
     * 只影响高解析通路 —— MediaPlayer 那条路没有 PCM 钩子，
     * 想改只能挂音效，得不偿失。这个差异在设置页里如实写了。
     *
     * @param linear 1.0 表示不加不减
     */
    public void setGainLinear(float linear) {
        if (Float.isNaN(linear) || Float.isInfinite(linear)) linear = 1f;
        gainLinear = Math.max(0.05f, Math.min(4f, linear));
    }

    /** 音量（0..1）。CAN_DUCK 时用来压低，不中断播放 */
    public void setVolume(float v) {
        try {
            if (track != null) track.setVolume(Math.max(0f, Math.min(1f, v)));
        } catch (Throwable ignored) {}
    }

    public void pause() {
        // 先记住当前位置，因为 pause 之后 head position 不再前进，
        // 而 seek/flush 会把它归零，进度条就会莫名跳回开头
        lastPausedPos = positionMs();
        playing = false;
        try {
            if (track != null) track.pause();
        } catch (Throwable ignored) {}
    }

    private int lastPausedPos = 0;

    public boolean isPlaying() {
        return playing;
    }

    public boolean isPrepared() {
        return prepared && codec != null;
    }

    public int positionMs() {
        try {
            if (!playing && lastPausedPos > 0) return lastPausedPos;
            if (track == null || info.sampleRate <= 0) return (int) (startUs / 1000);
            long frames = track.getPlaybackHeadPosition() & 0xFFFFFFFFL;
            // flush 不会把 head position 归零，所以必须减掉 seek 时记下的基准，
            // 否则 seek 之后位置会一直偏大
            return computePositionMs(startUs, frames, headAtSeek, info.sampleRate);
        } catch (Throwable e) {
            return (int) (startUs / 1000);
        }
    }

    public int durationMs() {
        return (int) (durationUs / 1000);
    }

    /**
     * 请求跳转。只是置个标志就返回 —— 真正的 flush 由解码线程执行。
     * 这样拖动进度条时 UI 线程永远不会被阻塞。
     */
    public void seekTo(int ms) {
        if (extractor == null || codec == null) return;
        seekTargetMs = Math.max(0, ms);
        seekRequested = true;
    }

    /** 在解码线程里真正执行 seek（由 decodeLoop 调用，不持锁） */
    private void performSeek(int ms) {
        try {
            long us = Math.max(0, Math.min(Math.max(0, durationUs - 1000), ms * 1000L));
            extractor.seekTo(us, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
            codec.flush();
            inputDone = false;          // flush 后必须重新喂数据
            outputDone = false;
            startUs = us;
            lastPausedPos = 0;
            if (track != null) {
                // pause → flush → 记录基准 → play，顺序不能变
                boolean wasPlaying = playing;
                try {
                    track.pause();
                } catch (Throwable ignored) {}
                try {
                    track.flush();
                } catch (Throwable ignored) {}
                try {
                    headAtSeek = track.getPlaybackHeadPosition() & 0xFFFFFFFFL;
                } catch (Throwable ignored) {
                    headAtSeek = 0;
                }
                if (wasPlaying) {
                    // 先静音再 play，等解码线程写入第一批数据后淡入。
                    // flush 会丢掉缓冲，直接 play 会有一下爆音/咔哒声。
                    try {
                        track.setVolume(0f);
                        track.play();
                        needVolumeRamp = true;
                    } catch (Throwable ignored) {}
                }
            }
            Log.i(TAG, "seek → " + ms + "ms");
        } catch (Throwable e) {
            Log.w(TAG, "performSeek failed", e);
        }
    }

    private void decodeLoop() {
        MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        inputDone = false;
        outputDone = false;
        byte[] pcmBuf = null;

        while (!released && !outputDone) {
            // seek 优先处理：由本线程执行，不阻塞 UI
            if (seekRequested) {
                seekRequested = false;
                performSeek(seekTargetMs);
                continue;
            }
            if (!playing) {
                sleep(10);
                continue;
            }

            try {
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(2000);
                    if (inIdx >= 0) {
                        ByteBuffer in = codec.getInputBuffer(inIdx);
                        int size = extractor.readSampleData(in, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size,
                                    extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }

                int outIdx = codec.dequeueOutputBuffer(bi, 2000);

                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    readDecoderFormat();
                    createAudioTrack();
                    if (playing && track != null) {
                        track.play();
                        if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                            throw new IllegalStateException("AudioTrack.play 失败 state="
                                    + track.getPlayState());
                        }
                    }
                    continue;
                }
                if (outIdx < 0) continue;

                if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    outputDone = true;
                }
                boolean wrote = true;
                if (bi.size > 0) {
                    ByteBuffer out = codec.getOutputBuffer(outIdx);
                    if (out != null) {
                        out.position(bi.offset);
                        out.limit(bi.offset + bi.size);
                        wrote = writeToTrack(out, bi.size, pcmBuf);
                        pcmBuf = reuse(pcmBuf, bi.size);
                        if (wrote && needVolumeRamp) {
                            // 第一块数据已经进去了，可以出声了
                            needVolumeRamp = false;
                            try {
                                track.setVolume(1f);
                            } catch (Throwable ignored) {}
                        }
                    }
                }
                codec.releaseOutputBuffer(outIdx, false);
                if (!wrote) break;
            } catch (Throwable e) {
                if (!released && !seekRequested) {
                    playing = false;
                    Log.w(TAG, "decode error", e);
                    // ★ 必须回主线程再通知服务层：onError 会切到 MediaPlayer 并操作通知。
                    //   以前在这里直接 listener.onError，会在解码线程里操作 MediaPlayer。
                    fail("解码失败：" + (e.getMessage() == null
                            ? e.getClass().getSimpleName() : e.getMessage()));
                }
                break;
            }
        }

        if (!released && outputDone) {
            playing = false;
            // 等缓冲里剩下的声音放完，否则会截掉最后半秒
            try {
                if (track != null) {
                    int remain = (int) (track.getBufferSizeInFrames()
                            * 1000L / Math.max(1, info.sampleRate));
                    Thread.sleep(Math.min(1500, remain));
                }
            } catch (Throwable ignored) {}
            // ★ onCompleted 会一路传到 Activity 去改 UI，必须回主线程再调，
            // 否则 CalledFromWrongThreadException（这个崩溃真的发生过）
            postToMain(new Runnable() {
                @Override
                public void run() {
                    if (!released && listener != null) listener.onCompleted();
                }
            });
        }
    }

    private static byte[] reuse(byte[] buf, int size) {
        if (buf == null || buf.length < size) return new byte[size];
        return buf;
    }

    /**
     * 把解码器输出原样写进 AudioTrack。
     *
     * 关键：写入的字节格式必须与 AudioTrack 建的格式完全一致。
     * 所以这里只做「把 ByteBuffer 拷出来直接写」，不做任何位深转换 ——
     * 转换一次就可能出错，而且毫无必要（AudioTrack 支持解码器的原生格式）。
     */
    private boolean writeToTrack(ByteBuffer out, int size, byte[] buf) {
        if (track == null) return false;
        size = alignLength(size, info.encoding, info.channels);
        if (size <= 0) return true;
        if (buf == null || buf.length < size) buf = new byte[size];
        out.get(buf, 0, size);

        // 响度均衡：在写进 AudioTrack 之前对样本做增益。
        // 放在这里是因为它是**唯一**的 PCM 出口 —— 所有解码输出都经过它。
        if (gainLinear != 1f) {
            try {
                PcmGain.apply(buf, size, gainLinear, info.encoding);
            } catch (Throwable ignored) {
                // 增益出错绝不能影响播放，退化成原样输出
            }
        }

        // ★ 用 WRITE_NON_BLOCKING，绝不把解码线程永久卡在 native write。
        //   缓冲满时返回 0，稍等后重试；返回负错误码时立刻上报并回退 MediaPlayer。
        //   暂停期间保留剩余数据，恢复后继续写，不会丢半块 PCM 或制造爆音。
        if (info.encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            float[] floats = new float[size / 4];
            ByteBuffer.wrap(buf, 0, size).order(ByteOrder.nativeOrder())
                    .asFloatBuffer().get(floats, 0, floats.length);
            int done = 0;
            while (done < floats.length) {
                if (released) return false;
                if (seekRequested) return true;   // 放弃当前块，循环顶部会执行 seek
                if (!playing) {
                    sleep(5);
                    continue;
                }
                int n = track.write(floats, done, floats.length - done,
                        AudioTrack.WRITE_NON_BLOCKING);
                if (n < 0) throw audioWriteError(n);
                if (n == 0) sleep(2);
                else done += n;
            }
        } else {
            int done = 0;
            while (done < size) {
                if (released) return false;
                if (seekRequested) return true;
                if (!playing) {
                    sleep(5);
                    continue;
                }
                int n = track.write(buf, done, size - done, AudioTrack.WRITE_NON_BLOCKING);
                if (n < 0) throw audioWriteError(n);
                if (n == 0) sleep(2);
                else done += n;
            }
        }
        return true;
    }

    private IllegalStateException audioWriteError(int code) {
        int state = -1;
        try {
            state = track == null ? -2 : track.getState();
        } catch (Throwable ignored) {}
        return new IllegalStateException("AudioTrack 写入失败 code=" + code + " state=" + state);
    }

    /** 读解码器真实输出格式（采样率 / 声道 / 编码） */
    private void readDecoderFormat() {
        try {
            MediaFormat of = codec.getOutputFormat();
            if (of == null) return;
            decSampleRate = getInt(of, MediaFormat.KEY_SAMPLE_RATE, decSampleRate);
            decChannels = getInt(of, MediaFormat.KEY_CHANNEL_COUNT, decChannels);
            int enc = getInt(of, MediaFormat.KEY_PCM_ENCODING, -1);
            if (enc > 0) {
                decEncoding = enc;
            } else {
                decEncoding = AudioFormat.ENCODING_PCM_16BIT;
            }
            decFormatKnown = true;
            Log.i(TAG, "decoder output: " + decSampleRate + "Hz ch=" + decChannels
                    + " enc=" + decEncoding);
        } catch (Throwable e) {
            Log.w(TAG, "readDecoderFormat failed", e);
        }
    }

    private final android.os.Handler mainHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());

    private void postToMain(Runnable r) {
        mainHandler.post(r);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {}
    }

    private static void awaitQuietly(Thread t, long timeoutMs) {
        if (t == null) return;
        try {
            t.join(timeoutMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (t.isAlive()) {
            Log.w(TAG, "decode thread did not stop in " + timeoutMs + "ms");
        }
    }

    public void release() {
        released = true;
        playing = false;
        prepared = false;

        // ★ 关键：先把线程"踢醒"并等它真的退出，再释放 codec。
        //   之前的顺序是反的 —— 而且最后还把 released 设回 false，
        //   导致解码线程以为要"继续跑"，而 thread 又已置 null，
        //   下次 start() 会再起一个新线程 → 两个线程同时写音频 → 同时播放多首。
        Thread t = thread;
        thread = null;
        if (t != null) {
            t.interrupt();
            awaitQuietly(t, 800);
        }

        try {
            if (codec != null) {
                codec.stop();
                codec.release();
            }
        } catch (Throwable ignored) {}
        codec = null;
        try {
            if (track != null) {
                track.pause();
                track.flush();
                track.stop();
                track.release();
            }
        } catch (Throwable ignored) {}
        track = null;
        try {
            if (extractor != null) extractor.release();
        } catch (Throwable ignored) {}
        extractor = null;

        startUs = 0;
        durationUs = 0;
        lastPausedPos = 0;
        headAtSeek = 0;
        seekRequested = false;
        inputDone = false;
        outputDone = false;
        // released 保持 true —— 由 prepare() 负责在开始新一次播放时复位
    }
}
