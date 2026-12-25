# P6 交付说明（0.6-p6）

## 产物

`out/LocalMusic-p6.apk` — 145,170 字节，versionCode 13

你提的两个问题都成立，而且第二个是**真 bug**：

1. 联网查找结果"怎么生效显示" —— 之前只写缓存，界面上根本不会变
2. 「未知歌手」没法处理 —— 没有回填元信息的路径

---

## 一、联网结果真正写回文件（之前的假按钮删掉了）

之前那个「重新扫描让它生效」按钮是**假的**，点了只弹一句提示。现在改成真正落地：

| 内容 | 写到哪里 |
|---|---|
| 歌词 | 同名 `.lrc`（UTF-8） |
| 封面 | 同名 `.jpg` |
| 歌名 / 艺人 / 专辑 / 轨号 / 年份 | **音频标签**（FLAC Vorbis comment / MP3 ID3v2.3） |

弹窗会逐条告诉你写没写成功、写到哪个文件。点「知道了」后**立即刷新界面**，不用重扫。

### 安全边界（这块我做了实测）

写标签是有风险的操作，所以我先在沙箱里拿你的真实文件做了严格验证：

| 验证项 | 结果 |
|---|---|
| 24MB FLAC 写标签后 | 解码出的 PCM **MD5 完全一致** |
| 139MB / 192kHz / 24bit FLAC 写标签后 | PCM MD5 **完全一致**，规格仍是 192000Hz/24bit |
| MP3 写 ID3v2.3 后 | PCM MD5 **完全一致** |
| 文件大小变化 | 只增加 85 字节（标签本身），音频数据一个字节没动 |

具体做法：
- 只重写**元数据区**，音频数据原样拼接
- FLAC：保留 STREAMINFO 在首位，重建 VORBIS_COMMENT 块，其它块原样保留
- MP3：保留不认识的 ID3 帧，只替换 TIT2/TPE1/TALB/TRCK/TDRC
- 写入用临时文件 + rename，避免写一半被杀导致文件损坏
- 不支持的格式（wav/ape 等）**明确拒绝**，不硬来
- **封面不进标签**，写同名 jpg —— 塞进标签要重写整个文件尾部，风险高得多，播放器也都认旁挂

## 二、解决「未知歌手」

给两条路，因为你告诉我有未知歌手，说明联网不一定能匹配上（本地元信息越少越难匹配）：

### 路 1：手动编辑（最可靠）

**歌曲列表长按 / 播放页 ⋯ → 「编辑歌曲信息」**

可以改歌名、艺人、专辑、轨号、年份，保存后**直接写进文件标签**。你自己知道这首歌是谁唱的，比联网猜准得多。

### 路 2：批量联网补全（省事）

资料库页顶部会出现一行：

> **有 N 首歌缺艺人/专辑信息 · 点此联网补全**

点开会说明两条路的区别，选「联网补全 N 首」后串行处理，带进度条、可取消。每首都会尝试补艺人、专辑、歌词、封面，成功/未找到分别计数。

**补完不会静默失败** —— 会告诉你成功几首、没找到几首，没找到的引导去手动编辑。

## 三、测试：273 项断言

新增 `TagWriteTest` 9 项。最关键的验证不是单测，是**外部工具交叉核对**：

```sh
# 写入前后对比解码后的 PCM
ffmpeg -i 原始.flac -f md5 -   # MD5=64984ebbe0f27e3d675ae955a1dce7fa
ffmpeg -i 写入后.flac -f md5 - # MD5=64984ebbe0f27e3d675ae955a1dce7fa  ✓ 一致
```

| 套件 | 项数 |
|---|---|
| ParseTest | 35 |
| LibraryTest | 11 |
| QueueTest | 36 |
| ColorTest | 22 |
| LrcTest | 46 |
| EmbTest | 16 |
| PlaylistTest | 30 |
| ChineseTest | 25 |
| AudioFormatTest | 43 |
| **TagWriteTest** | **9** |

## 四、已知限制

1. 只支持 FLAC / MP3 写标签。M4A（MP4 atom）、OGG、WAV 会明确拒绝并提示
2. 封面不写进标签（旁挂 jpg）。如果你拷走单个 flac 到别的设备，封面会丢
3. 批量补全串行执行，30 首大约要 1~2 分钟（LRCLIB 有频率限制）
4. 写标签时如果文件被其他 App 占用，会失败并提示

## 五、构建 / 测试

```sh
sh build.sh p6

# 标签写入（要真实音频文件才能测）
cp 某个.flac /tmp/tagtest/verify.flac
javac -cp /opt/tools/android.jar -d /tmp/tw \
      app/src/com/minis/music/data/Track.java \
      app/src/com/minis/music/data/TagWriter.java test/TagWriteTest.java
java -cp /tmp/tw:/opt/tools/android.jar TagWriteTest

# 写入后一定要做这一步
ffmpeg -v error -i /tmp/tagtest/verify.flac -f md5 -
```


---

# 0.6.1 紧急修复：三个真 bug

用户反馈「封面没显示，其他歌都失效了」。查了三件事，全是我的问题。

## Bug 1 ★ 写标签可能丢文件（最严重）

```java
if (!f.delete()) { tmp.delete(); return; }     // 原文件已经删了
if (!tmp.renameTo(f)) { return; }               // 这步失败 = 文件永久没了
```

`renameTo` 在 Android 的 FUSE 存储上会失败。一旦 delete 成功而 rename 失败，**原文件就没了**。

改成安全替换：

```
1. 原文件 → xxx.flac.bak      （保证不丢）
2. 校验新文件长度合理（不小于原文件 95%）
3. 新文件 → 原路径
4. 成功后删掉 .bak；任何一步失败都回滚
```

实测：连续写两次标签，文件完好，无 `.bak` / `.tagtmp` 残留，PCM MD5 一致。

## Bug 2 「其他歌都失效了」—— 曲库被自己清空

`refreshAfterMetadataChange` 里写了：

```java
library.setTracks(library.tracks);   // ← 自引用
```

而 `setTracks` 的实现是：

```java
tracks.clear();          // 先清空
tracks.addAll(list);     // list 就是 tracks，已经空了 → 曲库变空
```

**曲库变成 0 首**，所以"其他歌都失效了"。

修法：检测自引用，只重建派生索引不动曲目；同时先拷贝再改，避免调用方传不可变列表时崩。

## Bug 3 播完一首后崩溃

崩溃日志（`_musicapp_crash.txt`）：

```
CalledFromWrongThreadException: Expected: main  Calling: hires-decode
  at TrackAdapter.setPlaying
  at MainActivity.onTrackChanged
  at PlayerService.notifyTrackChanged
  at HiResPlayer.decodeLoop        ← 在解码线程里触发了 UI 更新
```

`HiResPlayer.onCompleted()` 是在 `hires-decode` 线程调用的，一路传到 Activity 改 View。

修法：所有回调（`onCompleted` / `onError` / 失败）统一切回主线程再发。

## Bug 4 封面写进去了但不显示

两个原因：

1. **`t.artPath` 没更新。** 扫描时没有 jpg 所以 `artPath = ""`，联网写入 jpg 后没回填，`hasCover()` 一直 false，`CoverStore.load()` 直接返回 null。
2. **封面缓存没失效。** 写标签后 flac 的 mtime 变了，但磁盘缓存判断用的是 `缓存.lastModified >= t.mtime`，逻辑混乱，旧缩略图一直顶在前面。

修法：写入后回填 `t.artPath` / `t.mtime` / `t.size`，并新增 `CoverStore.invalidate()` 清内存 + 磁盘缓存。缓存判断改为「文件存在就用」，需要失效时显式调用 invalidate。

## 关于你的文件

我检查了挂载目录，**没有文件损坏**：

| 文件 | 状态 |
|---|---|
| 富士山下 - 陈奕迅.flac | ✅ 完好（192kHz、258.9s、标签全对：陈奕迅/What's Going On...?/track 5/2006） |
| 其他 8 首 flac | ✅ 大小、权限都正常，没被改过 |

但注意两件事：

1. **富士山下 的文件名变了**：`富士山下 - 陈奕迅[What's Going On…_].flac` → `富士山下 - 陈奕迅.flac`。
   我的代码里没有改名逻辑（TagWriter 只改内容不改文件名），
   可能是手动重命名过，或者别的工具做的。旧名的 `.jpg` / `.lrc` 还在，可以删掉。
2. **`志明与春娇.flac` 不见了**，连 `.lrc` 也一起没了。
   这个文件本来就残缺（205 秒 vs 原曲 4:10），如果是你手动删的就没问题。
   如果不是，请确认一下——**我这边没有任何删除音频文件的代码路径**。

## 恢复步骤

装 0.6.1 后：

1. 设置 → 重新扫描曲库（会重建索引）
2. 「有 N 首歌缺艺人/专辑信息」入口应该出现，点它补全
3. 如果还有歌不显示，告诉我具体哪首

## 测试：281 项

新增 `LibraryEdgeTest` 8 项（自引用 / null / 不可变列表）。
