# Gallery & Video Thumbnails 决策、约束与不变量

> 相关：[Playback Engine 架构](../architecture/playback-engine.md) · [Playback Session 架构](../architecture/playback-session.md)
> 详细实现与常数直接看源码；这里只记录**代码树本身表达不了的规则、踩坑与判断依据**。

## 1. 关键入口

| 职责 | 文件 |
| :--- | :--- |
| 原生 FFmpeg 单会话抽帧（C / Rust / JNI） | `crates/gyro-engine/c/ffmpeg_audio_stream.c` · `crates/gyro-engine/src/frame_extract.rs` · `crates/gyro-engine/src/jni.rs` |
| 引擎抽象与实现 | `core/engine-api/src/main/kotlin/dev/gyro/engine/api/PlayerEngine.kt` · `core/engine/src/main/kotlin/dev/gyro/engine/GyroPlayerEngine.kt` |
| 封面池 / 画廊池 / 路由 / 存储注册 | `core/data/src/main/kotlin/dev/gyro/core/data/thumbnail/` · `core/data/src/main/kotlin/dev/gyro/core/data/storage/DefaultStorageBucketProviders.kt` |
| 画廊取帧仓库 | `core/data/src/main/kotlin/dev/gyro/core/data/repository/DefaultThumbnailRepository.kt` |
| 离线播放源解析 | `core/playback/src/main/kotlin/dev/gyro/core/playback/session/MediaLoadOrchestrator.kt` |
| 画廊 UI / 防抖 / seek 调度 | `feature/player/src/main/kotlin/dev/gyro/feature/player/component/PreciseSeekingPanel.kt` · `GalleryFilmstripItems.kt` · `feature/player/src/main/kotlin/dev/gyro/feature/player/ScrubSeekCoordinator.kt` |

## 2. 外部约束与踩过的坑

- **`Bitmap.createBitmap(..., ARGB_8888)` 默认 `hasAlpha() == true`**：FFmpeg 返回的是不透明 RGBA，此前未调用 `bitmap.setHasAlpha(false)`，导致 `ThumbnailDiskCache.write()` 误走 **PNG** 分支（实测真机 `coil3_disk_cache` 里全是 `89504E47` PNG 文件头，体积大数倍且编码更耗电），同时阻碍 `RenderThread` 走不透明绘制快路径。**规则**：`VideoThumbnailLoader.decodePackedRgbaFrame()` 必须调用 `bitmap.setHasAlpha(false)`。
- **`MediaMetadataRetriever` 无法打开本地 `.m3u8` 播放列表，且对部分 `.ts` 失败**：**规则**：`isNativeFirstVideoFile()` 覆盖 `.ts` / `.m2ts` / `.mts` / `.m3u8` 直走原生 FFmpeg；其他本地容器仍优先 MMR（可吃系统硬解），失败后再回退原生 FFmpeg。
- **FFmpeg 本地播放列表必须限制协议白名单**：Rust 拒绝带 `://` 的主路径不够，恶意本地 `.m3u8` 仍可能引用 `http://` 分片。**规则**：`avformat_open_input` 必须传入 `protocol_whitelist = "file,crypto,data"`（保留 AES-128 本地加密 HLS 与内联 key，阻断网络访问）。
- **MPEG-TS / HLS 的 `fmt->start_time` 常非零**：原生 seek 必须叠加 `start_time_us` 偏移，主 seek 失败时回退到视频流 `time_base`。
- **`android.util.LruCache` 在纯 JVM 单测里是空桩**：会导致 `peekThumbnail` 单测永远返回 `null`。**规则**：使用仓库内纯 Kotlin、线程安全、字节有界的 `BitmapMemoryCache`。

## 3. 跨层不变量

- **`currentUri` 与 `resolvedMediaUri` 必须分离**：`currentUri` 保持规范来源地址（对齐历史记录/续播/字幕/片头片尾标定）；`resolvedMediaUri` 指向实际解码的本地 `file://`（播放已下载远程视频时）。`PlayerScreen` 的海报 `produceState` 与画廊 `peek` / `load` 都必须把 `resolvedMediaUri` 放进 key，否则异步解析完成后会停在旧状态。
- **双缓存池隔离且纳入存储管理**：封面池（`coil3_disk_cache`）与画廊池（`filmstrip_disk_cache`）必须分离，避免长片拖动挤掉首页/下载页封面；两池均须登记在 `ThumbnailCacheBucketProvider.claimedCacheSubdirs` 并在 `clear()` 时一并清理。
- **原生单会话缓存不驱逐保护**：Rust `CACHED_EXTRACTOR` 只缓存 `1` 个活跃视频会话（`AVDISCARD_ALL` 跳过音轨/字幕轨）。封面提取（`time_ms = -1`）必须走一次性打开/关闭，不能驱逐播放器当前的画廊会话。
- **内存缓存 `peek` 零主线程 I/O**：`DefaultThumbnailRepository.peekThumbnail()` 只做纯内存 key 查找，禁止在调用线程调用 `File.isFile`；磁盘缓存 key 仍保留 `length:lastModified` 防脏读。

## 4. 产品交互规则

- **画廊内双控件分工**：上方进度条（`GalleryRangeTimeline`）只做快速定位、**松手**才发 seek；下方胶卷条（`LazyRow`）在 `ScrubSeekCoordinator` 控制下，慢速滑动节流预览主画面，高速甩动走尾部防抖不打扰主画面，停稳/松手补发最终精确 seek。
- **滚动防抖**：命中内存缓存同步零协程渲染；未命中且 `isScrollInProgress` 时延迟 `UNCACHED_SCROLL_DEBOUNCE_MS` 再解码，使 fling 路过的卡片被取消。

## 5. 决策与 Why Not（含重评条件）

| 决策 | 当时依据 | 何时可以推翻 |
| :--- | :--- | :--- |
| 磁盘缓存用 **JPEG 82** 而非 **WebP** | 端侧实时编码场景下 `PNG → JPEG` 已经是数倍跃迁；WebP 软件编码比 JPEG 慢且更耗电，API <30 还需兼容分支 | 仅有极极端存储受限需求，或出现硬编 WebP 明显更快的新平台时 |
| 不上**中心优先队列** | 常规 1080p 单屏帧量小、不减少总解码功耗，却需跨 4 层透传 `LazyListState` 与维护重排队列；真省电靠缓存 + 离屏取消 + fling 防抖 | 真机实测 4K HEVC 长片停手后中间帧明显等待 `> 300 ms` 时 |
| 不上 FFmpeg **`interrupt_callback`** | 仅能打断阻塞 IO，打断不了本地解码器内部的算帧；而我们已限定只解本地文件 | 未来允许原生抽帧器直接打开慢速网络/SMB 源时 |
| 不开**多线程软解**（保持 `thread_count = 1`） | `FF_THREAD_FRAME` 需预填流水线，单帧提取延迟与内存反而更高，且会与后台 mpv 主播放器抢 CPU | 实测确认特定解码器多 slice 收益显著且不影响主播放时 |
| 不做**逐帧精确 seek** | 长 GOP 视频计算量差一个数量级；关键帧 seek 与 `MediaMetadataRetriever.OPTION_PREVIOUS_SYNC` 语义对齐，精确帧由主播放器完成 | 若将画廊升级为帧级剪辑器时 |
