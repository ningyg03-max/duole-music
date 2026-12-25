# P2 交付说明（0.3-p2）

## 产物

`out/LocalMusic-p2.apk` — 79,196 字节，versionCode 4

## 这一版新增：全屏 Now Playing

点底部迷你条（或封面、或歌名）打开。

### 背景
封面放大 → 三遍盒式模糊（`Blur.java`）→ 叠一层从**封面主色**到底色的垂直渐变。

主色是自己算的（`ColorPicker.java`），没有引入 Palette：
缩到 48×48 → 按 4bit/通道 分 4096 个桶 → 用「饱和度×0.78 + 亮度×0.22」加权 → 取权重最高的桶求平均 → 调色。

所以每首歌的底色都不一样：红色的封面出来是暗红，蓝色出来是深蓝。

### 封面卡片
- **正方形**（不管屏幕多高都保持 1:1，Apple Music 的封面不会拉长）
- 12dp 圆角 + 18dp 投影（`ViewOutlineProvider` 让阴影跟着圆角走，不是方角阴影）
- **双击** → 播放/暂停
- **左右滑（fling）** → 上一首 / 下一首

### 进度条
自己画的 `Scrubber`，不用 SeekBar（系统样式改不动）：
- 常态 2dp 细线
- 按下变粗到 7dp，出现圆形滑块，140ms 缓动
- 拖动时左侧显示当前位置、右侧显示剩余，实时更新
- 松手才真正 seek

### 进度刷新的坑
不能每帧直接读 `MediaPlayer.getCurrentPosition()`——某些机型只按秒跳，进度会一顿一顿。
做法是「上次已知位置 + 系统时钟外推」，每 120ms 刷新一次，当外推值与真实值差超过 400ms
（seek / 切歌 / 卡顿后）才用真实值校正。

### 手势
- **下拉收起**：跟手位移 + 缩放（最多缩到 82%），超过屏高 22% 松手即关闭，否则弹回
- 左上 `﹀` 也可关闭

### 控制
上一首 / 播放暂停 / 下一首 / 随机 / 循环，当前模式用强调色标出。

## 修复记录（0.3.1）

**0.3 版本一启动就闪退。** 原因：`NowPlayingView` 与 `Scrubber` 只提供了
`(Context)` 构造函数，但它们要出现在 XML 布局里。`LayoutInflater` 只认
`(Context, AttributeSet)`，找不到就抛 `InstantiationException`。

编译、打包、签名、资源校验全部通过——这类问题只有真机能发现。已补上构造函数，
并加了守门脚本 `tools/checkviews.py` 防止再犯。

同时加了 `util/CrashLog`：未捕获异常写入 `/storage/emulated/0/Music/_musicapp_crash.txt`，
没有 adb 也能定位真机崩溃。

## 已验证

- 构建、签名、清单
- 资源交叉校验：76 个 R.id、5 个 layout 全部存在；布局里引用的 3 个自定义 View 类都有文件
- 逻辑测试 **104 项断言全绿**：
  - `ColorTest` 22 项（新增）— 主色提取与模糊算法
  - `QueueTest` 36 项 — 队列/聚合/搜索
  - `ParseTest` 35 项 — 文件名解析
  - `LibraryTest` 11 项 — 另一种命名风格

## 测试里抓到的真 bug

**灰阶封面被"造"出红色调。**
调色逻辑原来无条件把饱和度拉到最低 0.30，但灰色本身 h=0（红），
于是纯灰封面算出 `#805A5A`——一个偏红的棕色。黑白封面的专辑全中招。
修法：饱和度低于 0.12 时判定为中性色，保持中性只调明度。
现在纯灰返回 `#808080`，测试断言检查三通道差 ≤12。

第二处：`android.graphics.Color` 的 `RGBToHSV/red/green/blue` 在 `android.jar` 里
也是 **stub**，主机构建里调用直接抛 `RuntimeException: Stub!`。
所以 `ColorPicker` 改成自己实现 HSV 转换（纯位运算），顺带省掉每像素 `new float[3]` 的分配。

## 无法在沙箱验证（需真机）

1. 模糊背景的观感——72px 图上 3 遍盒式模糊放大后够不够"化"，可能要调
2. 主色渐变的实际效果——不同封面的色彩分布差异很大
3. 下拉收起 / 封面 fling 的手感
4. 正方形封面在小屏幕上会不会挤压歌名区域

## 已知限制

1. 播放进度每 120ms 刷新，最快也就 8fps 的进度条移动（实际因为外推是平滑的）
2. `more`（⋯）按钮是占位，还没菜单
3. 切换歌曲时没有转场动画（Apple Music 有封面推走的效果）
4. 关掉随机时按文件路径重排，不是恢复标题排序
5. 音频仍被系统降到 16bit/48kHz（TODO T1）
6. 歌词还没做（P3）

## 构建 / 测试

```sh
sh build.sh p2

javac -nowarn -encoding UTF-8 -cp /opt/tools/android.jar -d /tmp/mt \
      app/src/com/minis/music/data/*.java app/src/com/minis/music/play/Queue.java \
      app/src/com/minis/music/util/ColorPicker.java app/src/com/minis/music/util/Blur.java \
      test/*.java
for t in ParseTest LibraryTest QueueTest ColorTest; do
  java -cp /tmp/mt:/opt/tools/android.jar $t
done
```
