# 「乱唱」问题分析与修复（0.5.1-p5）

## 现象

播放声音错乱（用户描述"在乱唱"）。

## 根因：把两个不同的格式概念混成了一个

我写的 `HiResPlayer` 里有三件事被搅在一起：

1. **AudioTrack 的数据容器格式** —— 它决定"我写进去的字节该怎么解释"
2. **解码器实际输出的格式** —— 它决定"解码器吐出来的字节是什么"
3. **系统混音器的格式** —— 它决定"最终送到硬件的采样率/位深"

正确的做法是 **2 必须等于 1**，而 3 通过 `setPreferredMixerAttributes` 单独申请。

我做的错事：

```java
// 错误：拿 AudioTrack 的编码去解读码器缓冲区
if (info.encoding == AudioFormat.ENCODING_PCM_24BIT_PACKED) {
    // 按 24bit 读 —— 但解码器可能输出的是 16bit 或 float
}
```

`info.encoding` 是我**设置给 AudioTrack** 的值，不是解码器输出的值。而且我根本没处理
`MediaCodec.INFO_OUTPUT_FORMAT_CHANGED` —— 那个回调才是解码器告知真实输出格式的地方。

后果：
- 解码器输出 16bit，我按 24bit 读 → 字节错位 → 一片噪音
- 解码器输出 float，我按 24bit 读 → 更彻底的数字乱码

**还叠加了第二个 bug**：为了让 AudioTrack 用上 24bit，我在 `prepare()` 里就建了它，
然后又 `rebuildTrackFor24Bit` 重建一次。但那时解码器还没上报格式，全是猜的。

**第三个 bug**：改成"延迟到收到格式变更才建 AudioTrack"之后，`start()` 里
`if (codec == null || track == null) return;` 会直接返回 —— 解码线程根本没启动，
变成完全没声音。

## 修复

### 1. AudioTrack 严格按解码器真实输出格式创建

```java
if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
    readDecoderFormat();          // 读 KEY_SAMPLE_RATE / CHANNEL_COUNT / PCM_ENCODING
    createAudioTrack();           // 按这个格式建
    track.play();
    continue;
}
```

### 2. 写入时不做任何位深转换

解码器吐什么字节，原样写进 AudioTrack。转换一次就可能错，而且毫无必要 ——
AudioTrack 支持解码器的原生格式。

### 3. 混音器申请与数据格式解耦

`setPreferredMixerAttributes` 只影响"能不能拿到位完美"这个标记，失败也照样正常播放。

### 4. 写入长度对齐到帧边界

```java
alignLength(size, encoding, channels)
```

长度不是帧整数倍时，AudioTrack 会拒收或播出错位声音。

### 5. `start()` 不再依赖 track

解码线程在 `start()` 就启动，AudioTrack 由 `decodeLoop` 建好后自己 `play()`。

### 6. 进度条暂停不跳回

`pause()` 时记住位置（`lastPausedPos`），否则 `getPlaybackHeadPosition()` 不前进，
进度条会莫名跳回开头。

### 7. 单曲回退不连累整张专辑

高解析通路出错只对**当前这一首**切回 MediaPlayer，下一首仍然尝试高解析。
之前是全局 `usingHiRes = false`，一个坏文件会让后面全部降规。

## 新增：兼容模式开关

设置页里有「兼容模式」，打开就强制走 MediaPlayer（老通路，音质降规但绝对兼容）。

**这是给你排查用的**：如果高解析版还是不对，打开兼容模式——
- 兼容模式正常 → 问题在高解析管线，告诉我
- 兼容模式也乱 → 问题在别处（文件本身？）

## 测试

新增 `AudioFormatTest` 21 项，覆盖：
- 解码器格式优先于源文件标称值（FLAC 常见：标签写 192k/24bit，解码器报 44.1k/16bit）
- 格式未知时用源信息兜底
- 每采样字节数（8/16/24/32/float）
- 写入长度对齐（立体声 16bit 每帧 4 字节、24bit 每帧 6 字节…）
- 边界（长度 0、声道 0）

全部 221 + 21 = **242 项断言通过**。

## 还是要说明的

「乱唱」这类问题在沙箱里**无法复现** —— 我没有音频硬件，也跑不了 MediaCodec。
这次修复是基于代码审查 + API 文档推断的，理论上是根因，但需要你装机验证。


---

# 第二轮修复（0.5.2）：拖动进度条卡顿 + 显示错误

## 一、拖动进度条时声音卡

### 根因：解码循环用 `synchronized` 把整轮（含阻塞写）包住了

```java
synchronized (seekLock) {          // ← 解码线程全程持锁
    ...dequeueInputBuffer...
    ...dequeueOutputBuffer...
    track.write(..., WRITE_BLOCKING);   // ← 阻塞写，可能要几十毫秒
}
```

UI 线程调用 `seekTo()` 时也要拿这把锁，于是**必须等解码线程把当前缓冲区写完**
才能执行 flush。缓冲越大、写一次越久，卡顿越明显。

### 修法：seek 变成「置标志」，由解码线程自己执行

```java
public void seekTo(int ms) {          // UI 线程调用，立即返回
    seekTargetMs = ms;
    seekRequested = true;
}

private void decodeLoop() {
    while (...) {
        if (seekRequested) {           // 解码线程在轮次开始时处理
            seekRequested = false;
            performSeek(seekTargetMs);
            continue;
        }
        ...
    }
}
```

去掉整轮的锁。三个好处：
1. UI 线程永远不会被阻塞
2. `codec.flush()` 只在解码线程里调用，不存在并发操作 codec 的风险
3. flush 之后立刻重新喂数据，响应快

### 顺带修的两处

**缓冲大小限制在 250ms。**
原来 `minBuf * 2`，192kHz float 立体声的 minBuf 可能到 1.5MB，乘 2 就是 3MB。
缓冲越大，seek 后要重新填满才出声，延迟越明显。

**seek 后淡入，消掉爆音。**
`flush()` 会丢掉缓冲，直接 `play()` 会有一下咔哒声。改成先 `setVolume(0)`，
等解码线程写入第一块数据后再拉到 1。

**位置计算要扣掉 seek 基准。**
`getPlaybackHeadPosition()` 在 `flush()` 之后**不会归零**，所以 seek 记录的基准要减掉，
否则进度条位置会一直偏大。

## 二、`44kHz` 显示错误

`sampleRate / 1000` 是整数除法，44100 变成 44。

```java
public static String khz(int hz) {
    if (hz % 1000 == 0) return (hz / 1000) + "kHz";
    return String.format(Locale.US, "%.1fkHz", hz / 1000.0);
}
```

44100 → `44.1kHz`，192000 → `192kHz`。

## 三、从截图看出的新信息：降规发生在解码器，不是混音器

截图里显示 `192kHz/24bit → 44kHz / 16bit`。

这说明 **AudioTrack 是按 44.1kHz/16bit 建的** —— 也就是**解码器的输出就是 44.1kHz**，
不是混音器降的。原因可能是：

1. Android 的 FLAC 解码器对 192kHz 有上限，内部降采样到 44.1kHz
2. 或者这个 FLAC 本身是 44.1kHz 内容被标成 192kHz（假高解析）

界面上现在会区分这两种情况，显示「（解码器限制）」。

**要验证的话**：用 `ffprobe` 看这个文件的真实采样率。我这边查过是 192000，
所以更可能是解码器的限制。

## 四、修了混音器申请用错采样率

原来拿**源文件采样率**去 `setPreferredMixerAttributes`，但送进混音器的数据是
**解码器输出的采样率**。拿 192kHz 去申请、数据却是 44.1kHz，只会被拒。
现在用解码器实际输出采样率申请。

## 五、测试

`AudioFormatTest` 从 21 项扩到 **43 项**，新增：
- 采样率显示（44.1 不能显示成 44、88.2、176.4、0 和负数不崩）
- 播放位置推算（seek 后扣基准、head 小于基准时钳位）
- 缓冲大小三种情况（minBuf*2 未超上限 / 超上限被裁 / minBuf 自己就超上限）

总计 **264 项断言通过**。
