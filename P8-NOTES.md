# P8 交付说明（0.8-p8）

三件事：**RecyclerView 重写列表**、**SpringAnimation 交互**、**共享元素转场**。

## 产物

`out/LocalMusic-p8.apk` — 467,475 字节，versionCode 22

---

## 一、RecyclerView 重写歌曲列表 + 队列

### 换掉了什么

歌曲列表和播放队列从 `ListView` 换成 `RecyclerView`。

**直接收益**：

| | ListView | RecyclerView |
|---|---|---|
| 复用 | 手写 `convertView` 判断 | ViewHolder 模式自带 |
| 数据更新 | `notifyDataSetChanged()` 整个重绘 | **DiffUtil 增量更新**，只改变化的行 |
| 滚动 | 无预取 | 预取 + 复用池 |
| 拖动排序 | 要自己写 | `ItemTouchHelper` 直接挂 |

**切歌不再整体闪烁**：`setPlaying()` 只 `notifyItemChanged(i, "playing")` 通知两行（旧的正在播的和新的），
带 payload 的更新走轻量分支，不重新加载封面。

### 队列支持拖动重排

长按队列项可以上下拖动改变顺序（`ItemTouchHelper`）。

`Queue.moveItem()` 里最麻烦的是**当前播放位置怎么跟着变**：

```java
if (pos == from) pos = to;                    // 拖的是当前曲目
else if (from < pos && to >= pos) pos--;      // 从前面拖到后面
else if (from > pos && to <= pos) pos++;      // 从后面拖到前面
```

算错的话，界面上拖动一下「下一首」就跳错歌。写了 `QueueMoveTest` 27 项锁住这个逻辑。

---

## 二、SpringAnimation 交互

### iOS 的手感来自弹簧物理，不是固定时长缓动

用 `androidx.dynamicanimation` 替代 `ValueAnimator`：

**1. 按钮按下反馈**（`ui/Press.java`）
- 按下缩到 **0.94**，松手弹回
- 阻尼比 **0.45**（< 1 会轻微过冲）、刚度 **900**
- 快速点一下 → 很快回弹；按住不放 → 停在缩小状态

**2. 下拉收起带冲量**（`NowPlayingView.animateBack`）
- 记录手指移动速度（平滑处理，避免抖动）
- 起始速度传给弹簧 → **甩得快会继续走**，慢慢拖是「弹回去」
- 判定逻辑改了：
  ```java
  boolean flung = velocityY > 1200f;   // 甩
  boolean far = dist > 高 × 0.22f;      // 拖得远
  boolean near = dist > 高 × 0.12f;     // 拖得近
  animateBack(flung ? near : far, velocityY);
  ```
  甩一下只需要拖过 12% 就关闭，慢慢拖还是要过 22%。

---

## 三、共享元素转场

**封面从迷你条「长」到全屏**（`ui/FlyCover.java`）。

迷你条和 Now Playing 在同一个 Activity 的同一层布局里，不是两个 Activity，
所以不能用 Activity 转场。做法是手动造一个「飞行封面」：

1. 记下起点（迷你条封面在屏幕上的位置和尺寸）
2. 记下终点（Now Playing 封面的位置和尺寸）
3. 造一个临时 `CoverView` 盖在最上层，从起点动画到终点
4. 动画结束移除它，让真实封面显示

展开：小图 → 大图 + 背景/文字分层次淡入（背景先，内容后延迟 80ms）
收起：其它内容先淡出，只留封面往回缩

位置和缩放都用弹簧（阻尼 0.92、刚度 420）—— 有一点点减速的「稳」，不要过冲
（过冲在大尺寸元素上会显得廉价）。

---

## 四、踩的坑

### 1. `annotation-1.7.1.jar` 里没有 class 文件

`androidx.annotation:annotation:1.7.1` 是 **Kotlin Multiplatform** 版本，
jar 里只有 `META-INF/kotlin-project-structure-metadata.json` 和 `.knm` 文件，
**一个 `.class` 都没有**。所以 `androidx.annotation.NonNull` 找不到。

换成 **1.3.0**（纯 Java，66 个 class）解决。

### 2. DiffUtil 里的三元优先级

```java
// 错：&& 优先级高于 ?:，整行会被解析成 (前面全部条件) ? b.artPath==null : ...
return eq(a.title,b.title) && eq(a.artist,b.artist) && a.artPath == null
        ? b.artPath == null : a.artPath.equals(b.artPath);
```
改成 `eq(a.artPath, b.artPath)`（用已有的 null 安全比较）。

### 3. `CollapsingHeader` 只吃 `AbsListView`

RecyclerView 的滚动监听接口和 ListView 完全不同，加了重载：

```java
public static void attach(AbsListView ...)        // ListView 版
public static void attach(RecyclerView ...)      // RecyclerView 版
```

---

## 五、测试：395 + 27 = 422 项

新增 `QueueMoveTest` 27 项：
- 拖非当前曲目 / 拖当前曲目 / 从后往前 / 相邻交换
- 负下标、越界不变更
- 空队列不崩
- **重排后「下一首」走向正确**（这是真正会出 bug 的地方）
- 多次连续重排

三个守门脚本全过：`checkviews` / `checkgestures` / `checkr`（4 个包资源全覆盖）。

---

## 六、需要你确认

1. **歌曲列表滑动是否比之前顺**（这是 RecyclerView 最直接的收益）
2. **长按队列项能否拖动**（拖动时"下一首"还对不对）
3. **点迷你条 → 封面有没有从底部「长」上去**
4. **按下播放键有没有弹性反馈**（应该能感觉到轻微回弹）
5. **下拉收起，甩一下 vs 慢慢拖** —— 两种操作应该都能关闭，但门槛不同

第 5 点我特意做了区分，你实际试一下这个手感对不对。


---

# 0.8.1 紧急修复：`collection-1.4.0.jar` 是空壳

用户装 0.8 后**打不开**。崩溃日志（`_musicapp_crash.txt` 自动写下来的）：

```
NoClassDefFoundError: Failed resolution of: Landroidx/collection/SimpleArrayMap;
  at androidx.recyclerview.widget.ViewInfoStore.<init>
  at androidx.recyclerview.widget.RecyclerView.<init>
```

## 根因：又是一个 Kotlin Multiplatform 空壳 jar

`androidx.collection:collection:1.4.0.jar` 里**一个 `.class` 都没有**，
全是 `META-INF/kotlin-project-structure-metadata.json` 和 `.knm` 元数据。

这和之前 `annotation:1.7.1` 是同一个坑（见 0.8 的踩坑记录），
只是我当时只换了 annotation，没检查 collection。

后果：R8 拿到的 collection.jar 里没有 SimpleArrayMap，
`RecyclerView` 构造时 `new ViewInfoStore()` 就直接 `NoClassDefFoundError`。

**编译期完全看不出来** —— 我们自己的代码没直接引用 SimpleArrayMap，
javac 不会报错；R8 也不会报错。

## 修法

- `collection` 换成 **1.1.0**（纯 Java，17 个 class，含 SimpleArrayMap / LongSparseArray）
- 验证了 `recyclerview 1.3.2` 需要的类都在：`SimpleArrayMap`、`LongSparseArray` ✓

## 加了两道防线

### 1. 构建期检查空壳 jar

`build.sh` 第 1 步之后会扫 `work/jars/` 下每个 jar 的 class 数，
有 0 class 的直接中止并提示"多是 Kotlin Multiplatform 版本，请换纯 Java 版"。

### 2. 产物验证改用 R8 mapping.txt

原来的 `verifyapk.py` 用「类全名在不在字节流里」判断，
**混淆后必然误报**（`SimpleArrayMap` 被改成 `t5`）。

现在读 `--pg-map-output` 生成的 `mapping.txt`：
```
androidx.collection.SimpleArrayMap -> t5:
```
把原名解析成混淆名再查 dex。

顺带修了检查器自己的一个 bug：**mapping 里的类名用点号，dex 描述符用斜杠**，
我没做转换导致所有库类都报缺失。

## 关于 Press / FlyCover 被"删掉"

R8 会把**纯静态工具类**内联进调用方然后删掉类本身。这是正常优化，
不是功能丢失。验证方式改为看 `SpringAnimation`（`→ Lu5`）是否还在。

## 第二轮：还缺 poolingcontainer（以及另外 6 个）

修完 collection 之后还是崩：

```
NoClassDefFoundError: androidx.customview.poolingcontainer.PoolingContainer
  at androidx.recyclerview.widget.RecyclerView.<init>
```

**这次不再一个一个试了。** 写了 `tools/missingdeps.py`：
解析 dex 的 `type_ids` 表（所有被引用到的类型），减去 `class_defs`（实际定义的类），
一次列出**全部**缺失：

```
★ 缺失 8 个 androidx 类：
  [androidx.annotation]  1 个  DeprecatedSinceApi
  [androidx.arch]        2 个  ArchTaskExecutor / FastSafeIterableMap
  [androidx.customview]  1 个  PoolingContainer
  [androidx.lifecycle]   4 个  Lifecycle / Lifecycle$Event / Lifecycle$State / LifecycleOwner
```

这比"装上去崩、看日志、再补一个"快得多。

### 但最终的解法是换版本

补这些依赖意味着要拉 `kotlin-stdlib`（**1.67MB、949 个类**）——
因为 `recyclerview 1.3.2` 和 `poolingcontainer` 都是 Kotlin 写的。

**换成 `recyclerview 1.2.1`（纯 Java）**：
- 202 个 class，**零外部依赖**
- 不引用 `kotlin/*`、不引用 `poolingcontainer`、不引用 `ViewKt`
- 功能一样（RecyclerView / ItemTouchHelper / DiffUtil 全都在）

一个版本号换来省掉整个 Kotlin 运行时。

### 最后一颗：`DeprecatedSinceApi`

只剩它了。查引用者发现只有 `androidx.core` 的
`NotificationCompatSideChannelService`（Wear OS 专用）用到，我们完全不用。

没必要为它拉 `annotation-experimental`，直接在源码里放一个空注解 stub
（`app/src/androidx/annotation/DeprecatedSinceApi.java`）—— 注解是纯元数据，
运行时零行为。

最终：**✓ 没有缺失的 androidx 类**

## 教训（HANDOFF §5.bd）

**引第三方 jar 之后要立刻检查里面有没有 class，也要检查依赖闭包有没有漏。**

### 第三道防线：missingdeps.py

手动管依赖时，漏库是必然会发生的（一次只崩一个，修好 A 又缺 B）。
`tools/missingdeps.py` 一次列出全部：

```sh
python3 tools/missingdeps.py out/LocalMusic-p8.apk
# ★ 缺失 N 个 androidx 类（按包归组列出）
```

已接入 `build.sh`，每次构建自动跑。

### 版本选择比补依赖更省事

`recyclerview 1.3.2`（Kotlin）需要 `poolingcontainer` + `kotlin-stdlib`（1.67MB）。
`recyclerview 1.2.1`（纯 Java）零依赖，功能一样。
**遇到"补一个又缺一个"时，先回头看有没有纯 Java 的老版本可用。**
Maven 上同一个坐标可能同时存在"纯 JVM"和"Kotlin Multiplatform"两种产物，
后者只含 klib 元数据。AGP 会处理这个（按 variant 选），手写脚本不会。
