# HANDOFF — 本地音乐 App（Apple Music 风格）

> **构建基础设施见 `BUILD-INFRA.md`** —— 已支持 AndroidX（不用 Gradle），
> 含 R8 裁剪、R 类生成、两个产物自检脚本。改构建前必读。

> 每次开工先读这个文件。计划见 `PLAN.md`，P0~P8 见 `P0-NOTES.md` … `P8-NOTES.md`（同目录），**待办见 `TODO.md`**（有未决的音频管线问题 T1）。

## 1. 构建

```sh
cd /var/minis/workspace/musicapp && sh build.sh p9
# 产出 out/DuoleMusic-p9.apk（当前 0.9）
```

链条（有 libs/*.aar 时）：
`extract-libs → aapt2 compile(app+libs) → aapt2 link(--extra-packages 生成库 R)
→ javac → R8(shrink+minify) → 打包 → zipalign → apksigner → 产物自检`

无 libs 时退化为 `d8`，跟以前一样。

**不要改回 Gradle** —— 详见 `BUILD-INFRA.md` §2（体积/内存/耗时对比）。

### AndroidX 手动构建的三个坑（已踩过）

1. **`curl` 必须加 `--http1.1`** —— `dl.google.com` 走 HTTP/2 会 SSL 中断
2. **AAR 里没有 R 类** —— 必须 `aapt2 link --extra-packages`（**冒号分隔**）
   自己造 R 会漏 `styleable`（`int[]` 不是 `int`），运行时 `NoSuchFieldError`
3. **R8 的 keep 规则要自己写** —— 只 keep `RecyclerView` 会裁掉
   `LinearLayoutManager`。现在保整个 `androidx.recyclerview.widget.**`

工具位置（会话重置后仍在 `/opt/tools/`，但要复查）：
`android.jar`(compileSdk 35) · `aapt2_x86_64`(需 `qemu-x86_64` 前缀跑) · `d8/d8.jar` ·
`apksigner.jar` · `debug.keystore`(口令 android) · `zipalign.py`

## 2. 测试

**一条命令跑全部**：

```sh
cd /var/minis/workspace/musicapp && sh tests/run.sh
# 40 个套件 · 866 项断言 · 0 失败 · 2 跳过（需要外部音频夹具）
# 只跑某几个：sh tests/run.sh Analytics
```

`tests/run.sh` 会自动编译被测源码（含 ui 包里可单测的静态方法）并逐套跑。
**build.sh 本身不跑测试**，只做构建和布局越界自查。

三个容易踩的点：
1. `org.json` 在 android.jar 里是空桩（调用即抛 `Stub!`）—— 需要真实实现，
   且**必须排在 android.jar 前面**，否则加载到桩
2. 编译 ui 包要带 `work/jars/*.jar`（AndroidX），并给 javac 限内存
   （`-J-Xmx700m`），否则在 proot 里会被 OOM kill
3. 需要外部音频文件的套件（EmbTest / TagWriteTest）在缺夹具时打印「跳过」并返回，
   脚本把它计为跳过而不是失败

### 主要套件

| 套件 | 项数 | 测什么 |
|---|---|---|
| ParseTest | 35 | 文件名解析 |
| QueueTest / QueueMoveTest / ShuffleTest | 83 | 队列、拖动重排、随机 |
| LrcTest / LyricFallbackTest / NullLyricTest / LyricJumpTest | ~110 | 歌词解析与跳转映射 |
| PlaylistTest / FavoriteTest | ~60 | 播放列表、我喜欢 |
| **AnalyticsRealTest** | 42 | **直接跑真实 Analytics.build**（不复刻） |
| **AnalyticsTest** | 38 | 统计口径：时区、星期换算、连续天数 |
| **PcmGainTest** | 30 | 增益算法、削波保护、各格式边界 |
| **BackupTest** | 20 | 备份格式容错、覆盖前留备份 |
| **ListenLogTest** | 20 | 事件流序列化、坏数据丢弃 |
| **BootGateTest** | 14 | 两异步条件时序 |
| **ClickTargetTest** | 17 | 点哪首播哪首（按 path 定位） |
| **ScopePlayTest** | 16 | 播放/随机只作用于当前列表 |
| **PipelineStateTest** | 12 | 播放通路状态判定 |
| **UriNameTest** | 16 | content:// 路径解码 |
| **LastPlayTest** | 14 | 上次播放恢复 |

## 3. 代码地图

```
app/src/com/minis/music/
├── MainActivity.java      五 Tab 宿主 + 权限引导 + 扫描调度 + 详情页 + 队列页 + 迷你条
├── SettingsActivity.java  设置页（扫描目录 / 缓存 / 统计）
├── data/
│   ├── Track.java         曲目数据（albumKey 归并专辑）
│   ├── Album.java         专辑聚合（曲目排序、总时长）
│   ├── Artist.java        艺人聚合（曲目 + 专辑）
│   ├── Library.java       内存曲库：曲目/专辑/艺人三索引 + 搜索 + 最近添加
│   ├── LrcParser.java     LRC 解析/编码嗅探/二分查找/纯文本均分（纯逻辑可测）
│   ├── EmbeddedLyrics.java 内嵌歌词：FLAC VORBIS / MP3 USLT / MP4 ©lyr
│   ├── Prefs.java         偏好（扫描目录）——**不要叫 Settings，会撞 android.provider.Settings**
│   ├── Playlist.java      播放列表（只存路径，不存 Track 对象）
│   ├── PlaylistStore.java 播放列表持久化（先写 .tmp 再 rename）
│   ├── TagWriter.java     把元信息/歌词/封面**真正写回文件**（FLAC Vorbis / MP3 ID3v2.3）
│   ├── MetaReader.java    标签读取 + parseName 拆解 + 旁挂封面查找
│   ├── NameResolver.java  歌名/艺人判定打分（4 个证据）
│   ├── Scanner.java       递归遍历 + 差量 + 两遍判定 + 排序
│   └── TrackIndex.java    index.json 缓存（紧凑数组格式）
├── play/
│   ├── Queue.java         队列：顺序/循环/随机（纯逻辑，可单测）
│   ├── HiResPlayer.java   MediaCodec→float PCM→AudioTrack，申请 bit-perfect 混音
│   └── PlayerService.java 前台 Service + MediaSession + 通知栏 + 音频焦点 + 拔耳机
│                          （HiRes 失败自动回落 MediaPlayer）
├── ui/
│   ├── CoverView.java       圆角封面（自己画，无依赖，支持圆角阴影轮廓）
│   ├── NowPlayingView.java  全屏播放页（背景/手势/进度/时钟外推/歌词切换）
│   ├── LyricsView.java      歌词视图（滚动/高亮/逐字 clip/点击跳转）
│   ├── TrackRecyclerAdapter.java RecyclerView 版歌曲/队列列表（DiffUtil）
│   ├── Press.java           按钮按下弹性反馈（SpringAnimation）
│   ├── FlyCover.java        共享元素转场：封面从迷你条长到全屏
│   ├── QueueAdapter.java    （旧）ListView 版队列行
│   ├── Scrubber.java        可拖动进度条（常态细/按下粗）
│   ├── TabBar.java          底部 Tab（自绘，不依赖 AndroidX）
│   ├── CollapsingHeader.java 大标题收缩助手
│   ├── TrackAdapter.java    歌曲行
│   ├── AlbumAdapter.java    专辑网格
│   └── ArtistAdapter.java   艺人行
├── net/
│   ├── NetFetch.java      联网补歌词(LRCLIB)/封面(iTunes 五区)，带 3 次重试
│   └── Chinese.java       繁简转换（opencc 生成的 2313 组，别手写）
└── util/
    ├── CoverStore.java    封面抽图 + 磁盘/内存缓存
    ├── ColorPicker.java   主色提取（自实现 HSV，不依赖 android.graphics.Color）
    └── Blur.java          三遍盒式模糊（不用 RenderEffect，API26 也能跑）
```

## 4. 已拍板的设计

- 只有 `android.jar + d8`，不用 AndroidX/Compose/ExoPlayer
- `MANAGE_EXTERNAL_STORAGE` + 直接文件路径（MediaStore 读不到 `.lrc`）
- 元信息：标签 → 文件名解析 → （P4）联网补
- 索引差量：`(path, mtime, size)` 三者都没变才复用
- 播放 `prepareAsync`（259MB 的 FLAC 同步 prepare 会卡 UI）
- 联网默认关

## 5. 踩过的坑

**5.a `RenderEffect` 在 `android.graphics` 不在 `android.view`**
探针编译时报 cannot find symbol，改包名即好。

**5.b `A-Lin - 给我一个理由忘记` 被连字符拆开**
`indexOfSeparator` 原来取「最靠前的分隔符」，导致 `A-Lin` 里的 `-` 抢先命中。
修法：优先找带空格的 `" - "` / `" – "` / `" — "`，都没有才退化为裸 `-`。

**5.c 中文库里夹英文歌会判反**
第一版「全库侧别偏好」无条件加到两侧分。真实曲库是「歌名-歌手」（偏好偏右），
于是 `Taylor Swift - Blank Space` 被带偏成左边是歌名。
修法：侧别偏好**只在「中文对中文」时生效**。拉丁对拉丁（Artist - Title）、
中外混合（拉丁那侧是艺人）几乎是通用规律，不能被库内偏好推翻。

**5.d 孤立曲目污染侧别投票**
第一版把「只有文字系统先验」的行也算"高置信"，于是 `五月天 - 温柔` 这种孤例
投出了错误一票，把整个库的偏好带反。
修法：`confident()` 只看**硬证据**（标签权重 3 / 词频最多 2.1），要求 |硬证据| ≥ 0.7。
只靠先验的行不参与投票。

**5.e `permScreen` 是 ScrollView 却强转 LinearLayout**
会 ClassCastException。字段类型声明成 `View`。

**5.f ListView 高亮别在暂停时清掉**
暂停就把 `setPlaying("")` 会让人以为没选中。

**5.g apksigner 报 v1 false**
minSdk 26 只需要 v2/v3，两个都 true，安装无碍，不用管。

**5.h XML 注释里不能出现 `--`**
我拿 `<!-- ---------- 分节 ---------- -->` 当分隔线，aapt2 直接报
`not well-formed (invalid token)`。注释内连续两个及以上 `-` 是非法 XML。
换成 `====` 或单个 `-`。

**5.i 不能写 lambda**
精简版 `android.jar` 里没有 `java.lang.invoke.LambdaMetafactory`，
`v -> foo()` 编译报 `cannot find symbol: method metafactory` / `Unable to find method`。
**一律用匿名内部类**。写代码时别图省事。

**5.j `goto` 是 Java 保留字**
方法名不能叫 `goto`，编译报 `illegal start of expression`。改 `goTab`。

**5.k `<include>` 的 `android:visibility` 不保证生效**
`include` 只保证覆盖 `layout_*` 系列属性。详情页初始隐藏靠代码里
`hideDetail()` 显式设 GONE，别指望 XML。

**5.l P1 删掉了旧的 `play/Player.java`**
服务化之后 `PlayerService` 自带 MediaPlayer，两份并存会误改到死代码。

**5.m 深浅色必须移除 `configChanges` 里的 `uiMode`**
留着 `uiMode` 时系统不会重建 Activity，`values-night` 的资源永不生效，
界面会卡在旧配色。移除后系统重建，索引缓存命中，代价只是重扫一次（毫秒级）。

**5.n 深浅色两套 color key 必须完全一致**
`values/colors.xml` 与 `values-night/colors.xml` 少一个 key，深色下就会
fallback 到浅色值（例如白底白字）。有校脚本检查，见 §2 后面。

**5.o `android.graphics.Color` 在 android.jar 里是 stub**
`Color.red/green/blue/RGBToHSV` 在主机构建里调用直接抛 `RuntimeException: Stub!`。
需要颜色计算时**自己写**（`ColorPicker` 里已有 toHsv/fromHsv 纯实现），
别用 framework 的静态工具方法——那类方法在编译期能过、运行时崩或测不了。
同理：`Bitmap.createBitmap` 等也是 stub，所以算法要能脱离 Bitmap 单独测。

**5.p 灰阶图片不能强行提饱和度**
`ColorPicker.tune` 早期无条件把饱和度拉到 ≥0.30，导致纯灰封面被算成 `#805A5A`
（灰色 h=0，也就是红）。饱和度 <0.12 必须判定为中性色，只调明度不造色。

**5.q 封面阴影要设 outline provider**
`setElevation` 默认按 View 矩形算阴影，圆角封面会出现**方角阴影**，一眼假。
必须 `setOutlineProvider` 给 `setRoundRect`，否则观感全毁。

**5.r `radius` 原本声明成 final**
后来需要支持运行时改圆角（Now Playing 用 12dp，列表用 8dp），得去掉 final。

**5.s ★ 自定义 View 必须有 `(Context, AttributeSet)` 构造**
P2 打不开就是因为这个：`NowPlayingView` / `Scrubber` 只有 `(Context)` 构造，
而它们要出现在 XML 里。`LayoutInflater` 只会去找 `(Context, AttributeSet)`，
找不到就抛 `InstantiationException`，**App 一启动就闪退**。

最阴的地方：javac 通过、d8 通过、aapt2 通过、签名通过、资源交叉校验也通过。
编译期完全看不出问题，只在真机上炸。构建链不替你检查这个。

已加守门脚本：`python3 tools/checkviews.py` —— 扫所有 layout XML 里的自定义 View，
检查源文件是否有 2 参构造。**每次改布局或新增自定义 View 后跑一次。**

**5.u iTunes 美国区搜不到华语歌**
封面抓取要轮询 tw/hk/us/sg/jp 五个区。台湾区华语命中率最高。
另外台/港区曲名是繁体，国内文件名是简体，比较前必须用 opencc 归一成简体，
否则 bigram 相似度低到匹配不上。`囍`→`喜` 这类异体字 opencc 不处理，手写映射。

**5.ad ★ 音频格式三件事不能混：AudioTrack 容器 / 解码器输出 / 混音器**
`HiResPlayer` 第一版把三者搅在一起，结果「乱唱」（一片噪音）。规则：
- **AudioTrack 的数据格式必须等于解码器真实输出格式**（由
  `MediaCodec.INFO_OUTPUT_FORMAT_CHANGED` → `getOutputFormat()` 的
  `KEY_SAMPLE_RATE/CHANNEL_COUNT/PCM_ENCODING` 决定），不能拿自己设置的编码去猜
- **写入时不做任何位深转换**，解码器吐什么字节原样写
- `setPreferredMixerAttributes` 只管"能不能拿到位完美"，与数据格式无关，失败也照播
- 写入长度要对齐到帧边界（`alignLength`），否则 AudioTrack 拒收或错位

连带两个坑：
- 改成延迟建 AudioTrack 后，`start()` 里 `track == null` 就 return → 整个解码线程没启动，
  变成**完全没声音**。`start()` 只能依赖 `codec != null`。
- `pause()` 后 `getPlaybackHeadPosition()` 不前进，进度条会跳回开头 → 要记 `lastPausedPos`。
详见 `PLAYBACK-FIX.md`。

**5.ai ★★ 替换文件绝不能「先删再改名」**
```java
if (!f.delete()) { ... }
if (!tmp.renameTo(f)) { ... }   // ← rename 失败 = 原文件永久丢失
```
`renameTo` 在 Android FUSE 存储上会失败（返回 false 而不是抛异常）。
规矩：**先把原文件改名成 .bak，校验新文件，再改名替换，成功后删 .bak**，
任何一步失败都回滚。见 `TagWriter.safeReplace()`。这是会丢用户数据的坑。

**5.aj ★ list.clear() + addAll(自己) = 清空**
`Library.setTracks(library.tracks)` 是自引用。而实现是
`tracks.clear(); tracks.addAll(list);` —— list 就是 tracks，清完就空了。
表现是「曲库突然一首歌都没有」。修法：检测 `list == tracks` 直接跳过 clear；
并且先拷贝到临时 list 再操作（顺便兼容不可变列表）。
**任何「接收 List 又要清空自身」的方法都要防这个。**

**5.ak 后台线程不能碰 View**
`HiResPlayer` 的 `onCompleted` 在解码线程触发，一路传到 Activity 改 Adapter，
崩 `CalledFromWrongThreadException`。所有从播放器发出的回调都必须 `Handler.post` 回主线程。

**5.al 封面写入后要回填 artPath 并清缓存**
扫描时 `t.artPath = ""`（那时没 jpg），联网写入 jpg 后不回填的话
`hasCover()` 一直 false，`CoverStore.load()` 直接返回 null，封面永远不显示。
另外磁盘缓存用 mtime 判断时效会和「写标签改 mtime」打架，改成「文件存在就用」+
显式 `invalidate()`。

**5.ap 融入系统要去掉状态栏分割线**
状态栏用 window 纯色背景、内容区是渐变/图片 → 色差就是那条线。
必须 edge-to-edge：`setDecorFitsSystemWindows(false)` + 状态栏透明 +
**`setStatusBarContrastEnforced(false)`**（三星不关这个，透明后仍画 scrim）+
给根布局加 padding。见 `util/EdgeToEdge`。

**5.bd ★★ 引第三方 jar 必须先查里面有没有 class**
`annotation:1.7.1` 和 `collection:1.4.0` 都是 **Kotlin Multiplatform** 产物，
jar 里只有 `.knm` 元数据，**一个 .class 都没有**。
- `annotation` 空了 → javac 报 `NonNull` 找不到（编译期能发现）
- `collection` 空了 → **编译期完全正常**，运行时 `RecyclerView` 构造
  就 `NoClassDefFoundError: SimpleArrayMap`（这就是 0.8 打不开的原因）

AGP 会按 variant 自动选对产物，手写脚本不会。**引完 jar 立刻检查 class 数**，
`build.sh` 里已加这道守门。已知可用版本：`annotation:1.3.0`、`collection:1.1.0`。

**5.bv 图标是给"多乐"（用户女儿的名字）做的**
所以整体调性要**暖、软、讨喜**，不是标准的冷硬播放键。具体调整：
- 底色从 Apple Music 正红改成**草莓红**（`#FF7B8A → #F13A52 → #B4112A`），偏珊瑚更暖
- 眼睛从 2.7 半径加到 **3.3**，并加**白色高光点** —— 萌感主要来自高光
- 加**两侧腮红**（半透明 `#45FF4461`）—— 最省事也最有效的可爱化手段
- 笑弧加宽加粗（3.2→3.4，跨度更大）
- 左侧色块换成**薄荷绿双音符**（不只是装饰，还暗合名字里的"多"）
- 三角的圆角加大，看起来"软"

**5.by ★★ 封面"不清晰"的三个真原因**
用户反馈专辑页/播放页封面糊。查下来不是一处：

1. **解码用 `RGB_565`** —— 只有 16bit 色（每通道 5/6/5）。
   封面的渐变和大面积同色区会出现明显色带，观感就是"发灰、不清晰"。
   → 全部改 **ARGB_8888**。
2. **`scale()` 按长边缩** —— 但封面 View 是 cover 效果（等比铺满再裁），
   需要**短边**够大。800×717 缩到 479 后短边只剩 429，再被放大 → 糊。
   → 按短边缩，抽成 `CoverMath.scaledSize` 便于单测。
3. **磁盘缓存 640 < 播放页需要的 1080** —— 缓存比显示尺寸小，必然放大。
   → `DISK_PX` 提到 **1200**。

配套：
- 改了缓存参数必须 **`CACHE_VERSION` +1**，否则旧缩略图继续用，用户以为"改了没用"
- 网格/详情页请求尺寸加 1.35 倍超采样，缩放交给 Canvas 双线性插值，比 1:1 贴更平滑
- JPEG 质量 88 → 95

**5.cr ★★★ 不要用 Android Debug 证书签名，否则会被判"安全威胁"**
`androiddebugkey` / 密码 `android` 是**公开的** —— 全世界每台开发机都有同一把私钥。
用它签的包等价于"任何人都能重新签名并替换"，Samsung Auto Blocker / Play Protect
会直接标记为「发现恶意代码」。

**实测对比**（同样从 Minis 安装、同样 targetSdk）：
| APK | 签名 DN | 是否报提醒 |
|---|---|---|
| 薪跳 | `CN=SalaryJump`（自建）| 不报 |
| DSDash | `CN=DSDash`（自建）| 不报 |
| Duole Music | `CN=Android Debug` | **报** |

换成 `CN=Duole Music` 自签证书后**立刻不报了**。

`build.sh` 现在优先用 `/opt/tools/duole.keystore`（alias `duolemusic`，
密码从环境变量 `DOULE_KS_PASS` 或项目根的 `.kspass` 文件读 ——
**不写进仓库**，因为仓库是公开的），没有才退回 debug。

**代价**：换签名后同包名的旧版必须卸载才能装。

**顺带纠正之前的错误判断**：我一度以为是 `MANAGE_EXTERNAL_STORAGE` 权限导致的
（为此做了整个 SAF 改造）。权限确实该降，但**它不是报提醒的原因** ——
去掉权限后照样报，换证书才解决。教训：对比实验要一次只改一个变量。

**5.cq 播放页空白到底放哪 —— 用户要的是「最底部」**
我试了三种位置，最后用户明确要：
```
顶栏
  ↓ 16dp
封面 → 歌名 → 规格 → 进度条 → 时间 → 按钮 → 随机循环
  ↓ 弹性空白 336px (122dp)
（屏幕底）
```
即**整块内容贴在上半部分，空白全落在最下方**。
不是"空白居中"（5.co 那版），也不是"空白在歌名和进度条之间"。

实测总高 2004 / 2340px，底部 336px 空白。

**5.co 播放页布局：封面靠上、空白居中**
反复调了五版才定下来。最终结构（从上到下）：

```
顶栏（wrap_content + minHeight 52dp）
  ↓ marginTop 16dp
封面（SquareBox, wrap_content, 正方形）
歌名 / 艺人 / 输出规格
  ↓ npSpacer (weight=1) ← 多余空间全落这里
进度条 / 时间 / 按钮 / 随机循环
```

**关键：npSpacer 放在「歌名之后、进度条之前」**。
放封面下面 → 封面和歌名被推开；放最底部 → 整块内容挤在上方。
放中间才是 Apple Music 的节奏：封面贴着顶栏、控件贴着底部、留白在中间。

实测（1080×2340）：顶栏底 +44px(16dp) → 封面 1014px → 歌名区 → 弹性 270px → 控件。

**5.cp 封面与背景的过渡**
- 阴影 18dp → **24dp**（深色背景上 18dp 几乎看不出层次）
- 背景模糊 72px → **44px**：图更小放大后更糊，
  72px 时还能看出"同款图片"的轮廓，两张图反而在视觉上打架

**5.cn ★★★ layout_weight 会覆盖子 View 自己的 onMeasure**
`SquareBox` 修成"收缩到封面尺寸"后完全没生效 —— 因为它的
`layout_height="0dp"` + `layout_weight="1"`，
**weight>0 时 LinearLayout 强制分配高度，忽略子 View 的测量结果**。

所以"正方形 + weight"这条路根本走不通：
- 要 weight 分空间 → 容器被强制成矩形
- 要正方形 → 不能有 weight

最终方案：
- `SquareBox` 用 `wrap_content`，自己决定正方形边长（min(可用宽, 可用高)）
- 前面放 `npSpacerTop`、后面放 `npSpacer`，两个 `weight=1` **平分剩余空间**
  让封面在"顶栏到歌名"之间垂直居中
- 歌词模式：`npSpacerTop` 收 GONE（歌词要让开头部），`npSpacer` 保留（控件贴底）

实测效果（1080×2340）：封面 1014px，多余 314px → 上下各 157px。
对比：0.10.2 上下各 237px（太散）、0.10.3 全在底部 424px（挤在上面）。

**5.cl ★★ weight=1 的容器会让"居中"变成"留白"**
`SquareBox` 原来吃满 `weight=1` 分到的全部高度（1488px），
封面是正方形只有 1014px → 上下各留 237px 空白，
歌名被推得离封面很远（截图里那 220px 间距）。

修法：SquareBox 的 `onMeasure` 里 `totalH = side + padV`（收缩到封面尺寸），
多出来的空间交给**放在控制区之前的 npSpacer** 吸收 —— 这样
封面和歌名贴在一起，多余空白挤在"按钮组和随机循环之间"。

**5.cm 随机/循环照 Apple Music 改成两端图标**
原来居中两个文字"随机/循环"，不像 Apple Music。
改成：左右各一个 52dp 图标按钮（52dp 点击区），中间用 `weight=1` 的
空 View 撑开。开启时 `setColorFilter` 变强调色红，关闭时次要色；
单曲循环换 `ic_repeat_one` 图标（带数字 1）。

**5.cj ★★★ 给固定高度的 View 加 paddingTop 会挤掉内容**
顶栏"始终被状态栏压住"的真正原因，第三次才定位到：

`npTopBar` 的 `layout_height` 是**固定 52dp（143px）**，
而 `applyTopInset` 给它加了 104px 的 paddingTop →
内容区只剩 39px，文字被挤进状态栏那一块，看起来"没有下移"。

**规则：要加动态 padding 的容器，高度必须是 `wrap_content` + `minHeight`**，
否则 padding 是在"吃掉"内容而不是"撑开"容器。
（同时兜底值 24dp 也偏小，三星挖孔屏状态栏约 40dp → 改成 38dp。）

**5.ch ★★ WindowInsets 监听器要装在 onAttachedToWindow，不能放构造函数**
`applyStatusBarInset()` 原来在 `init()`（构造函数）里调用 →
那时 View 还没进窗口，系统分发 insets 时回调永远不会来 → 顶栏仍被状态栏压住。
**正确时机**：`onAttachedToWindow()`，并在 `onVisibilityChanged(VISIBLE)` 时
再主动 `getRootWindowInsets()` 读一次（视图从 gone 变 visible 会重新分发）。

另外 `applyTopInset` 要允许"兜底值 → 真值"的单向修正（只允许增大，不允许缩小）。

**5.ck 波形要"跳动"，不是一块静态图形**
第一版只画了包络，看着像一块灰色的"地形图"，死的。
用户要的是"跳动" —— 所以加了第二层动画：

- 底形 = 整首歌的能量包络（这首歌本来长什么样）
- 跳动 = 每根柱子按自己的相位做正弦振荡，**相位按下标错开 0.55 rad**
  形成一道从左往右走的波
- 振幅 = `0.10 + 0.30 * 能量`，安静段几乎静止、高潮段跳得明显
- 用 `Choreographer.postFrameCallback` 驱动，跟随播放状态启停（暂停冻结、离开页面停掉省电）
- 能量做 gamma 0.72 提升，否则安静段柱子矮到看不见

**5.ci 进度条波形：后台一次性抽完，不做实时**
`util/Waveform` 用 MediaCodec 解完整首歌，按 96 个格子累计 RMS，
开方压动态范围 + 三点平滑，缓存到内存（路径 → int[]）。
播放时实时算会挤占解码线程、只有已播部分有数据。
`Scrubber.setWave(null)` 退回普通细线，有数据就画柱子（已播放亮色、未播放暗色）。

**5.cf ★★ 布局自查工具（tools/renderlayout.py）**
手动构建最大的盲区：布局错误（控件被挤出屏幕、层级遮挡、边距不对）
纯逻辑测试测不到，只能靠用户装机反馈。

这个工具把 layout XML 渲染成线框图 PNG，在 build.sh 里对每个布局自动跑，
越界会直接列出来。写它的时候自己也踩了几个 python 解析坑：
- `<merge>` 的子元素是**叠层**（父是 FrameLayout），不是纵向排列
- `layout_weight>0` + `layout_height="0dp"` 里的 0 是**占位符**，不能计入固定高度
- `layout_width/height` 的 `match_parent` 是字符串，`int()` 会抛异常，要先特判
- weight 分配前必须先扣掉所有子项的 margin，否则总宽会超出
- `<include>` 要递归展开，否则引用的页面完全是空的

**5.cg 播放列表拖动重排用 RecyclerView**
详情页原来用「手工 inflate 的 LinearLayout」，没法拖动。
给详情页加了一个 `RecyclerView`（默认 GONE），只在**播放列表**里显示；
专辑/艺人仍用 LinearLayout —— 它们的顺序是固定的（轨号/标题），重排没意义。

**5.cd ★★ MeasureSpec.getSize() 已经包含 padding**
`SquareBox.onMeasure` 里写成了：
```java
int totalW = padH + wSize;   // 错
```
`wSize` 是父容器给的**完整宽度（含 padding 区域）**，再加 padH 会让容器比父容器还宽，
子 View 在 `onLayout` 里居中后左边被推出屏幕 —— 视觉上就是「封面没有边距、贴边」。

正确：`totalW = wSize`（UNSPECIFIED 时才自己算 `side + padH`）。

**度量里凡是拿 `getSize()` 的结果，都不要再加 padding**，
需要内容区尺寸时是 `getSize() - padding`（这个是对的），不要反向加回去。

**5.ce 播放页所有元素统一 30dp 左右边距**
封面、歌名、艺人、输出规格、进度条、时间行、按钮行、随机循环全部用 30dp，
视觉上左右边缘落在同一条竖直线上，整页才"正"。
封面边距不能随便收（之前收到 12dp 想让它更大，结果和下面完全不对齐，很难看）。

**5.cc ★★ 新页面要确认它有没有被上层覆盖**
"播放队列点了没反应" —— 逻辑全对（`openQueue()` 设置了 VISIBLE），
但 `pageQueue` 在 `contentHost` 里，而 `nowPlaying` 是根布局上层的全屏覆盖层，
层级更高，队列页被完整盖住。

**排查方法**：看 `activity_main.xml` 的层级顺序。`contentHost` 里的东西永远在
`nowPlaying` / `pageQueue`（根级）之下。

修法：把队列页从 `contentHost` 挪到根 FrameLayout 的 `nowPlaying` **之后**。
不只是"能显示"，还更符合直觉 —— 队列本来就是从播放页出去的页面，
盖在播放页之上才对，不用先退出播放页。

**放根级的页面要自己避开状态栏**（edge-to-edge 之后），
`contentHost` 的 padding 保护不到它，需要 `EdgeToEdge.padTop(this, pageQueue)`。

**5.ca ★★ "正方形" 和 "layout_weight" 不能一起用**
播放页封面出过两轮布局错乱（封面顶到状态栏、歌名被挤下去、底部空一大截）。

根因是两种约束打架：
- `layout_weight` 按"剩余空间"分配
- 正方形要求"边长 = min(可用宽, 可用高)"

如果自定义 `onMeasure` 里 `setMeasuredDimension(side, side)` 直接撑正方形，
容器就不按 weight 分空间了 → 下面的控件被挤出屏幕。

**正确做法**：容器照常吃 weight（占满父给的高度），
`SquareBox` 只负责把**子 View** 约束成 `min(宽, 高)` 的正方形并在 `onLayout` 里居中。
这样封面不大不小、上下留白均匀，且完全不影响其他控件的布局。

**5.cb 不要用 post 量尺寸替代布局计算**
`post { 量尺寸 }` 依赖"布局完成"的时序，旋转/切歌词模式/键盘弹出都可能漏。
能用 `onMeasure`/`onLayout` 表达的，就在那里做。

**5.bz 播放页封面要占满可用宽度**
封面是正方形，**宽度直接决定大小**。左右边距 30dp 时封面只有 915px，
而可用高度有 1400px —— 多出的 485px 全浪费。
边距收到 **12dp**，并把歌名/进度条的间距压紧，封面从 915px 提到 ~1000px。

**正方形用自定义 View 的 onMeasure 保证，不要在 post 里量**
`post { square(cover) }` 依赖"布局完成"的时序，旋转/切模式时会漏。
换成 `SquareBox`（`onMeasure` 里 `min(可用宽, 可用高)` 强制正方形），任何时刻都成立。

**5.bx 图标第二版：更圆润 + 挂小星星**
- 三角的圆角进一步加大（控制点从 46/70 移到 48/64，肩部更圆）
- 音符符头 4.1 → 4.2，符干改细
- 右上角挂**两颗四角星**（sparkle）：大星贴高位音符，小星再右上错开。
  用四角星而不是五角星 —— 同样可爱，但 48px 下不会糊成一团。
- 音符与三角之间拉开 2dp 呼吸感（原来贴太近，构图拥挤）

**5.bw rendericon.py 的圆弧算法要用 SVG 规范**
第一版用"圆心取端点之一"的土办法，只在 90° 圆角处勉强对，
**画正圆时会算成菱形**（眼睛看起来是糊的）。
必须按 SVG F.6.6 的端点→圆心公式算。

**5.bt 启动图标用 mipmap PNG，不用 vector**
矢量 drawable 作为 `android:icon` 在部分启动器上会显示异常（缩小/空白）。
生成 mdpi~xxxhdpi 五档 PNG（48/72/96/144/192）最稳。

**圆角要交给系统**：Android 8+ 启动器会自己给图标加圆角/圆形遮罩。
图里再画圆角会出现"圆角套圆角"，边缘还可能露黑。
所以 mipmap 用的是**满版方形**版本（`ic_launcher_full.xml` 渲染出来的），
带圆角的 `ic_launcher.xml` 只用于预览和旧系统。

**5.bu 渲染 vector 预览时的两个坑**
写 `tools/rendericon.py` 自查图形时踩到：
1. `<path ...>` + `<aapt:attr>` 的写法里，正则 `(.*?)(?:/>|</path>)` 会被
   `<aapt:attr .../>` 的自闭合斜杠提前截断，导致 gradient 落在块外（图标渲染成无底色）。
   改成按 `<path` 的位置切块。
2. 用两段 `A` 弧画圆不收尾会留"尾巴"，要四段弧 + `Z`。

**5.bq ★★ 播放页整屏白板：alpha 停在 0 没复位**
`prepareForFlyIn()` 把 `content/cover/bg/scrim` 全部设成 alpha=0；
关闭时 `fadeOutContent()` 又把它们设成 0。
**下次打开如果走"没有封面可飞"的分支**（只调外层 `setAlpha(0→1)`），
内部这些 View 仍然是 0 —— 界面一片空白。浅色主题下尤其明显（整屏白）。

修法：
- 打开时先调 `resetAlphaForShow()` 把所有子 View alpha 归位，再决定要不要转场
- `fadeInContent()` 加 420ms 兜底：动画被系统取消（切后台/快速连点）时强制归位
- 关闭后也调 `resetAlphaForShow()`，保证下次打开是干净的

**5.br ★ 播放页底色不能跟主题**
浅色主题下 `@color/bg` 是纯白，而歌词是白字、封面渐变是深色。
一旦封面没加载出来（或加载中）就露出整屏白底。
**播放页的底色固定 `#0B0B0F`**，`art == null` 的兜底也用深色，不看主题。

**5.bs 入口日志要放在所有分支之前**
`play()` 的日志原本放在 `compatMode` 判断之后。一旦走了兼容模式就没有任何记录，
日志里只剩 `playWithMediaPlayer`，看起来像"高解析通路从未被尝试"，
排查时会走错方向。**关键路径的第一条日志要放在函数最开头。**

**5.bp ★ 随机模式的语义：点某一首歌必须释放随机**
`Queue.setList` 原来无条件 `if (shuffle) applyShuffle()`，
结果用户开着随机时从列表点某一首歌，队列立刻被打乱 ——
他点的是"播放这一首"，"下一首"却变成随机另一首，完全不符合预期。

正确语义（对齐 Apple Music）：
- **用户点了某一首歌播放** → 释放随机，从这里往后顺序播
- **「随机播放全部 / 随机播放这张专辑」入口** → 显式开随机

实现：`setList(tracks, index, keepShuffle)` 三参数版，
`PlayerService` 提供 `setQueue()`（释放）和 `setQueueKeepShuffle()`（保留）两个语义清晰的入口。
不要靠"先 setQueue 再 setShuffle(true)"的调用顺序 —— 太脆弱。

**5.bm ★ 歌词排版：句间距过大 + 字号三级跳 = 没有层次**
- `GAP_DP` 44 → **26**。44dp 等于每句话之间空一整行，非常松散；
  Apple Music 的行距是紧凑的，靠字号和透明度分层，不是靠留白。
- 字号 30/27/25（差 3sp）→ **30/24/23/22**（当前行与相邻差 6sp）。
  三级跳的问题是：所有非当前行看起来一样大，整块像普通文本，没有聚焦感。
- 透明度 100/55/38/25/15% → **100/52/33/22/12%**，衰减更陡。
- 行内行距改用倍数（1.18）而不是固定 6dp。

**5.bn 歌词区顶部要按窗口坐标算，不能直接 getBottom()**
`lyricHeader` 在 `npContent` 里，`getBottom()` 是**相对父容器**的；
而歌词层是铺满整屏的独立一层。直接拿 getBottom 会让顶部算小 → 第一行压到头部上。
正确做法：两者都取 `getLocationInWindow` 再相减。

**5.bo 边缘渐隐用按行衰减，别用 saveLayer + DST_IN**
`canvas.saveLayer(null, mask)` + `PorterDuffXfermode` 那套很脆弱，
而且 saveLayer 会分配离屏缓冲（性能差）。改成在每行的 alpha 上乘以
「到上下边界的距离因子」，效果一样，代码量 1/3。

**5.bk ★★★ foregroundServiceType 的服务不能随便 startService**
服务声明了 `android:foregroundServiceType="mediaPlayback"` 时，
用 `startService()` 启动后**必须在 5 秒内调 `startForeground()`**，
否则 Android 14 直接杀掉（`ForegroundServiceDidNotStartInTimeException`）。

我的 `onStartCommand` 里只有 `current != null` 才 `goForeground()`，
冷启动时 current 必然是 null → 5 秒后被杀 → `bindService` 断开 →
`svc` 永远是 null → **点击播放静默无反应**（`if (svc == null) return;`）。

修法：
- **冷启动只 `bindService`**（BIND_AUTO_CREATE 自动创建，绑定服务不受前台时限约束）
- **播放时**才 `startService()` + `startForeground()`（连续调用，天然满足时限）

**注意防重入**：`goForeground()` 里调 `startService()` 会再触发 `onStartCommand`，
而它又会调 `goForeground()` —— 死循环。必须加 `isForeground` 标志。
`stopForeground()` 之后也要把标志置回 false，否则通知栏回不来。

**5.bl 静默 return 是排查杀手**
`if (svc == null) return;` 让"点了没反应"完全无从查起。改成 `ensureService()`：
提示 + 重新绑定 + 记日志。

**5.bi ★★★ "纯 Java" 要连编译产物一起验，不能只看 POM**
`recyclerview 1.2.1` 的 POM 只声明 `annotation/core/customview/collection`，
jar 里也查不到 `kotlin/jvm` 引用 —— 看起来是纯 Java。
但实际运行崩在 `AdapterHelper.recycleUpdateOp` → `kotlin/jvm/internal/Intrinsics`。

真正的原因是**别的库**：`core 1.13.1`、`lifecycle 2.6.2`、`lifecycle-common 2.6.2`
都是 Kotlin 写的，只是它们的 kotlin 引用没在那几个类上体现。

**判断标准**：对每个 jar 的全部 class 扫一遍 `kotlin/jvm` 字节串，
任何一个命中就说明这个库需要 kotlin 运行时。

**已验证的纯 Java 版本**（全部 0 个 kotlin 引用）：
- `core:1.10.0`（1.12.0 起是 Kotlin）
- `lifecycle-runtime:2.3.1`
- `lifecycle-common:2.3.1`
- `coordinatorlayout:1.1.0`
- `recyclerview:1.2.1`
- `annotation:1.3.0`、`collection:1.1.0`
- `palette:1.0.0`、`dynamicanimation:1.0.0`、`customview:1.1.0`

**5.bj 播放失败可能不是播放器的问题**
列表布局崩溃（inflate 失败）会让整个 Activity 起不来，表面看是"不能播放"，
实际根因在别处。先看崩溃日志再查播放逻辑。

**5.bf ★★ 依赖漏了会一次崩一个 —— 用 missingdeps.py**
手动管 AndroidX 依赖，漏库必然发生。崩一个补一个太慢。
`tools/missingdeps.py` 解析 dex 的 `type_ids`（所有引用到的类型）减去
`class_defs`（实际定义的类），**一次列出全部缺失**并按包归组。
已接入 build.sh 自动跑。

**5.bg ★ 遇到"补一个又缺一个"，先看有没有纯 Java 老版本**
`recyclerview 1.3.2` 是 Kotlin 写的 → 需要 `customview-poolingcontainer`
→ 又需要 `kotlin-stdlib`（1.67MB / 949 类）→ 又需要 `core-ktx`、`arch-core`…
**`recyclerview 1.2.1` 是纯 Java，202 个 class，零外部依赖**，功能一样。
换版本比补依赖省事得多。

**5.bh 注解缺失可以放空 stub**
`androidx.annotation.DeprecatedSinceApi` 只有 `NotificationCompatSideChannelService`
（Wear 专用）引用。为它拉整个 `annotation-experimental` 不值得 ——
在 `app/src/androidx/annotation/` 放个空注解定义即可，运行时零行为。

**5.be R8 混淆后验证类存在必须用 mapping.txt**
`--pg-map-output mapping.txt` 里有 `原名 -> 混淆名` 对照。
注意：**mapping 用点号（`androidx.foo.Bar`），dex 描述符用斜杠**，
转换时别忘了 `.replace('.', '/')`，否则全部误报缺失。

另外：纯静态工具类（Press / FlyCover）会被 R8 **内联并删除**，
这是正常优化，不该当成功能丢失。

**5.ba annotation 1.7.1 里没有 class**
`androidx.annotation:annotation:1.7.1` 是 Kotlin Multiplatform 版本，
jar 里只有 `.knm` 元数据，**一个 class 都没有**。`NonNull` 找不到就是这么来的。
用 **1.3.0**（纯 Java，66 个 class）。

**5.bb DiffUtil 的 areContentsTheSame 别写三元**
`&&` 优先级高于 `?:`，把 `a.x == null ? ... : ...` 接在一串 `&&` 后面会被整行解析错。
用现成的 null 安全比较函数。

**5.bc 拖动重排必须修正当前播放位置**
`Queue.moveItem` 里三种情况：拖的是当前曲目（pos=to）、从前面拖到后面（pos--）、
从后面拖到前面（pos++）。算错的话界面上拖一下"下一首"就跳错歌。
`QueueMoveTest` 27 项锁住。

**5.az ★★ AndroidX 无 Gradle 构建（已打通）**
详见 `BUILD-INFRA.md`。三个致命细节：
- curl 必须 `--http1.1`
- AAR 无 R 类 → `aapt2 link --extra-packages`（冒号分隔），
  自己造会漏 `styleable`（`int[]`）→ 运行时 `NoSuchFieldError`
- R8 keep 规则自己写，只 keep 父类会裁掉实现类 → 运行时崩

**R8 混淆后不能用类名判断是否被裁** —— 类名会被改。要用类里唯一的字符串常量，
或者看 XML/清单里引用的类全名（它们被 keep 了所以原名保留）。
`tools/verifyapk.py` 就是干这个的。

**5.ay ★ scrollY 是「滚动量」不是画布坐标**
`curIndex = -1`（还没定位到行）时我写了 `scrollY = focusLine()`，
把滚动量当成了画布坐标，结果第 0 行被算到 y=0 处、被 clipRect 裁掉，
屏幕上第一行实际出现在 42% 以下 —— 就是"上方空一大片"。
正确：`scrollY = focus - paddingTop`（让第 0 行顶部落在 paddingTop）。
顺带：`setLrc()` 里 `scrollY = 0f` 也是错的，0 表示内容顶到画布 0 点，同样被裁。

**5.ax ★ 改 padding 后必须重算派生状态**
`scrollY` 是按「可用高度」算的。只改 `padding` 而不重算 `scrollY`，
歌词就会停在旧位置 —— 截图上看像是"没挨着头部" + "底部没填满"两个独立问题，
其实是同一个根因。覆盖 `setPadding` 和 `onSizeChanged`，变化时直接对齐一次。

**5.av ★ 歌词滚动公式里不该出现 focus**
绘制时行 i 顶部 = `(focus - scrollY) + rowTops[i]`，要让当前行居中在 focus：
`scrollY = rowTops[cur] + 行高/2`。**focus 不进这个公式**，它只决定行画在屏幕哪。
我一开始写成 `rowTops - focus + 行高/2`，结果第 0 行被推到屏幕 42% 处，开头空一大片。
下限用 `focus - paddingTop`，让开头几行贴着头部下沿开始。

**5.aw 底部留白要测量控件实际高度**
歌词层只留 28dp，而播放控件区实际 130~150dp（进度条+时间+三个按钮+随机循环），
歌词直接画到按钮后面。要从进度条的位置反推整块高度，不能写死。
见 `NowPlayingView.controlsHeight()`。

**5.at ★ padding 不等于裁剪**
给自定义 View 设 `paddingTop` 只是挪绘制起点，**内容照样画在 padding 区域里**。
我把歌词层 paddingTop 设成 96dp 想让它让开头部，结果滚上去的歌词直接盖住了
封面和歌名。必须显式 `canvas.clipRect(getPaddingLeft(), getPaddingTop(),
w - getPaddingRight(), h - getPaddingBottom())`。

**5.au 改子 View 的可见性会塌陷 LinearLayout**
歌词模式把封面容器设 GONE，它是唯一 `layout_weight=1` 的子项，
一塌陷后面的进度条和按钮整体上移跑到屏幕中间。
解法：加一个仅在歌词模式显示的弹性占位（`height=0dp, weight=1`）把它顶回去。
**任何有 weight 的子项被 GONE 之前，先想清楚谁来接管那块空间。**

**5.aq 歌词要铺满全屏才看得到"待播放"的行**
把 LyricsView 放在封面的容器里，高度只到封面区为止，当前行之后就没内容了。
必须提到页面层级 + paddingTop 让开头部，歌词才能一直排到屏幕底部。

**5.ar 歌词模式下要清干净残留控件**
只隐藏封面不够 —— 歌名/艺人/输出规格那几行还在，会压在歌词上
（用户截图里左下角那个「晴天 / 周杰伦」）。

**5.as 多行逐字高亮要按字符数分配**
按「最大行宽 × 进度」裁剪是错的：第一行满了、第二行没亮完进度就到头。
要按总字符数均摊到每行，逐行 clipRect。见 `LyricsView.litCharsPerLine`。

**5.an 歌词长句必须自动换行，不能截断**
`ellipsize(END)` 会把一整句歌词砍成「苦心选中今天 想车你…」，读不通。
用 `StaticLayout` 自动折行。代价是每行的字号随距离变化 → 换行位置也变 →
当前行切换时要重排一次（`rebuildLayouts`），滚动时用缓存。

**5.ao 控件自动隐藏时，点一下只能唤出不能跳转**
隐藏状态下用户点屏幕的意图是「我要看控件」，不是「跳到这句」。
如果这时执行 seek，想看进度条反而把播放位置改了。分成两种状态处理。

**5.am ★ 只有歌名时靠「时长 + 曲库一致性」判别原唱**
搜「晴天」会返回周杰伦 + 一堆翻唱，纯标题相似度全是 1.0，第一个可能是翻唱。
四个信号（`NetFetch.scoreOne`）：时长精确匹配 +0.90、曲库已有该艺人 +1.5、
标题相似度、跨区上架（2区+0.12/3区+0.22，故意放低）。
两个坑：
- **版本标签 `(Live)` 只在时长对不上时降权** —— iTunes 常把正式录音标成 Live，
  时长一秒不差时无脑降权会把正确答案压掉
- **重复命中不能自乘** —— 用 `c.score` 做 max 会让每次命中把上次加成再算一遍，
  分数指数膨胀，一个翻唱者发 3 个版本就刷到第一。必须用独立的 `bestRaw` 累积
- 自动采用门槛定了 **2.5**：全球发行翻唱能到 2.1，2.0 会放它进来，**填错比不填更糟**

**5.ag ★ 写标签绝不能碰音频数据**
`TagWriter` 的做法：只重写元数据区，音频数据原样拼接（临时文件 + rename）。
**验证方法**：`ffmpeg -i 文件 -f md5 -` 比对写入前后的解码结果，必须完全一致。
实测 24MB / 139MB(192k-24bit) FLAC 和 MP3 都过了，文件只增加 85 字节。
- FLAC：STREAMINFO 必须在首位且不标 last，重建 VORBIS_COMMENT 后放最后
- MP3：保留不认识的 ID3 帧，只替换 TIT2/TPE1/TALB/TRCK/TDRC
- 封面**不写标签**，写同名 jpg —— 旁挂安全得多，播放器都认

**5.ah 联网结果不能只丢缓存**
早期版本把联网找到的歌词/封面写进 `cacheDir` 就完事，界面上永远不会变，
还留了个假的「重新扫描让它生效」按钮。用户看不到效果 = 功能没做。
现在真正写回文件（`TagWriter`），并且写完后 `refreshAfterMetadataChange()` 立即刷新界面。

**5.ae ★ seek 不能让 UI 线程持锁**
解码循环原来用 `synchronized` 把整轮（含 `track.write(WRITE_BLOCKING)`）包住，
UI 线程 seek 要拿同一把锁 → 必须等阻塞写完 → 拖动进度条声音卡。
改成：`seekTo()` 只置 `seekRequested` 标志立即返回，真正的 flush 由解码线程
在轮次开始时执行（`codec.flush()` 也只能在解码线程里调）。

配套三点：
- 缓冲限制在 250ms（192kHz float 的 `minBuf*2` 可能 3MB，seek 后填满太慢）
- seek 后先 `setVolume(0)`，写入第一块数据再淡入，否则有爆音
- `getPlaybackHeadPosition()` 在 flush 后**不归零**，位置计算要扣 seek 基准

**5.af 整数除法显示采样率会丢小数**
`44100/1000 = 44`。要 `String.format("%.1fkHz", hz/1000.0)`。

**5.aa `AudioTrack.setPreferredMixerAttributes` 在精简 android.jar 里不存在**
但 `AudioManager.setPreferredMixerAttributes(AudioAttributes, AudioDeviceInfo,
AudioMixerAttributes)` 在，而且带 `MIXER_BEHAVIOR_BIT_PERFECT`。
用 AudioManager 那条路才对——它还能指定输出设备。
24bit 用 `ENCODING_PCM_24BIT_PACKED`，USB 设备类型是 `TYPE_USB_HEADSET/TYPE_USB_DEVICE`。

**5.ab 繁简对照表不能手写**
第一版手写，漏了「与→與」，导致「志明与春娇」查不到歌词（其他三首都行，所以不易察觉）。
改用 opencc 对 6763 个常用汉字批量生成，得到 2313 组差异字。
单向字（著→着、囍→喜、臺→台）必须在建反向表**之后**覆盖，否则会污染 S2T
（「着」变「著」、所有「喜」变「囍」）。opencc 还输出异体字「爲」，要规范成「為」。

**5.ac LRCLIB 经常回 503**
不带重试会漏掉大量结果。3 次重试 + 递增间隔。

**5.x 自己写的类别叫 `Settings`**
`android.provider.Settings` 已存在，同名会 `reference to Settings is ambiguous`。
改名 `Prefs`。

**5.y 结构性 replace 一定要 assert**
往布局里插队列页时，匹配串用的注释文本早前被脚本改过，`replace` 静默没生效，
构建照样成功，只是页面根本不显示。**所有 UI 结构调整后要 grep 确认 id 真进了布局**，
或者直接 `assert old in s`。

**5.z 内嵌歌词是真实存在的**
`晴天.flac` 的 `LYRICS` 标签里有完整纯文本歌词（无时间轴）。
`MediaMetadataRetriever` 读不到，必须自己解析 FLAC VORBIS_COMMENT / MP3 ID3 USLT / MP4 ©lyr。
纯文本歌词按行均分生成伪时间轴，并标 `estimated = true`，UI 上写明「未同步」。

**5.w ★ OnTouchListener 里调 GestureDetector 必须无条件 return true**
`gd.onTouchEvent(e)` 在 ACTION_DOWN 时返回 **false**（`onDown` 默认返回 false），
View 就收不到后续事件 —— 单击、双击、滑动**全部失效**，而且不报任何错。
正确写法：

```java
cover.setOnTouchListener(new OnTouchListener() {
    public boolean onTouch(View v, MotionEvent e) {
        gd.onTouchEvent(e);
        return true;      // ← 无条件 true
    }
});
```

守门脚本：`python3 tools/checkgestures.py`（会读出 `return gd.onTouchEvent(e)` 这种写法，
也已反向验证能真正抓出问题）。

**5.v LRC 的小数位与 offset**
`[00:02.5]` 是十分之一秒（2500ms），不是 50ms。按位数分别 ×100/×10/×1。
`[offset:+500]` 表示歌词**提前**，所以比较时用 `ms + offset`，不是减。
两个都错了才会"看起来能跑但整体差半秒"。

**5.t 崩溃日志写在 Music 目录**
没有 adb 时看不到 logcat。`util/CrashLog` 把未捕获异常写入
`/storage/emulated/0/Music/_musicapp_crash.txt`，我可以通过挂载直接读到，
用户不用做任何操作。

### 5.ax 位置坐标不可靠 → 一律「按对象定位」（0.15.2）

**症状**：歌曲页（带头部）点第 0 行播第 1 首；搜索结果 8 条时点任意一行都错。

**两种坐标混用**：
- `getBindingAdapterPosition()` 是**外层**坐标（HeaderAdapter 包了一层，含头部偏移）
- `onBindViewHolder` 的 `position` 是**内层**坐标
- 过滤/排序后，holder 上 `final` 捕获的旧下标**静默失效**（DiffUtil 只换内容不换 holder）

任何一个当下标用都会错，而且「8 条数据时 6 不算越界」，边界检查根本拦不住。

**定论**：列表→播放队列，**只认对象身份，不认下标**。
```java
final String boundPath = t.path;              // 绑定时记住"这一行是哪首"
onClick → int p = indexOfPath(boundPath);     // 点击时在当前数据里重新找
```
用户点哪首就播哪首，头部偏移、过滤、排序、复用全都免疫。

### 5.ay 状态判定撒谎 → 「isPrepared」必须绑定当前音源（0.15.2）

**症状**：点播放没反应，或播的是上一首。

`HiResPlayer.stopSilently()` **故意不释放 codec**（省重复创建开销），
而 `isPrepared()` 原来是 `return codec != null` —— 切歌后 codec 还指着上一首，
于是 `toggle()` 认为"已准备好"，去 `start()` 那个旧 codec。静默，无报错。

同理 `prepare()` 的 `catch` 里没释放半成品 codec，失败后 `isPrepared()` 仍为 true。

**修法**：
1. 加 `private boolean prepared`，`prepare` 成功才 true，
   `release()` / `stopSilently()` / 失败分支都清 false，`isPrepared()` = `prepared && codec != null`
2. `PlayerService` 加 `hiresActive` / `mpReady` 两个"谁在驱动当前歌"的标志
3. `toggle()` 找不到就绪通路时 → **完整 `play(current)`**
   （重启从 LastPlay 恢复后，`current` 有值但没有任何播放器 prepare 过）

**通用教训**：`isXxx()` 这类状态判定必须回答"**对当前这个音源**成不成立"，
而不是"某个资源对象存不存在"。
资源复用（不释放 codec）和状态判定（isPrepared）一旦解耦，就会互相骗。


## 6. 下一步（候选，按价值排序）

## 5b. AndroidX 相关（0.8 起）

已启用 RecyclerView / SpringAnimation（dynamicanimation）。构建见 `BUILD-INFRA.md`。
**`annotation` 必须用 1.3.0**（纯 Java）；1.7.1 是 Kotlin Multiplatform，
jar 里没有 `.class`，`NonNull` 找不到。

> **按歌名找艺人已完成（0.7-p7）**：`NetFetch.findArtistsByTitle()` 接了单曲菜单入口，
> 批量补全也会先按歌名推断艺人。四个打分信号见 P7-NOTES，实测曲库 8 首全对。

1. **拖动重排** —— 队列和播放列表都还不能改顺序
1b. **中英文艺人名映射** —— `周柏豪` ↔ `Pakho Chau` 这类目前要手改
2. **Enhanced LRC 逐字时间轴** `<00:10.5>字`
3. **MP3 SYLT 帧** —— 同步歌词，目前只解析 USLT
4. **批量联网补全** —— 现在一次只能补当前一首

## 7. 待用户确认（P5 装机后）

**高解析（最重要）**
1. 播放页那行小字显示什么？`位完美` / `→ 降规` / 普通规格？
2. 有没有 USB DAC？系统同不同意申请？
3. 有没有哪首歌播不出声/报错（会自动回落到 MediaPlayer，但要知道）

**播放列表**
4. 新建 / 加歌 / 长按菜单是否顺手
5. 杀掉重开后列表还在不在

**联网**
6. 点「⋯ → 联网查找」结果是否合理（可能匹配到翻唱版）
7. LRCLIB 503 时是否提示清楚
