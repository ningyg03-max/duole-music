# Codex 模拟器测试记录

测试设备信息：用户真机为 **Samsung Galaxy S26 Ultra**。本文件记录在 Codex 中用
Android Emulator 做的应用层模拟测试；模拟器不能替代真机音频硬件/One UI 调度验证。

## 环境

- Host：macOS arm64
- AVD：`duole_api35_full`
- 系统：Android 15 AOSP ARM64（完整默认镜像，带 DocumentsUI）
- 显示：1080×1920 / density 420 / 手势导航
- 模拟器参数：`-no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot`
- APK：`out/DuoleMusic-p10-emu.apk`（R8 裁剪版）

准备模拟器：

```sh
sh scripts/setup-emulator.sh
```

## 测试夹具

向模拟器 `/sdcard/Music` 推送 4 个音频和歌词：

- `测试歌曲 - 测试歌手.wav`（20 秒）
- `测试歌曲 - 测试歌手.m4a`（AAC，20 秒）
- `第二首歌 - 测试歌手.wav`（15 秒）
- `第二首歌 - 测试歌手.flac`（15 秒）
- 同名 `.lrc`

## 已通过的场景

1. 冷启动、POST_NOTIFICATIONS 授权、SAF 选择 Music 文件夹。
2. 扫描识别 4 首音频，正确生成歌曲/专辑/艺人视图，歌词旁挂匹配 2 首。
3. WAV / M4A / FLAC 都能进入 `HiResPlayer`：
   - `hires.prepare => true`
   - `HiResPlayer` 输出 `decoder output: 48000Hz ch=2 enc=2`
   - AudioTrack 实际输出状态显示 `48kHz / 16bit · 扬声器`
4. 真实播放位置按时间推进（采样约每 2 秒 +2000ms），没有停住。
5. 播完 20 秒自动切到下一首；播完 15 秒继续自动切歌。
6. 播放/暂停：
   - UI 点暂停：MediaSession 变为 `PAUSED`
   - 再点播放：恢复为 `PLAYING`
   - 媒体键 `KEYCODE_MEDIA_PAUSE` / `KEYCODE_MEDIA_PLAY` 可控制同一 MediaSession
7. 进度拖动：
   - 暂停时点击进度条约 75%：`HiResPlayer: seek → 15681ms`
   - Now Playing 显示 `0:15 / -0:04`
   - 恢复播放后从 15 秒继续并正常播完切歌
8. 后台播放：
   - Home 后进程与服务仍在，位置继续推进
   - 通知栏存在 `MediaStyle` 通知和上一首/暂停/下一首动作
9. 内存压力模拟：
   - 后台收到 `onTrimMemory(20)` 时不清空封面缓存、不中断播放
   - 显式 `RUNNING_CRITICAL` 时只清一次封面缓存，播放继续
10. 进程被杀恢复：
    - 播放中进入后台，`am kill com.minis.music` 杀掉进程
    - 重新打开 App：日志出现
      `Restore: 恢复 第二首歌（4 首队列） 上次正在播放`
      和 `进程被回收后自动续播`
    - 服务自动从保存进度恢复播放，MediaSession 回到 `PLAYING`
11. 全程未发现 `FATAL EXCEPTION`、`ANR in com.minis.music` 或崩溃退出。

## 模拟测试发现并修复的问题

首轮模拟测试发现：`LastPlay` 只在切歌/暂停/销毁时写，播放中的新曲目若被系统直接杀掉，
恢复点可能仍是上一首或 `wasPlaying=false`。已在 `PlayerService` 中增加每 10 秒自动保存
当前曲目、队列和真实进度；上面的“进程被杀恢复”场景在修复后复测通过。

## 不能替代真机验证的部分

- 模拟器以 `-no-audio` 运行，不能验证 S26 Ultra 扬声器/蓝牙/USB DAC 的实际听感与音质。
- 模拟器 Audio HAL、MediaCodec 与三星 One UI / Exynos 或骁龙真实驱动不同。
- 模拟器不能复现三星后台查杀阈值、锁定屏幕/息屏策略、蓝牙耳机断连与系统音频焦点细节。
- 最终验收仍需在 S26 Ultra 上安装并做长时间播放、后台、锁屏和切歌压力测试。
