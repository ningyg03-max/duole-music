# AndroidX 无 Gradle 构建方案

> 结论先说：**不用装 Gradle 也能用 AndroidX，已经实测跑通。**
> 但真正要做到「Apple Music 那种质感」，瓶颈不在技术栈，在设计和交互细节。

---

## 一、实测结论

在沙箱里完整跑了一遍：下载 AndroidX → 编译 → 出 APK → 签名 → 运行所需的类全部在位。

| 环节 | 结果 |
|---|---|
| 从 maven.google.com 下载 AAR | ✅（**必须用 `--http1.1`**，HTTP/2 会 SSL 中断）|
| 解出 `classes.jar` + `res/` | ✅ |
| 多个 AAR 的资源合并链接 | ✅ `aapt2 link --auto-add-overlay` |
| 库的 R 类生成 | ✅ `aapt2 link --extra-packages`（**冒号分隔**）|
| javac 编译业务代码 | ✅ classpath 指向解出的 jar |
| d8 / R8 出 dex | ✅ |
| 打包 + 对齐 + 签名 | ✅ |
| RecyclerView 实际可用 | ✅ 单独做了测试 APK 验证 |

**结论：Gradle 不是必需品，它只是「自动做这一堆事」的封装。这些事手写脚本也能做。**

---

## 二、为什么不装 Gradle

| | Gradle + AGP | 现在的脚本 |
|---|---|---|
| 下载体积 | AGP + Kotlin + 依赖 ≈ **800MB~1.5GB** | 已下的 AAR 共 **1.8MB** |
| 常驻内存 | daemon 常态 **1~2GB** | 无 |
| 单次构建 | 首次 3~10 分钟，之后 30s~2min | **46 秒**（含 R8）|
| 沙箱风险 | PRoot 内存有限（本机 15GB 但常只剩 1~4GB 可用），daemon 容易被 OOM 打断 | 一次性进程，用完就退 |
| 中断恢复 | daemon 状态可能损坏，要 `rm -rf ~/.gradle` | 重跑即可 |

沙箱里内存是硬约束 —— 之前已经有几次构建因为内存被 kill（`signal 9`）。
Gradle daemon 会让这变成常态。

---

## 三、已经装好的库（1.8MB）

```
libs/
├── recyclerview.aar            409KB   RecyclerView + ItemTouchHelper（列表、拖动排序、滑动删除）
├── core.aar                    1.2MB   Core：WindowInsets / NotificationCompat / ViewCompat
├── coordinatorlayout.aar        43KB   CoordinatorLayout + Behavior（吸顶、可拖动面板）
├── customview.aar               32KB   DrawerLayout / ViewDragHelper
├── lifecycle.aar                21KB   Lifecycle（生命周期感知，避免内存泄漏）
├── palette.aar                  22KB   Palette（从封面取主色 —— 现在是自己算的，可换）
├── dynamicanimation.aar         32KB   SpringAnimation（iOS 那种带弹性的动画）
└── packages.txt                        R 类生成所需的包名列表
```

### 关键组件能解决什么

| 组件 | 对应 Apple Music 的哪个细节 |
|---|---|
| **RecyclerView + ItemTouchHelper** | 歌曲列表（现在用 ListView，滚动性能和复用差一档）；**拖动重排**（播放队列、播放列表一直缺这个） |
| **SpringAnimation** | 下拉收起的弹性回弹、按钮按下的缩放反馈 —— 这是「像不像 iOS」的关键 |
| **CoordinatorLayout + Behavior** | Now Playing 的下拉面板、吸顶头部 |
| **Palette** | 从封面自动取色（我现在手写了一套，Palette 更准） |
| **Core WindowInsets** | 正确的 edge-to-edge 内边距（现在用手算 `status_bar_height`，刘海屏/折叠屏会错） |

---

## 四、构建流程（build.sh 已集成）

```
[1/7] 展开 AndroidX 库      extract-libs.sh → work/jars + work/res
[2/7] aapt2 compile (app)   编译业务资源
[3/7] aapt2 link            合并 app + 各库资源，生成自己的 R + 符号表
                            --extra-packages 同时为每个库生成 R.java
[4/7] 库 R 类               aapt2 已生成（含 styleable 数组）
[5/7] javac                 -bootclasspath android.jar -cp 所有库 jar
[6/7] R8                    tree-shaking + 混淆，dex 从 1.8MB → 680KB
[7/7] 打包 + 对齐 + 签名    + 产物自检
```

### 四个必须知道的坑（都已踩过）

**1. `--http1.1` 是必须的**
```
curl: (56) OpenSSL SSL_read: unexpected eof while reading
```
`dl.google.com` 走 HTTP/2 会断，加 `--http1.1` 就好。

**2. AAR 里没有 R 类**
`classes.jar` 是预编译的，引用 `androidx.recyclerview.R$attr.foo`。
不生成 R 类的话：**编译期不报错**（库已编好），运行时 `NoSuchFieldError`。

必须用 `aapt2 link --extra-packages` 让 aapt2 按最终资源 ID 生成 ——
自己从符号表造会**漏掉 styleable**（它是 `int[]` 不是 `int`，这一种最隐蔽）。

语法注意：`--extra-packages` 用**冒号**分隔，不是逗号。

**3. 引第三方 jar 先查里面有没有 `.class`**

Maven 上同一个坐标可能同时存在「纯 JVM」和「Kotlin Multiplatform」两种产物，
后者 jar 里只有 `.knm` 元数据，**一个 class 都没有**。

| 坐标 | 坑 |
|---|---|
| `androidx.annotation:annotation:1.7.1` | 空壳 → javac 报 `NonNull` 找不到（编译期能发现）|
| `androidx.collection:collection:1.4.0` | 空壳 → **编译期完全正常**，运行时 `RecyclerView` 构造 `NoClassDefFoundError: SimpleArrayMap` |

AGP 会按 variant 自动选对的那个，手写脚本不会。

**已知可用版本**：`annotation:1.3.0`、`collection:1.1.0`。
`build.sh` 里已加守门：扫 `work/jars/` 每个 jar 的 class 数，有 0 直接中止。

**4. R8 的 keep 规则没人帮你写**
Gradle + AGP 会合并所有库自带的 `proguard.txt`。手写脚本得自己来。
已经踩过一次：只 keep `RecyclerView` 会把它依赖的
`LinearLayoutManager` 当成"不可达"裁掉 → 运行时崩。

现在的 `proguard-rules.txt` 保整个 `androidx.recyclerview.widget.**`。

---

## 五、两个自检脚本（重要）

手动构建最大的风险是「编译过了、签名过了、装上去崩」。所以加了两个守门的：

### `tools/checkr.py` —— 资源 ID 完整性

扫库的 `classes.jar` 常量池，把所有 `R$xxx.field` 引用抠出来，
跟生成的 `R.java` 对账。**0.2 秒跑完**（早期用 javap 逐个反汇编会超时）。

```
✓ androidx.core                    引用 145 项全部覆盖
✓ androidx.recyclerview            引用 21 项全部覆盖
```

### `tools/verifyapk.py` —— 产物功能完整性

R8 混淆后类名会变（`SimpleArrayMap` → `t5`），**不能靠查类名判断是否被裁**。

现在读 R8 的 `--pg-map-output mapping.txt` 把原名解析成混淆名再查 dex。
**注意 mapping 用点号、dex 描述符用斜杠**，转换别忘 `.replace('.', '/')`。

同时继续用「类里唯一的字符串常量」做补充验证：

```
✓ HiResPlayer 解码线程      (查 b"hires-decode")
✓ LrcParser offset 标签     (查 b"offset")
✓ 自定义 View 类全名        (XML 实例化需要原名)
✓ 清单组件                  (Activity/Service 需要原名)
```

每次构建后自动跑，输出 `全部通过` 才算成功。

---

## 六、真正要做到「Apple Music 一样」，缺的不是工具

诚实说：**现在的 UI 已经用了 AndroidX 的替代品（自绘 View + 手写布局），
换成 RecyclerView/SpringAnimation 是"更省力、更稳"，不是"能做到做不到"的区别。**

真正拉开差距的是这些细节，跟技术栈关系不大：

| 差距 | 现状 | 要做到 |
|---|---|---|
| **转场动画** | 淡入淡出 | 封面从迷你条「长」到全屏（共享元素 + 曲线插值），现在完全没有 |
| **滚动阻尼** | 线性滚动 | 歌词列表的惯性 + 边界回弹（SpringAnimation 能做） |
| **按钮反馈** | 无 | 按下缩放 0.96 + 弹性回弹 |
| **手势跟手度** | 下拉有跟手 | 缺少速度追踪（快划应该直接关闭，慢拖才回弹） |
| **字体** | 系统默认 | SF Pro 般的字重层次（现在只有 bold/normal 两档） |
| **列表性能** | ListView | RecyclerView + 预取，千首歌才不卡 |
| **颜色** | 自己算主色 | Palette 更准，而且能做「主色随歌曲渐变过渡」 |

---

## 七、建议的下一步

按「感知提升 ÷ 工作量」排序：

1. **RecyclerView 重写歌曲列表**（已在库，纯替换）
   - 直接解锁：拖动重排、滑动删除、滚动性能
2. **SpringAnimation 做下拉收起 + 按钮反馈**（库里已有）
   - 观感提升最明显，代码量不大
3. **共享元素转场：封面从迷你条展开到全屏**
   - 这是 Apple Music 最标志性的动效，但要改不少布局
4. **WindowInsets 正确化**（core 里已有）
   - 现在手算 `status_bar_height`，刘海屏/折叠屏会错位

---

## 八、如果要换更彻底的技术栈

**Compose 需要 Kotlin**，这套脚本要额外：
- 下载 `kotlin-compiler`（~90MB）+ `compose-*` AAR（十几个，~3MB）
- 用 kotlinc 编 Kotlin，产物再交给 d8
- 技术上可行，但**构建时间会从 46 秒涨到几分钟**，内存压力也更大

**我的判断：不值得。** 换 Compose 是重写整个 UI，收益主要是"写起来更爽"，
而不是"能做到现有做不到的事"。用现有的 Java + AndroidX，
把上面那 4 项做完，观感能到 90%。

---

## 九、命令速查

```sh
# 完整构建（自动展开库、生成 R、R8 裁剪、产物自检）
cd /var/minis/workspace/musicapp && sh build.sh p7

# 单独跑自检
python3 tools/checkr.py .              # 资源 ID 是否全生成
python3 tools/verifyapk.py out/LocalMusic-p7.apk   # 功能是否被裁掉

# 新增库
#   1. 下载 aar 到 libs/
#   2. 若是 AndroidX，把包名加进 libs/packages.txt（一行一个）
#   3. rm -rf work && sh build.sh p7
```

### 版本记录

| 项 | 值 |
|---|---|
| AndroidX 下载源 | `https://dl.google.com/dl/android/maven2/`（**必须 `--http1.1`**）|
| 构建耗时 | 约 46 秒（含 R8）|
| HTTP/1.1 curl 失败 | 3 次重试，间隔递增 |
| 当前体积 | APK 459KB（dex 662KB，R8 后）|
| 对比未裁剪 | dex 1.84MB → 662KB（**省 64%**）|
