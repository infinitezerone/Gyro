# Gyro `mpv` 源码补丁集

本目录保存 Gyro 针对高延迟音频设备（如蓝牙 A2DP）在 `mpv` 上游源码上做的底层修复补丁，两个补丁彼此正交、可独立应用。

- **基准上游提交**: `35efcf53d5` (`mpv-player/mpv` `master`: `player/loadfile: add \`term-show-{tracks,editions}\` options`)
- **适用范围**: `mpv` `master` 及 `v0.41.x` / `v0.42.x`（涉及文件上下文一致）

## 补丁列表

1. **`0001-player-track-segmented-audio-speed-history-for-avsync.patch`**
   - **修改文件**: `player/core.h`、`player/audio.c`、`player/video.c`
   - **解决的问题**: 上游 `mpv-player/mpv` `#13513` / `#13694`。切换播放倍速（如长按 `1.0x <-> 2.0x`）时，原代码用当前全局 `audio_speed` / `video_speed` 换算整个 AO FIFO 缓冲区的延迟与进度，在蓝牙等高延迟后端上会导致增速冻结画面约半个音频延迟（实测约 300~550ms）、减速瞬间丢帧并触发 A/V desynchronisation 警告，以及暂停改倍速时 `audio-pts` 跳变。
   - **修复原理**: 在 `struct ao_chain` 维护轻量级分段倍速历史队列 `speed_segs`（按每帧真实 `mp_aframe_get_speed(af)` 与物理时长累加、按 `1e-8` 容差合并相邻同速段，依当前 AO 缓冲深度与 `mpctx->delay` 动态裁剪淘汰窗口并设 `256` 段硬上限，稳态长度为 1），将 `playing_audio_pts()` 与 `update_avsync_before_frame()` 改为分段线性积分/逆积分（`media_delay <= 0` 时沿用写入端最新段速度保持斜率连续），并在音频同步主导时用 `playing_audio_speed()` 驱动帧率切换，使视频在硬件尾缓冲排空期间严格同步当前正在出声的音频。

2. **`0002-ao_aaudio-preserve-delay-continuity-across-pause-resume.patch`**
   - **修改文件**: `audio/out/ao_aaudio.c`
   - **解决的问题**: Android `AAudio` 后端在蓝牙 A2DP 场景下暂停后恢复播放时的二次卡顿与丢帧（实测约 568~583ms `RENDER: GAP` + `discardFps=9~10`）。
   - **修复原理**: 保持标准 `AAudio` 暂停语义（不 `flush` 丢弃已入队音频帧），并通过原子代次序号与时间戳无锁交接消除主线程与音频回调线程的数据竞争。在 `data_callback()` 中通过 `ts_age_ns = now_mono_ns - present_time` 校验硬件时间戳有效窗口（`[-5ms, max_ts_age_ns]`，超界自动降级回 `now`）并锚定真实硬件基准时刻；在 `set_pause(true)` 记录并设 `5s` 异常延迟硬上限裁剪 `prepause_delay_ns`（同时对 `tau_ns` 设 `5s` 上限）；恢复后在流进入 `AAUDIO_STREAM_STATE_STARTED` 且返回 `present_time >= resume_mono_ns` 的有效新硬件时间戳之前（或在时间戳持续有效但时钟偏移时按 `max_ts_age_ns = max(2 × tau_ns, 1s)` 自适应兜底），按 `frame_ns` 推进 `cb_end_time_ns`；就绪后参考 `mpv` 原生一阶 RC 滤波（`alpha = frame_ns / (tau_ns + frame_ns)`，`tau_ns` 取自管道自身延迟深度）与 `adjust_sync` 的 `[0.1, 0.4] * frame_ns` 限幅收敛至真实延迟，并辅以过零防震荡退出机制确保有限步内稳定退出。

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
