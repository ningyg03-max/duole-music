# Duole Music

一个纯本地的 Android 音乐播放器，Apple Music 风格的界面。

名字取自「多乐」——多一点快乐。图标是一个微笑的播放键。

- **不联网也能用**：默认零网络请求（联网补全需手动开启）
- **高解析音频**：`MediaCodec` 直通，Android 14+ 可申请 bit-perfect 混音
- **不用 Gradle**：手写构建链，APK 仅 468 KB

---

## 功能

### 资料库
| Tab | 内容 |
|---|---|
| **资料库** | 四宫格（艺人/专辑/歌曲/播放列表）+ 最近添加横滑大图 |
| **歌曲** | 全部曲目，大标题随滚动收缩 |
| **专辑** | 2 列封面网格 → 专辑详情（曲目按轨号排序）|
| **艺人** | 艺人列表 → 详情页 |
| **搜索** | 歌名/艺人/专辑三路合并，按匹配强度排序 |

### 播放
- **全屏播放页**：封面放大模糊 + 封面主色渐变背景、正方形封面卡片、跟手下拉收起
- **波形进度条**：从音频提取能量包络，96 根柱子**随音乐跳动**（可拖动 seek）
- **共享元素转场**：封面从迷你条「长」到全屏（弹簧物理）
- **后台播放**：前台 Service + MediaSession，通知栏/锁屏/蓝牙控制
- **播放队列**：顺序/单曲/全部循环/随机，长按拖动重排
- 拔耳机自动暂停、电话打断后恢复

### 歌词
- 来源优先级：**同名 `.lrc`** → **内嵌标签**（FLAC VORBIS / MP3 USLT / M4A `©lyr`）→ 无
- 长句自动换行（不截断）、多层透明度、上下边缘渐隐
- **逐字高亮**：Enhanced LRC 的 `<mm:ss.xx>` 精确时间轴；没有则行内线性插值
- 点击任意行跳转；控件 4 秒自动隐藏，点一下唤回
- 编码嗅探：BOM → UTF-8 → GBK

### 元信息
- **三级回退**：标签 → 文件名解析 → 联网补全
- 文件名解析用**全库词频投票**判断哪半边是艺人（支持「歌名-歌手」和「Artist-Title」两种风格）
- **手动编辑**：长按歌曲 → 编辑歌名/艺人/专辑/轨号/年份，直接写回文件标签
- **批量匹配**：全库扫描，补缺失的歌词和封面，带进度条可取消
- **按歌名查歌手**：多候选打分（时长匹配 + 曲库一致性 + 跨区上架），用户确认后写入

### 播放列表
- 新建/重命名/删除/多选加歌
- **「我喜欢」**内置列表（收藏键）
- 长按拖动重排

### 联网补全（需手动触发）
- 歌词：**LRCLIB**（开放库，无版权过滤）
- 封面：**iTunes** 五区商店（tw/hk/us/sg/jp）
- 繁简自动互转（2313 组差异字表，opencc 生成，支持繁体歌名查询）

---

## 快速开始

### 构建

```sh
# 首次准备项目内的轻量工具链（不安装 Android Studio）
sh scripts/setup-dev.sh

# 单元测试
sh tests/run.sh

# 构建（后缀可自定义）
sh build.sh p10
# 产出 out/DuoleMusic-p10.apk
```

约 45 秒（含 R8 裁剪）。构建链会自动做四项检查，见下。

### 安装

首次启动需要授予「所有文件访问权限」：
1. 点「去授权」→ 系统「所有文件访问权限」页
2. 找到「Duole Music」打开开关
3. 返回，自动开始扫描

> 为什么不用普通媒体权限：需要读取与歌曲同名的 `.lrc`，而媒体权限把 `.lrc` 当「非媒体文件」，读不到。

---

## 技术架构

### 不用 Gradle
| | Gradle + AGP | 本项目 |
|---|---|---|
| 下载体积 | 800 MB ~ 1.5 GB | **1.9 MB**（AAR） |
| 常驻内存 | 1~2 GB（daemon）| 无 |
| 单次构建 | 首次 3~10 分钟 | **45 秒** |

AAR 本质上就是 zip，展开后手动喂给 `javac` / `d8` / `aapt2` 完全可行。
详见 [BUILD-INFRA.md](BUILD-INFRA.md)。

### 构建流程

```
[1] extract-libs  AAR → work/jars/*.jar + work/res/*
[2] aapt2 compile app 资源
[3] aapt2 link    合并 app + 库资源，--extra-packages 生成各库 R.java
[4] R8            tree-shaking + 混淆（dex 1.84MB → 670KB）
[5] 打包 + zipalign + 签名
[6] 自检          产物完整性 / 依赖闭环 / 布局越界
```

### 代码结构

```
app/src/com/minis/music/
├── MainActivity.java        五 Tab 宿主 + 详情页 + 队列 + 迷你条
├── SettingsActivity.java    设置页（扫描目录/缓存/兼容模式）
├── data/                    纯数据层（大部分可 JVM 单测）
│   ├── Track / Album / Artist / Library
│   ├── MetaReader           标签读取 + 文件名解析
│   ├── NameResolver         歌名/艺人判定（4 个证据打分）
│   ├── Scanner / TrackIndex 递归扫描 + 差量缓存
│   ├── LrcParser            LRC 解析（含增强标签、编码嗅探）
│   ├── EmbeddedLyrics       内嵌歌词（FLAC/MP3/MP4 容器解析）
│   ├── TagWriter            写回标签（安全替换，不碰音频数据）
│   ├── Playlist / PlaylistStore
│   └── Prefs
├── play/
│   ├── Queue                队列逻辑（纯函数，可单测）
│   ├── HiResPlayer          MediaCodec → float PCM → AudioTrack
│   └── PlayerService        前台 Service + MediaSession
├── ui/                      15 个自定义 View（无 AndroidX 依赖的部分）
│   ├── CoverView            圆角封面（自绘）
│   ├── LyricsView           歌词（StaticLayout 预排 + 逐字裁剪）
│   ├── Scrubber             波形进度条（Choreographer 驱动抖动）
│   ├── NowPlayingView       全屏播放页
│   ├── SquareBox            正方形约束容器
│   ├── Press                按钮弹性反馈（SpringAnimation）
│   ├── FlyCover             共享元素转场
│   └── *Adapter
├── net/
│   ├── NetFetch             LRCLIB + iTunes
│   └── Chinese              繁简转换（2313 组，opencc 生成）
└── util/
    ├── CoverStore           封面缓存（ARGB_8888，按短边缩放）
    ├── Waveform             从音频抽能量包络
    ├── ColorPicker          封面主色提取（自实现 HSV）
    ├── Blur                 三遍盒式模糊
    ├── EdgeToEdge           状态栏/导航栏透明
    └── CrashLog             崩溃 + 普通日志（写 Music 目录）
```

**规模**：44 个 Java 文件 / 12240 行 / 11 个布局 / 21 个测试套件

---

## 测试

**458 项断言，全部可在 JVM 直接跑**（不需要模拟器）。

```sh
javac -nowarn -encoding UTF-8 -cp /opt/tools/android.jar -d /tmp/all \
      app/src/com/minis/music/data/*.java app/src/com/minis/music/play/Queue.java \
      app/src/com/minis/music/util/*.java app/src/com/minis/music/net/Chinese.java \
      app/src/com/minis/music/net/NetFetch.java test/ParseTest.java test/LibraryTest.java \
      test/LibraryEdgeTest.java test/QueueTest.java test/QueueMoveTest.java \
      test/ShuffleTest.java test/FavoriteTest.java test/CoverSizeTest.java \
      test/FeatureTest.java test/WaveformTest.java test/PlaylistTest.java \
      test/ColorTest.java test/LrcTest.java test/ChineseTest.java test/ArtistPickTest.java

for t in ParseTest LibraryTest QueueTest QueueMoveTest ShuffleTest FavoriteTest \
         CoverSizeTest FeatureTest WaveformTest PlaylistTest ColorTest LrcTest \
         ChineseTest ArtistPickTest; do
  java -cp /tmp/all:/opt/tools/android.jar $t
done
```

| 套件 | 项数 | 覆盖 |
|---|---|---|
| ParseTest | 35 | 文件名解析 |
| LibraryTest | 11 | 另一种命名风格 |
| LibraryEdgeTest | 8 | 库边界（自引用/null）|
| QueueTest | 36 | 队列/聚合/搜索 |
| QueueMoveTest | 27 | 拖动重排后的位置修正 |
| ShuffleTest | 20 | 随机的语义 |
| FavoriteTest | 29 | 收藏列表 |
| CoverSizeTest | 17 | 封面缩放（按短边）|
| FeatureTest | 27 | 逐字时间轴 + 列表重排 |
| WaveformTest | 9 | 包络归一化/平滑 |
| PlaylistTest | 30 | 播放列表增删 |
| ColorTest | 22 | 主色提取/模糊 |
| LrcTest | 46 | LRC 解析 |
| ChineseTest | 25 | 繁简转换 |
| ArtistPickTest | 40 | 按歌名找歌手打分 |

部分套件需要额外依赖，单独编译：`AudioFormatTest`(43)、`TagWriteTest`(9)、
`EmbTest`(16)、`LayoutTest`(31)、`LitProgressTest`(21)、`ScrollTest`(23)。

### 四个守门脚本

手动构建没法靠编译器兜底，所以加了静态检查：

```sh
python3 tools/checkviews.py      # 自定义 View 必须有 (Context, AttributeSet) 构造
python3 tools/checkgestures.py   # GestureDetector 必须无条件 return true
python3 tools/checkr.py .        # 库资源 ID 是否全部生成（防 NoSuchFieldError）
python3 tools/verifyapk.py out/DuoleMusic-p10.apk out/mapping.txt  # R8 有没有裁掉必需功能
```

`build.sh` 还会自动跑：
- **空壳 jar 检查**（Kotlin Multiplatform 版本只含元数据，没有任何 `.class`）
- **缺失依赖扫描**（`tools/missingdeps.py`，一次性列出所有运行时缺失的类）
- **布局越界检查**（`tools/renderlayout.py`，把布局渲染成线框图 + 检查越界）

---

## 音频说明

### 能拿到什么

- **24bit 精度**：走 float PCM 通路，不截断
- **源采样率**：Android 14+ 用 `AudioManager.setPreferredMixerAttributes()`
  申请源采样率 + `MIXER_BEHAVIOR_BIT_PERFECT`
- **播放页会显示实际输出**，不是源文件标称值

播放页歌名下面那行小字：
```
位完美 · 192kHz/24bit · USB DAC      ← 申请成功
192kHz/24bit → 96kHz / 16bit（解码器限制）  ← 被降规
```

### 拿不到什么

- **真 bit-perfect 需要 USB 独占**，Android 不给第三方 App
- **蓝牙链路上没有任何意义**——耳机侧必然重新有损编码
- 部分机型的系统 FLAC 解码器本身会降采样（界面会标注「解码器限制」）

### 兼容模式

设置页有开关，强制走 `MediaPlayer`（音质降规但绝对兼容）。
用于排查「某个文件不出声」这类问题。

---

## 已知限制

1. **队列和播放列表不能跨列表移动**（各自内部可以拖动重排）
2. **逐字歌词依赖 Enhanced LRC**，大部分 `.lrc` 文件没有这个数据，会退回线性插值
3. **联网只能补「当前一首」或「全库缺的」**，不能指定某几首
4. **封面源图上限 800px**，再大也拉不回来了
5. **写标签只支持 FLAC / MP3**，M4A、OGG、WAV 会明确拒绝
6. **不支持 CUE 分轨**、不支持 DSF/DFF（SACD）

---

## 文档

| 文件 | 内容 |
|---|---|
| [HANDOFF.md](HANDOFF.md) | **开工必读**：构建、测试、代码地图、40+ 条踩坑记录 |
| [BUILD-INFRA.md](BUILD-INFRA.md) | 不用 Gradle 怎么建 APK，三个致命坑 |
| [PLAN.md](PLAN.md) | 最初的设计方案 |
| [P0](P0-NOTES.md) ~ [P8](P8-NOTES.md)-NOTES.md | 各阶段交付说明 |
| [PLAYBACK-FIX.md](PLAYBACK-FIX.md) | 「乱唱」「拖动卡顿」两个音频问题的完整分析 |
| [TODO.md](TODO.md) | 待办 |

---

## 版本

当前 **0.11.1-p10**（versionCode 45）

构建产物：`out/DuoleMusic-p10.apk`（468 KB，dex 670 KB）

### 开发历程

从零到能用走了 45 个版本，几个转折点：

- **P0~P4**：基础框架 → 五 Tab → 全屏播放页 → 歌词
- **P5**：播放列表 + 高解析音频管线 + 联网补全
- **P6**：修「写标签可能丢文件」等 4 个真 bug
- **P7**：按歌名查歌手（多候选打分）
- **P8**：RecyclerView + SpringAnimation + 共享元素转场
- **0.9**：改名 Duole Music + 新图标
- **0.10**：UI 自动验证 + 逐字歌词 + 列表重排
- **0.11**：波形进度条 + 全屏页配色修复
