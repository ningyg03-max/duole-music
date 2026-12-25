# P3 交付说明（0.3.2-p3）

本次一起做了三件事：**封面**、**歌词**、**歌词交互**。因为你说看不到效果，这三个缺一不可。

## 一、封面（9/9 命中）

你的 flac **完全没有内嵌封面**（检查过 PICTURE 块，全部为空），所以之前列表和播放页都是灰底音符。

已经给每首歌配好同名 `.jpg`（800×800，旁挂文件，**没有改动音频**）：

| 歌曲 | 封面来源 |
|---|---|
| 你瞒我瞒 | 陳柏宇 - 你瞞我瞞 |
| 吴哥窟 | 吳雨霏 - 吳哥窟 |
| 喜帖街 | 謝安琪 - 囍帖街 |
| 够钟 | 周柏豪 - 夠鐘 |
| 安和桥 | 宋冬野 - 安和橋 |
| 富士山下 | 陳奕迅 - 富士山下 |
| 晴天 | 周杰倫 - 晴天 |
| 红玫瑰 | 陳奕迅 - 紅玫瑰 |
| 郭源潮 | 宋冬野 - 郭源潮 |

全部来自 **iTunes 台湾区**。App 支持的封面优先级：
同名图 → 目录 `cover/folder/album/front.jpg` → 内嵌标签。

工具：`workspace/lyrics/fetch_cover.py`

### 封面匹配踩的坑

1. **iTunes 美国区搜不到周杰伦**，要查亚洲区（tw/hk/sg/jp）。加了多区轮询。
2. **台/港区曲名是繁体**（紅玫瑰 / 吳哥窟 / 囍帖街），国内文件名是简体。
   bigram 相似度会低到匹配不上。用 opencc 把两边都归一成简体再比。
   另外 `囍`→`喜` 这种异体字 opencc 不处理，做了张手写映射表。
3. `够钟.flac` 没有艺人标签，第一次被错配成 iTunes 上的翻唱「bo一霖 - 够钟」。
   修法：从**同名 .lrc 的 `[ar:]` 标签**补艺人（那是之前配歌词时写进去的，是对的）。

## 二、歌词（10/10 可解析）

`data/LrcParser.java`，支持：
- `[mm:ss]` / `[mm:ss.xx]` / `[mm:ss.xxx]` / `[mm:ss:xx]`
- 一行多时间标签 `[00:10][01:20]副歌` → 克隆成多行
- `[offset:+500]` 全局偏移
- 元信息 `[ti:][ar:][al:][by:]`
- **编码嗅探**：BOM → 严格 UTF-8 试解码 → GBK 兜底

用你真实的 10 个 lrc 文件验证：全部正常，行数 25~46，时长与音频对得上。

## 三、歌词界面

**点封面切换歌词**（和 Apple Music 一致），交叉淡入淡出。

- 当前行 21sp 白色粗体，上下行 17sp，再远 16sp，透明度 62% / 40% / 24% 递减
- 当前行固定在控件 **40%** 高度，整块用 300ms ease-out 平滑滚动
- **逐字高亮**：按 `(当前时间 - 行起点) / (行终点 - 行起点)` 推进，用 `clipRect` 裁出已唱部分
  重绘成亮色。本地 LRC 只有行级时间轴，这是线性插值近似
- **点任意行跳转**到该行
- 空行显示 `·` 占位，间奏时有节奏感
- 切到歌词模式时背景渐变自动加深（否则文字看不清）

## 四、测试：150 项断言全绿

| 套件 | 项数 | 覆盖 |
|---|---|---|
| ParseTest | 35 | 文件名解析 |
| LibraryTest | 11 | 另一种命名风格 |
| QueueTest | 36 | 队列/聚合/搜索 |
| ColorTest | 22 | 主色提取/模糊 |
| **LrcTest** | **46** | **LRC 解析（新增）** |

## 五、测试抓到的两个真 bug

**1. 小数位换算错。**
`[00:02.5]` 我按"不足 3 位就 ×10"处理，算出 2050ms——实际应该是 2500ms（1 位是十分之一秒）。
现在按位数分别 ×100 / ×10 / ×1。

**2. offset 方向反了。**
`[offset:+500]` 的语义是"歌词整体**提前** 500ms"，所以这一行该在播放到
`行时间 - 500` 时就显示，比较时应该用 `ms + offset`。我写成了 `ms - offset`，
歌词会整体晚半秒。

两个都是那种"能跑、不报错、只有对着真实歌词一句句看才会发现"的错。

## 修复记录（0.3.3）

**点封面不切换歌词。** 原因：`OnTouchListener` 里直接 `return gd.onTouchEvent(e)`。
`GestureDetector.onTouchEvent` 在 `ACTION_DOWN` 时返回 false（`onDown` 默认返回 false），
View 收不到后续事件，**单击 / 双击 / 左右滑全部失效**，且不报错。

修法：无条件 `return true;`，并给封面 `setClickable(true)`。

另外补了两点可用性：
- 没有歌词时点封面会弹提示「这首歌没有歌词」，不再是毫无反应
- 歌词模式下**双击**返回封面（单击要留给"跳转到该行"）

守门脚本 `tools/checkgestures.py`，已反向验证能真正抓出这个错误。

## 六、已知限制

1. 逐字是插值近似，不是真·逐字（Enhanced LRC 的 `<00:10.5>字` 还没支持）
2. 歌词只读同名 `.lrc`，内嵌标签（USLT/LYRICS/©lyr）还没解析
3. 没有歌词时不联网补
4. 音频仍被系统降到 16bit/48kHz（TODO T1）

## 七、构建 / 测试

```sh
sh build.sh p2

javac -nowarn -encoding UTF-8 -cp /opt/tools/android.jar -d /tmp/mt \
      app/src/com/minis/music/data/*.java app/src/com/minis/music/play/Queue.java \
      app/src/com/minis/music/util/ColorPicker.java app/src/com/minis/music/util/Blur.java \
      test/*.java
for t in ParseTest LibraryTest QueueTest ColorTest LrcTest; do
  java -cp /tmp/mt:/opt/tools/android.jar $t
done

python3 tools/checkviews.py     # 自定义 View 构造函数守门
```
