# Duole Music 开发约定

## 用户设备（重要）

- 主要真机测试设备：**Samsung Galaxy S26 Ultra（三星 S26 Ultra）**。
- 已确认设备信息：型号 `SM-S9480`、代号 `m3q`、Android 17（API 37）、`arm64-v8a`。
- 所有播放稳定性改动都必须按三星系统的后台策略考虑：前台服务保活、`onTrimMemory`
  不能频繁清封面缓存、AudioTrack/AudioCodec 失败要能自动降级/自愈。
- 播放问题优先查看应用内 `CrashLog` 的 `心跳`、`Player`、`Service`、`内存` 日志，
  不要只根据 UI 的播放图标判断是否真的在出声。

## 项目约束

- Android Java 项目，**不默认迁移 Gradle / Kotlin / Compose**；保持轻量构建。
- 同时支持 SAF `content://` 与本地文件路径，不能只修其中一条。
- 播放有两条通路：`HiResPlayer`（MediaCodec + AudioTrack）和 `MediaPlayer` 兜底。
  改播放逻辑时必须保持降级、音频焦点、通知、MediaSession、进度恢复一致。
- 曲库/播放列表状态归 `MusicRepository`；不要让 Activity 成为唯一数据源，
  不要把 Activity 传给长期存活对象或静态 holder。
- 后台任务统一走 `AppExecutors`，UI 回调要检查 Activity 生命周期。
- 新增/修改数据模型时，同步检查 `TrackIndex`、`PlayStats`、`Backup` 的兼容性。

## 本地构建与测试（macOS / Linux）

```sh
# 首次准备（项目内 .toolchain，不污染系统）
sh scripts/setup-dev.sh

# 单元测试
sh tests/run.sh

# 构建 APK（p10-p1 只是产物后缀）
sh build.sh p10-p1
```

工具路径均可通过环境变量覆盖：`ANDROID_SDK_ROOT`、`ANDROID_JAR`、`JAVA_HOME`、
`AAPT2_BIN`、`D8_JAR`、`APKSIGNER_JAR`、`ZIPALIGN_BIN`。

## 播放稳定性要点

- `HiResPlayer` 写入 AudioTrack 必须使用非阻塞方式，错误码要触发 MediaPlayer 降级。
- 解码线程不能直接调用服务/UI 回调，统一回主线程。
- `PlayerService` 每 2 秒用 `PlaybackHealthMonitor` 检查真实播放状态；准备超时或
  位置连续 5 秒不前进时自动从原进度恢复，连续异常要冷却高解析通路，禁止无限重试。
- 修改播放状态后至少运行 `sh tests/run.sh` 并成功产出 APK。
## Codex 模拟器测试

```sh
# 首次安装模拟器与完整 AOSP Android 15 镜像（约数 GB，可选）
sh scripts/setup-emulator.sh
```

- 轻量 ATD 镜像没有 DocumentsUI，不能测试本项目的 SAF 授权；使用
  `duole_api35_full`（`system-images;android-35;default;arm64-v8a`）。
- 模拟器用于验证安装、启动、扫描、SAF、播放/暂停/seek、MediaSession、通知、
  后台播放、内存 trim、进程被杀恢复和日志；不能替代三星 S26 Ultra 的音频硬件/One UI 验证。
- 已执行的模拟测试记录见 `EMULATOR-TEST.md`。
