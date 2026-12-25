# P1 交付说明（0.2-p1）

## 产物

`out/LocalMusic-p1.apk` — 62,736 字节，包名 `com.minis.music`，versionCode 2

## 跟随系统深浅色（0.2.1 追加）

UI 不再是写死深色，改成跟随系统：

| 元素 | 浅色 | 深色 |
|---|---|---|
| 背景 | `#FFFFFF` | `#0B0B0F` |
| 卡片/输入框 | `#F2F2F7` | `#1C1C1E` |
| 主文字 | `#000000` | `#F2F2F7` |
| 次要文字 | `#8E8E8E` | `#99EBEBF5` |
| 弱文字 | `#C0C0C5` | `#4DEBEBF5` |
| 强调色 | `#FA2D48` | `#FA2D48` |

实现方式：`res/values/`（浅色）+ `res/values-night/`（深色）两套，
两边 key 一一对应；主题 parent 也分两套（`Theme.Material.Light` / `Theme.Material`），
状态栏与导航栏图标亮暗同步（`windowLightStatusBar` / `windowLightNavigationBar`）。

同时清掉了 3 处代码里硬编码的颜色（封面占位底色、封面音符、通知栏着色）。

**注意**：manifest 里移除了 `configChanges` 的 `uiMode`，让系统在切换深浅色时重建
Activity —— 否则资源不会重新解析，界面会保持旧配色。重建后索引缓存命中，扫描秒回。

## 这一版新增

### 五 Tab 骨架
`资料库 / 歌曲 / 专辑 / 艺人 / 搜索`，底部 Tab 栏，选中项变红。
没有 ViewPager（无 AndroidX），用「页面叠起来 + 切可见性」，切换零延迟。

### 资料库页
- 34sp 大标题
- 四宫格：艺人 / 专辑 / 歌曲 / 随机播放全部（各自带数量）
- 「最近添加」横滑大图卡片（按文件 mtime 倒序，取 10 张）

### 歌曲页
- 大标题随滚动收缩（34sp→缩小 + 小标题淡入），Apple Music 那个动效
- 列表：圆角封面 + 歌名 +「艺人 · 专辑」+ 时长，当前曲目标红

### 专辑页
- 2 列封面网格，按专辑名排序
- 点击进详情：居中大封面 + 专辑名/艺人/「N 首 · M 分钟」+ 播放 / 随机播放 + 曲目列表（按轨号排）

### 艺人页
- 艺人列表（头像 + 「N 首歌 · M 张专辑」），点击进详情：全部曲目 + 播放/随机

### 搜索页
- 即时搜索，三路合并（歌名 / 艺人 / 专辑）并按匹配强度排序
- 精确匹配 > 前缀 > 包含；艺人命中权重低于歌名命中

### 后台播放
- **前台 Service + MediaSession**：切后台不断，通知栏媒体控件（封面/标题/上一首/播放/下一首）
- **锁屏控制** + 蓝牙/车机控制 + 耳机线控（走 MediaSession.Callback）
- 拔耳机自动暂停（`ACTION_AUDIO_BECOMING_NOISY`）
- 音频焦点：来电/别的 App 抢音频自动暂停，恢复后回补
- 点击通知回到 App

### 播放队列
- 顺序 / 单曲循环 / 全部循环 / 随机（`Queue.java`，纯逻辑可测）
- 随机播放时当前曲目位置不变，不丢歌不重复
- 「上一首」：播过 3 秒以上先回本曲开头（和 Apple Music 一致）

## 操作提示（P1 还没有全屏播放页）

| 想做什么 | 怎么做 |
|---|---|
| 播放/暂停 | 底部迷你条右侧 |
| 上一首 / 下一首 | 迷你条左侧两个按钮 |
| **切换循环模式** | **长按迷你条**（关闭 / 全部 / 单曲，会弹提示） |
| 进来详情页 | 资料库卡片、专辑网格、艺人列表 |
| 从详情返回 | 左上的「‹ xxx」或系统返回键 |

全屏 Now Playing（模糊背景、大封面、进度条拖动、手势、歌词）是 **P2**，这一版点迷你条只会弹提示。

## 已验证

- 构建、签名、对齐、清单（service + foregroundServiceType=mediaPlayback + 8 个权限）
- 资源引用交叉校验：58 个 R.id、4 个 layout、6 个 drawable、4 个 color 全部存在
- 逻辑测试 **82 项断言全绿**：
  - `QueueTest` 36 项 — 顺序/循环/随机/空队列/专辑艺人聚合/最近添加/搜索
  - `ParseTest` 35 项 — 真实 11 个文件名的歌名艺人判定
  - `LibraryTest` 11 项 — 「歌手 - 歌名」风格曲库

## 无法在沙箱验证（需真机）

- 五 Tab 切换、大标题收缩动画的手感
- 通知栏媒体控件在 Samsung Android 16 上的样式（One UI 会重绘通知）
- 锁屏控制、蓝牙按键
- 前台 Service 长时间驻留会不会被 Samsung 省电策略杀掉

## 已知限制

1. 没有全屏播放页（P2）
2. 没有歌词（P3）
3. 没有播放队列页（可以看列表，但不能拖动重排）
4. 专辑网格封面尺寸按屏幕宽度算，横竖屏切换后需要重进页面
5. 关掉随机时按文件路径重排顺序，不是恢复成按标题排
6. A-Z 快速索引条（计划里提到）这一版没做，等歌曲数量上千再加
7. 音频规格仍被系统降到 16bit/48kHz（见 TODO T1）

## 构建

```sh
cd /var/minis/workspace/musicapp && sh build.sh p1
```

## 测试

```sh
javac -nowarn -encoding UTF-8 -cp /opt/tools/android.jar -d /tmp/mt \
      app/src/com/minis/music/data/*.java app/src/com/minis/music/play/Queue.java test/*.java
java -cp /tmp/mt:/opt/tools/android.jar QueueTest
java -cp /tmp/mt:/opt/tools/android.jar ParseTest
java -cp /tmp/mt:/opt/tools/android.jar LibraryTest
```
