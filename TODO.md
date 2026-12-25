# TODO

> 未决事项。开工前扫一眼，处理掉的划掉并注明版本。

## T1 · 高解析音频输出管线 —— ✅ 已实现（0.5-p5）

**状态：代码完成，等真机验证。** 用户已确认有 DAC。

已做：
- `play/HiResPlayer.java`：MediaCodec 解码 → float PCM → AudioTrack
- Android 14+ 用 `AudioManager.setPreferredMixerAttributes` 申请
  源采样率 + `ENCODING_PCM_24BIT_PACKED` + `MIXER_BEHAVIOR_BIT_PERFECT`
- 优先输出到 USB 设备（TYPE_USB_HEADSET / TYPE_USB_DEVICE），其次有线耳机
- 播放页显示**实际输出格式**（不是源文件标称值）
- 高解析失败自动回落 MediaPlayer

仍有边界（已在 P5-NOTES 写清）：
- bit-perfect 需系统同意，拒绝会如实显示降规
- 蓝牙链路无意义（耳机侧必然重编码）
- 24bit 容器是位深对齐，不增加精度

**0.5.1 修了「乱唱」**：根因是把 AudioTrack 容器格式 / 解码器输出格式 / 混音器格式
三个概念混了，拿自己设置的编码去解读码器缓冲区。详见 `PLAYBACK-FIX.md`。

**待真机确认**：
1. 那行小字显示什么？（位完美 / 降规 / 普通）
2. 声音是否正常了？
3. 如果还不对，打开设置页的**兼容模式**（强制走 MediaPlayer）对比 —— 
   兼容模式正常就说明问题还在高解析管线

现状问题：`Player.java` 用 `MediaPlayer`，输出被系统降到 16bit / 48kHz。
用户的 6/10 首歌是 **192kHz 24bit 真高解析**（已验频谱，22.05kHz 处无断崖，不是升频假货），
但走 Android 默认混音器时采样率会被重采样到 48k、位深截到 16bit。

要点（**不是音质损失**，是没走到最后一步；FLAC 解码本身无损）：
- 蓝牙耳机场景下**无差异**——蓝牙本来就要重新有损编码，App 改不了
- 只有「有线 + 小尾巴 DAC / 解码耳放」才有意义

要做的话：
1. `MediaPlayer` → `MediaCodec + AudioTrack`，走 float PCM，保住 24bit
2. Android 14+ 用 `setPreferredMixerAttributes()` 申请 192kHz/24bit/float
3. **播放页显示「实际输出：192000Hz / FLOAT」**（实际值，不是源文件标称值）

做不到的（写清楚，别承诺）：
- 真 bit-perfect 需 USB 独占，Android 不给第三方 App
- 蓝牙链路上的任何东西

**为什么要在 P1 之前决定**：P1 的前台 Service + MediaSession、P2 的进度条与歌词同步
都要和播放内核耦合。现在换只动 `Player.java`；等 P2/P3 建在 MediaPlayer 上再换等于扒一层皮。

## T2 · `志明与春娇.flac` 文件残缺

音频只有 **205 秒（3:25）**，原曲 4:10，歌词已经匹配到正确版本（五月天）但播到 3:25 就断。
需要用户重新下载。跟音质无关，是文件不完整。

## T3 · 联网补全 —— ✅ 已完成（0.6）

联网找到的歌词/封面/元信息现在**真正写回文件**（`TagWriter`），不再只丢缓存。
- 单曲：播放页 ⋯ 或列表长按 → 联网查找
- 批量：资料库页「有 N 首歌缺艺人/专辑信息」入口
- 手动：长按 → 编辑歌曲信息（最可靠）

**待确认**：写标签后你的 flac 还能不能正常播（我这边 PCM MD5 校验过一致，但要真机确认）

## T4 · 中英文艺人名映射

iTunes 台/港区有些歌手用英文名（`Pakho Chau` = 周柏豪）。
按歌名查艺人时会返回英文名，需要手改。要做的话得维护一张映射表。

## 已完成

- ~~P0 骨架~~ → 见 `P0-NOTES.md`
- ~~按歌名查找歌手~~ → 0.7-p7，实测 8/8
