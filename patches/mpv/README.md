# Gyro `mpv` 源码补丁集

本目录保存 Gyro 针对高延迟音频设备（如蓝牙 A2DP）在 `mpv` 上游源码上做的底层修复补丁，两个补丁彼此正交、可独立应用。

- **基准上游提交**: `35efcf53d5` (`mpv-player/mpv` `master`: `player/loadfile: add \`term-show-{tracks,editions}\` options`)
- **适用范围**: `mpv` `master` 及 `v0.41.x` / `v0.42.x`（涉及文件上下文一致）

## 补丁列表

1. **`0001-player-track-segmented-audio-speed-history-for-avsync.patch`**
   - **修改文件**: `player/core.h`、`player/audio.c`、`player/video.c`
   - **解决的问题**: 上游 `mpv-player/mpv` `#13513` / `#13694`。切换播放倍速（如长按 `1.0x <-> 2.0x`）时，原代码用当前全局 `audio_speed` / `video_speed` 换算整个 AO FIFO 缓冲区的延迟与进度，在蓝牙等高延迟后端上会导致增速冻结画面约半个音频延迟（实测约 300~550ms）、减速瞬间丢帧并触发 A/V desynchronisation 警告，以及暂停改倍速时 `audio-pts` 跳变。
   - **修复原理**: 在 `struct ao_chain` 维护轻量级分段倍速历史队列 `speed_segs`（按每帧真实 `mp_aframe_get_speed(af)` 与物理时长累加，稳态长度为 1），将 `playing_audio_pts()` 与 `update_avsync_before_frame()` 改为分段线性积分/逆积分，并在音频同步主导时用 `playing_audio_speed()` 驱动帧率切换，使视频在硬件尾缓冲排空期间严格同步当前正在出声的音频。

2. **`0002-ao_aaudio-preserve-delay-continuity-across-pause-resume.patch`**
   - **修改文件**: `audio/out/ao_aaudio.c`
   - **解决的问题**: Android `AAudio` 后端在蓝牙 A2DP 场景下暂停后恢复播放时的二次卡顿与丢帧（实测约 568~583ms `RENDER: GAP` + `discardFps=9~10`）。
   - **修复原理**: 暂停期间 AudioFlinger/A2DP 仍会继续排空管道，导致恢复初期回调里的 `written - presented` 瞬间跌低，随后 0.4s 内又突击回灌推高延迟，引发 `mpv` 先追帧丢弃再反向冻结的震荡。补丁在 `set_pause(true)` 基于纯硬件真实排空计算出的 `last_real_end_time_ns` 记录暂停前真实延迟基线 `prepause_delay_ns`（阻断连续快速暂停时的虚拟延迟累积膨胀），等待流进入 `AAUDIO_STREAM_STATE_PAUSED` 后执行 `requestFlush()` 清空残余缓冲，确保恢复时立即触发首次回灌回调；恢复期仅在有效硬件时间戳（`timestamp_ok`）下让 `real_end_time` 追上 `resume_end_time_ns` 时自然退出保护，若超过 1s 仍未追上则以每帧上限 `frame_ns / 4` 平缓收敛（4s 兜底上限），避免硬切阶跃并去除跨实例静态状态与调试日志。

## 应用与重新编译流程

在 `mpv-android/buildscripts` 环境下（确保 `deps/mpv` 为干净基准树）执行：

```bash
# 1. 打入补丁
git -C deps/mpv apply /path/to/Gyro/patches/mpv/*.patch

# 2. 重新交叉编译 arm64-v8a libmpv.so（以及配套依赖）
./buildall.sh --arch arm64 mpv
# 若仅修改了 mpv 且依赖已编完：
# ./buildall.sh --arch arm64 -n mpv

# 3. 拷贝产物到 Gyro 的 jniLibs（arm64-v8a）
cp -f prefix/arm64/lib/{libmpv.so,libavcodec.so,libavdevice.so,libavfilter.so,libavformat.so,libavutil.so,libswresample.so,libswscale.so} \
  /path/to/Gyro/app/src/main/jniLibs/arm64-v8a/
```

> 注：如果替换了与 `mpv-android` 预编译包不同 NDK 版本的产物，需同步确保 `app/src/main/jniLibs/arm64-v8a/libc++_shared.so` 与本次构建所使用的 Android NDK 工具链一致；如同时支持模拟器或其它架构，需对应编译 `x86_64` 等 ABI。
