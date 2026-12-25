# P5 交付说明（0.5-p5）

三件事：**播放列表**、**高解析音频管线（DAC）**、**联网补封面和歌词**。

## 产物

`out/LocalMusic-p5.apk` — 132,889 字节，versionCode 9

---

## 一、播放列表

资料库页左上格「播放列表」进入。

**创建**：右上角「+ 新建」，输入名字。重名会自动拒绝并提示（不会静默改你的名字）。

**加歌**：点进列表 → 「添加歌曲」→ 多选列表，勾选即加入（已存在的先勾上，取消勾选就是移除）。

**长按列表**：播放 / 添加歌曲 / 重命名 / 删除。

**详情页**：大封面（取第一首）+「播放列表 · N 首」+ 曲目列表，点任意一首从那里开始播。

### 设计上的一个决定

播放列表**只存文件路径**，不存 Track 对象。因为曲库重扫后 Track 会全部重建，存对象的引用会失效。存路径的代价是文件被删/移动后会变成死条目——所以每行会显示「N 首已失效」，播放时自动跳过。

数据存 `filesDir/playlists.json`，写入用「先写 .tmp 再 rename」，避免写一半被杀导致整个列表损坏。

---

## 二、高解析音频管线（T1）

### 换掉了什么

之前用 `MediaPlayer`，输出被系统混音器压到 **16bit / 设备默认采样率（通常 48kHz）**。你那 6 首 192kHz/24bit 的 FLAC 走它等于白买。

现在换成 **`MediaCodec` 解码 → float PCM → `AudioTrack`** 直通。

### 能做到什么

**Android 14+ 用 `AudioManager.setPreferredMixerAttributes()` 申请混音配置**，并且带 `MIXER_BEHAVIOR_BIT_PERFECT` 标志。这个不是摆设——它是真的位完美通路：

- 采样率按源文件申请（192kHz 就是 192kHz，不再重采样到 48k）
- 24bit 用 `ENCODING_PCM_24BIT_PACKED`
- 优先输出到 USB 设备（`TYPE_USB_HEADSET` / `TYPE_USB_DEVICE`），其次有线耳机

**播放页会显示实际输出格式**，就在歌名下面一行小字：

| 显示 | 含义 |
|---|---|
| `位完美 · 192kHz/24bit · USB DAC` | 申请成功，全程无损 |
| `192kHz/24bit → 48kHz / 16bit` | 被系统降规了 |
| `192kHz/24bit · 有线耳机` | 保持了源规格，但没拿到位完美标志 |

**这一行是"实际值"，不是源文件标称值** —— 到底降没降，你自己看数字，不用信我。

### 做不到什么（说清楚）

1. **bit-perfect 需要系统同意**。申请失败会自动回落到普通输出，界面会如实显示降规结果。
2. **蓝牙链路永远是假的**。耳机侧必然重新编码（AAC/SBC/aptx），App 改不了。用蓝牙听的话这套管线没有意义。
3. **个别格式可能解不了**。`MediaCodec` 不如 `MediaPlayer` 宽容，所以留了 fallback：高解析通路 `prepare()` 失败会自动切回 `MediaPlayer` 重试一次，保证能出声。
4. **24bit 容器是"对齐"不是"生成"**。解码器给的是 16bit PCM，转 24bit packed 时低 8 位填 0。这不增加精度——精度取决于源文件和解码器。真 24bit 源能保住，假升频的还是假的。

---

## 三、联网补封面和歌词

**这是唯一会联网的功能，而且只有你点了按钮才会发请求**，不后台偷偷跑。

入口：播放页右上角 **⋯** → 「联网查找歌词/封面」。

- **歌词** 走 LRCLIB（开放库，无版权过滤）
- **封面** 走 iTunes 五区商店（tw/hk/us/sg/jp），华语歌在 tw/hk 命中率最高

结果弹窗会告诉你：匹配到哪首歌、歌词有几行、封面多大、哪个来源。抓到的内容写进应用缓存，**不写回音频文件**。

### 新增权限

```
INTERNET / ACCESS_NETWORK_STATE
```

这会打破之前"零联网"的承诺，所以：**没有自动联网、没有后台联网、没有埋点**。你不点「联网查找」，一个请求都不会发。

### 繁简转换的坑

LRCLIB 的中文歌基本按繁体收录，你文件名是简体。所以我写了一张繁简转换表。

**第一版是手写的，漏了「与」→「與」**。结果「志明与春娇」查不到歌词，而其他三首都能查到。测试跑完发现 3/4 通过，才定位到这一个字。

**改成用 opencc 生成**：拿 6763 个常用汉字批量转换，得到 2313 组差异字，生成成 Java 字符串常量。现在 4/4 全部能查到带时间轴的歌词。

同时处理了几个不能反向的字：
- `著 → 着` 单向（歌名里都是 zhe，反推会把「着」变「著」）
- `囍 → 喜` 单向（只是「囍帖街」这首歌的写法，反推会让所有「喜」变「囍」）
- opencc 输出 `爲`（异体），规范成 `為`（台湾标准）

---

## 追加（0.5.3）：从播放页和列表直接加入播放列表

之前只能在播放列表页里「添加歌曲」，得先切过去、再从那头多选，很反直觉。
现在三个入口都能加：

**1. 播放页 ⋯ 菜单 → 「添加到播放列表」**
弹出列表选择器，每项显示「名字（N 首）」，已经在里面的会标 `✓ 已在`。
点一下就加进去；底部还有「新建列表」——可以顺手建一个并把这个歌放进去。

**2. 歌曲列表长按 / 搜索结果长按 → 单曲菜单**
「添加到播放列表 / 播放 / 查看这首歌的专辑」

**3. 专辑详情、艺人详情、播放列表详情里的曲目行也支持长按**

**没有播放列表时的处理**：不弹空对话框，而是直接问「先建一个，再把这首放进去？」，
点「新建」进输入框，创建即加入。

命名输入框里预填「我的歌单」并全选，省一次输入。

## 四、测试：221 项断言全绿

| 套件 | 项数 | 覆盖 |
|---|---|---|
| ParseTest | 35 | 文件名解析 |
| LibraryTest | 11 | 另一种命名风格 |
| QueueTest | 36 | 队列/聚合/搜索 |
| ColorTest | 22 | 主色/模糊 |
| LrcTest | 46 | LRC 解析 |
| EmbTest | 16 | 内嵌歌词 |
| **PlaylistTest** | **30** | **播放列表增删去重（新增）** |
| **ChineseTest** | **25** | **繁简转换（新增）** |

三个守门脚本全过：`checkviews.py`(4 个自定义 View) / `checkgestures.py` / 资源交叉校验(108 个 R.id)。

### 真实网络验证

```
晴天 周杰伦        ✓ 候选 2 个，含时间轴=true
富士山下 陈奕迅     ✓ 候选 20 个，含时间轴=true
吴哥窟 吴雨霏       ✓ 候选 9 个，含时间轴=true
志明与春娇 五月天    ✓ 候选 20 个，含时间轴=true
```

---

## 五、无法在沙箱验证（需真机）

### 高解析部分（最关键）
1. **`setPreferredMixerAttributes` 是否被系统接受** —— 三星/Android 16 可能拒绝。界面那行小字会告诉你。
2. **你有没有 USB DAC** —— 没有的话这套管线最多只能做到"保持源规格"，拿不到位完美。
3. **解码是否稳定** —— `MediaCodec` 对 FLAC 支持好，但个别文件可能报错，会自动切回 `MediaPlayer`。

### 播放列表
4. 新建 / 加歌 / 长按菜单是否顺手
5. 杀掉重开后列表还在不在

### 联网
6. 点击「联网查找」后结果是否合理（可能匹配到翻唱版）
7. LRCLIB 偶尔返回 503，我加了 3 次重试，仍失败会提示

---

## 六、已知限制

1. 播放列表**不能拖动重排**（只能按加入顺序）
2. 播歌时没有"添到播放列表"的快捷入口（要从播放列表页进去加）
3. 联网结果只进缓存，界面上不自动刷新（要重扫或重启才生效）
4. 联网只补当前这一首，没有批量补全
5. `SYLT`（MP3 同步歌词帧）仍未解析
6. 队列同样不能拖动重排

## 七、构建 / 测试

```sh
sh build.sh p5

javac -nowarn -encoding UTF-8 -cp /opt/tools/android.jar -d /tmp/mt \
      app/src/com/minis/music/data/*.java app/src/com/minis/music/play/Queue.java \
      app/src/com/minis/music/util/ColorPicker.java app/src/com/minis/music/util/Blur.java \
      app/src/com/minis/music/net/Chinese.java test/*.java
for t in ParseTest LibraryTest QueueTest ColorTest LrcTest PlaylistTest ChineseTest; do
  java -cp /tmp/mt:/opt/tools/android.jar $t
done

# 内嵌歌词单独编（要 EmbeddedLyrics）
javac -cp /opt/tools/android.jar -d /tmp/mt2 \
      app/src/com/minis/music/data/LrcParser.java \
      app/src/com/minis/music/data/EmbeddedLyrics.java test/EmbTest.java
java -cp /tmp/mt2:/opt/tools/android.jar EmbTest

python3 tools/checkviews.py
python3 tools/checkgestures.py
```
