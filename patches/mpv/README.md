# Gyro `mpv` 源码补丁集

本目录保存 Gyro 在 `mpv` 上游源码上做的底层补丁（覆盖音频同步与渲染管线扩展），各个补丁彼此正交、按序号顺序应用。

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

3. **`0003-gpu-support-render-output-transform-and-skip-hooks.patch`**
   - **修改文件**: `include/mpv/render.h`、`video/out/gpu/{utils.h,utils.c,osd.h,osd.c,video.h,video.c,libmpv_gpu.c}`
   - **解决的问题**: 消除 Gyro 为支持任意角度旋转、缩放、平移与抽屉避让而采用的离屏 FBO + 2-Pass Blit 所带来的显存/DDR 带宽开销与热切换掉帧，并在纯交互手势重绘期间跳过重型用户 GLSL Shader（如 Anime4K）以保持 90/120Hz 跟手。
   - **修复原理**: 新增 `MPV_RENDER_PARAM_OUTPUT_TRANSFORM`（列主序 4×4 矩阵，将视频局部 NDC `[-1, 1]^2` 映射至屏幕 NDC `[-1, 1]^2`）与 `MPV_RENDER_PARAM_SKIP_USER_SHADERS`（单帧跳过 `tex_hooks` 而不卸载/重编译着色器）。`render_pass_quad` 与 `mpgl_osd_draw_finish` 对四顶点分别施加该变换，使视频与字幕/OSD 在 1-Pass 直出 `FBO 0` 下同步完成缩放、任意旋转与偏移；`done_frame` 后立即复位单帧参数，不影响截图或常规渲染。

4. **`0004-gpu-support-render-skip-subtitles.patch`**
   - **修改文件**: `include/mpv/render.h`、`video/out/gpu/libmpv_gpu.c`、`video/out/gpu/video.c`
   - **解决的问题**: 离屏 FBO 截屏需要支持「不含字幕」开关，而通过 `mpv` 核心属性临时切换 `sub-visibility` 会在播放画面上导致字幕闪灭并产生并发竞态。
   - **修复原理**: 新增 `MPV_RENDER_PARAM_SKIP_SUBTITLES`（`102`），在 `libmpv_gpu.c` 中当该参数为非 0 时从 `RENDER_FRAME_DEF` 中清除 `RENDER_FRAME_SUBS | RENDER_FRAME_OSD`，并在 `video.c` 中对 `!(flags & RENDER_FRAME_SUBS) && p->opts.blend_subs` 的场景绕过 `output_tex_valid` 纹理缓存读写，实现单帧无副作用、零闪烁的无字幕离屏截屏。

5. **`0005-demux-add-audio-packet-tap.patch`**
   - **修改文件**: `include/mpv/client.h`、`demux/demux.h`、`demux/demux.c`、`player/core.h`、`player/client.c`、`player/loadfile.c`
   - **解决的问题**: AI 实时字幕旁路抽取（Sidecar）会对在线网盘/HTTP 流发起第二次连接并双倍消耗带宽，且容易触发单连接限速、Header/TLS 证书不一致等问题；而从 AO 输出分流又会丢失超前预读缓冲。
   - **修复原理**: 暴露只读的 `mpv_set_audio_packet_tap()` 回调接口，在主 `mpv` `demux` 将音频压缩包写入队列（`add_packet_locked`）时同步发出 `MPV_AUDIO_TAP_EVENT_PACKET` 快照，在 `demux_flush` / `queue_seek` / 音轨切换 / `demux_shutdown` 时发出 `MPV_AUDIO_TAP_EVENT_RESET`（命中缓存 Seek、挂载及切音轨后自动重放已预读的压缩包），在 `mark_stream_eof` 时发出 `MPV_AUDIO_TAP_EVENT_EOF`。单连接复用主播放器预读缓存，避免二次网络拉流。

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
