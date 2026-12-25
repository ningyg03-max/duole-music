# P4 交付说明（0.4-p4）

## 产物

`out/LocalMusic-p4.apk` — 99,894 字节，versionCode 8

## 一、设置页（新）

资料库页右上角「设置」进入。内容：

**曲库统计**
```
10 首歌 · 4 张专辑 · 7 位艺人
占用 1.2 GB
有封面 9 首 · 有歌词 10 首
```

**扫描位置**（这一版最重要的修复）
之前扫描目录是硬编码的 `Music` + `Download`，曲库在别处就完全没办法。
现在：
- 列出所有候选目录（Music / Download / Documents / 根目录 / 音乐 / songs…），带勾选框
- 每项显示该目录下发现了几个音频文件（递归数，最多数到 5000 个）
- 可手动输入任意路径
- 改动即生效：会清掉索引缓存，回主界面自动全量重扫
- 「恢复默认扫描位置」一键还原

**操作**
- 重新扫描曲库（清索引 → 全量重扫）
- 清理封面缓存
- 恢复默认扫描位置

**关于**：版本号 + 明确的隐私声明（不联网、只读不写音频文件）。

## 二、播放队列页（新）

全屏播放页右上角 **⋯** 进入。

- 列出当前队列全部曲目（封面 + 歌名 + 艺人 + 时长）
- 正在播放的那首标题变红
- 点任意一项直接跳到那首
- 顶部显示「播放队列 · N 首」和随机开关
- 返回键或「‹ 返回」关闭

## 三、内嵌歌词支持（新）

之前只读同目录的 `.lrc`。现在多一层来源：**音频内嵌标签**。

自己解析容器（Android 的 `MediaMetadataRetriever` 没有歌词的 key）：
- **FLAC** → `VORBIS_COMMENT` 块里的 `LYRICS` / `UNSYNCEDLYRICS` / `LYRIC`
- **MP3** → `ID3v2` 的 `USLT` 帧（含 v2.2 的 `ULT`，四种编码：Latin-1 / UTF-16 / UTF-16BE / UTF-8）
- **M4A/MP4** → `©lyr` atom（递归找 moov/udta/meta/ilst）

优先级：同名 `.lrc` → 内嵌标签 → 都没有就显示"暂无歌词"。

### 意外发现：晴天.flac 自带纯文本歌词

排查时发现 `晴天.flac` 的 `LYRICS` 标签里有一段完整歌词，**但没有时间轴**。
按原来的逻辑会被当成"解析不出内容"直接丢掉。

新增「纯文本歌词」处理：按行数把总时长均分，生成伪时间轴，并在顶栏明确标注
**「未同步歌词（按行均分）」**——能用，但不假装它精确。

## 四、测试：166 项断言全绿

| 套件 | 项数 | 覆盖 |
|---|---|---|
| ParseTest | 35 | 文件名解析 |
| LibraryTest | 11 | 另一种命名风格 |
| QueueTest | 36 | 队列/聚合/搜索 |
| ColorTest | 22 | 主色提取/模糊 |
| LrcTest | 46 | LRC 解析 |
| **EmbTest** | **16** | **内嵌歌词 + 纯文本均分（新增）** |

`checkviews.py`（4 个自定义 View）、`checkgestures.py`、资源交叉校验（99 个 R.id）全过。

## 五、踩的坑

**1. 自己的 `Settings` 类与 `android.provider.Settings` 重名。**
`javac` 报 `reference to Settings is ambiguous`，权限跳转那两行直接编译失败。
改名成 `Prefs`。

**2. XML 注释里的 `-` 被早前脚本改成 `=`，导致一次 replace 静默失效。**
往布局里插队列页时，我用的匹配串是旧注释文本，实际文件里已经变了。
**replace 没匹配上但脚本没断言，静默跳过**——构建仍然成功，只是队列页根本不显示。
教训：所有结构性替换都要 `assert`。

**3. 测试断言写错了。**
我断言「晴天.flac 没有内嵌歌词」，实际它有。测试失败才发现，反而是好事。

## 六、已知限制

1. 队列**不能拖动重排**（能看到、能跳转，但不能改顺序）
2. 设置页的目录列表只扫候选目录，不能浏览式选择（没有 SAF，不想引 AndroidX）
3. MP3 的 `SYLT`（同步歌词帧）还没解析，只解析了 `USLT`
4. 联网补封面/歌词仍未做（要加 INTERNET 权限，会改变"零联网"承诺，待你决定）
5. 音频仍被系统降到 16bit/48kHz（TODO T1）

## 七、构建 / 测试

```sh
sh build.sh p4

javac -nowarn -encoding UTF-8 -cp /opt/tools/android.jar -d /tmp/mt \
      app/src/com/minis/music/data/*.java app/src/com/minis/music/play/Queue.java \
      app/src/com/minis/music/util/ColorPicker.java app/src/com/minis/music/util/Blur.java \
      test/*.java
for t in ParseTest LibraryTest QueueTest ColorTest LrcTest; do
  java -cp /tmp/mt:/opt/tools/android.jar $t
done

# 内嵌歌词（要额外编进来）
javac ... app/src/com/minis/music/data/LrcParser.java \
      app/src/com/minis/music/data/EmbeddedLyrics.java test/EmbTest.java
java -cp /tmp/mt2:/opt/tools/android.jar EmbTest

python3 tools/checkviews.py
python3 tools/checkgestures.py
```
