# P0 交付说明

## 产物

`out/LocalMusic-p0.apk` — 37,492 字节，包名 `com.minis.music`，版本 0.1-p0
minSdk 26 / targetSdk 34 / compileSdk 35，v1+v2+v3 已签名。

## 这一版能做什么

- 授权后递归扫描 `Music/` 与 `Download/`（找不到音乐时降级为整卡根目录）
- 元信息：标签优先，缺失时解析文件名（含全库智能判定歌名/艺人）
- 索引缓存到 `filesDir/index.json`，二次启动秒开（只重读改动过的文件）
- 歌曲列表：圆角封面 + 标题 + 「艺人 · 专辑」+ 时长，正在播放的行标题变红
- 点击播放、底部迷你条显示、点迷你条播放/暂停
- 播完自动下一首
- 音频焦点：来电/其他 App 抢占自动暂停，恢复后回补

## 还没做（按计划在 P1 之后）

专辑网格、艺人页、大标题收缩、Now Playing 全屏、歌词、前台 Service 与通知栏控制、
搜索、播放队列、随机/循环。

## 权限说明（为什么必须申请「所有文件访问权限」）

播放器要读与歌曲同名的 `.lrc`，而 `READ_MEDIA_AUDIO` 只授予音频类媒体文件的访问，
`.lrc` 属于「非媒体文件」，拿不到。所以走 `MANAGE_EXTERNAL_STORAGE` + 直接文件路径。

首次启动会进入权限引导页 → 点「去授权」跳系统「所有文件访问权限」页 →
找到「本地音乐」打开开关 → 返回 App 自动开始扫描。

## 已验证 / 未验证

已验证（在沙箱里）：
- 整条构建链、签名、APK 结构、清单与权限声明
- 文件名解析与歌名/艺人判定：两个测试套件共 46 项断言全绿
  （`test/ParseTest.java` 用真实 11 个文件名，`test/LibraryTest.java` 用「歌手 - 歌名」风格曲库）

无法在沙箱验证，必须真机确认：
- 扫描能不能真的遍历到 `/storage/emulated/0/Music`
- 授权流程在 Samsung Android 16 上的具体路径与措辞
- FLAC 播放与封面抽取的流畅度（你的单曲最大 259MB）

## 如果出问题

1. **列表空白**：看顶部副标题显示的「X 首歌」与「重扫」按钮；若为空会列出已扫描的目录路径
2. **点「去授权」没跳转**：手动去 设置 → 应用 → 本地音乐 → 所有文件访问权限
3. **闪退**：告诉我闪退前最后看到的画面，我按日志定位（该版本还没有内建日志页，P1 补）

## 构建

```sh
cd /var/minis/workspace/musicapp && sh build.sh p0
```

测试：

```sh
javac -cp /opt/tools/android.jar -d /tmp/mt app/src/com/minis/music/data/*.java test/*.java
java -cp /tmp/mt:/opt/tools/android.jar ParseTest
java -cp /tmp/mt:/opt/tools/android.jar LibraryTest
```
