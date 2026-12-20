# `gpu-next` 混合渲染、在线后端切换与 `mpv 0.42.0` 升级架构档案

本文档记录 Gyro Player 在保持 Android 10（`minSdk = 29`）低功耗基线的同时，引入可切换 **`gpu-next` (`libplacebo`)** 渲染后端、实现**无黑闪且比例精确的按需离屏混合变换**、支持**播放期无缝热切换**以及接入 **`mpv 0.42.0`** 能力的设计依据与实现细节。

---

## 1. 背景与设计权衡：默认 `gpu` vs 可选 `gpu-next`

* **Android 10 默认保留 `gpu`**：在早期 SoC（Android 10 基线设备）上，经典 `gpu` 后端配合自研单 Pass 补丁（`patches/mpv/0003`、`0004`）可直接将视频帧与变换矩阵一次性写入系统主缓冲 `FBO 0`，无需额外离屏 `render-to-texture` 与全屏二次 blit，在常规缩放/旋转场景下功耗、显存带宽和发热更优。
* **开放 `gpu-next (libplacebo)` 选配能力**：随 `libmpv` 升级至 `0.42.0`（内嵌 `libplacebo v7.401.0`），部分发烧级色调映射、高级缩放与复杂 GLSL Shader 场景更适合由 `libplacebo` 驱动。但上游 `vo_libmpv` 的 `gpu-next` 后端不支持 Gyro 为 `gpu` 编写的 `MPV_RENDER_PARAM_OUTPUT_TRANSFORM` 与 `MPV_RENDER_PARAM_SKIP_USER_SHADERS`。
* **结论**：默认策略 `RenderBackendMode.GPU` 不变；用户可在「设置 → 视频」切换到 `gpu-next`。后端只显式选择，创建失败时保留错误并向用户提供切换到 `gpu` 的操作，不做静默自动回退。

---

## 2. `gpu-next` 零黑闪按需混合合成管线 (`crates/gyro-engine/src/render/blit.rs`)

为在不修改上游 `libplacebo` C++ 源码的前提下，让 `gpu-next` 支持双指无极缩放、任意角度旋转、拖动、水平镜像与竖屏底部面板自适应避让，渲染管线按 `transform.is_identity` 动态分流：

1. **常规直出快速路径 (`is_identity == true`)**
   * `mpv_render_context_render` 直接绘制至窗口 `FBO 0`。
   * **零额外离屏纹理分配、零二次 blit Pass**，与原生直出开销完全一致。
2. **变换混合路径 (`is_identity == false`)**
   * **紧贴视频比例的离屏 FBO (`compute_offscreen_dimensions`)**：
     * Kotlin 侧 `PlayerZoomState.buildViewportTransformMatrix` 按 `0003` 补丁契约，将不含黑边的局部视频矩形 `[-1, 1]²` 映射为屏幕 NDC。
     * 若离屏 FBO 按含上下/左右信箱黑边的整屏尺寸（例如 `1272×2772`）分配，再套用该矩阵会导致纵向/横向被黑边二次压缩、比例失真。
     * 因此 Native 侧读取 `G_SESSION.cached_dwidth` 与 `cached_dheight`，在 0°（`surface_w × surface_h`）与 90°（`surface_h × surface_w`）两种贴合包围盒中取较大有效面积分配离屏 FBO（如 9:16 竖屏在 `1272×2772` 屏幕上分配 `1272×2261`；16:9 横屏分配 `2261×1272` 以保证旋转 90° 后仍保持锐利）。纹理中 100% 为纯净视频内容、零黑边，随后通过全屏四边形在 `glViewport(0, 0, surface_w, surface_h)` 上经 `uTransform` 精准绘制至 `FBO 0`。
   * **HDR 位深匹配**：`prefer_hdr` 开启时优先分配 `GL_RGB10_A2` 离屏纹理，失败则自动回退 `GL_RGBA8`。
   * **零黑闪策略与状态隔离**：
     * 首次切入变换、FBO 重建或冷缓存时（`!state.valid`），强制先执行离屏 `mpv_render_context_render` 填满首帧并立即完成 Quad blit 再 `eglSwapBuffers`；若分配或渲染失败则直接跳过 `eglSwapBuffers` 保留上一帧，彻底杜绝切入/退出瞬间的黑闪。
     * 暂停状态下拖动/缩放手势若无新视频帧（`has_new_mpv_frame == false`），直接复用缓存离屏纹理重绘四边形，既 120fps 跟手又不重复触发高耗能 Shader。
     * 借助 `SavedGlState::capture` / `restore` 与独立 ES3 VAO，完整保存并还原 FBO、Shader Program、VBO、VAO、Texture Unit、Viewport、ClearColor 与 Scissor/Blend/Depth/Cull 状态，避免干扰 `libplacebo` 内部 GL 状态机。
3. **无字幕截图 (`capture_frame_native`)**
   * 在 `gpu-next` 下当 `include_subtitles == false` 时，通过临时保存与恢复 `sub-visibility` 属性实现干净去字幕截图（`gpu` 仍使用 `0004` 补丁单帧跳过）。

---

## 3. 播放期热切换与 EGL 上下文保全

* **原地重建 `recreate_render_context`**：早期 `free_render_context` 在清理后调用 `ProbeTarget::release` 解绑当前 `EGLContext`（用于 `detachSurface` 路径），若在播放中直接串联 `free + ensure` 会使 `mpv_render_context_create` 因无活跃上下文报错 `rc=-18`（`glGetString(GL_VERSION) returned NULL`）。
* **修复与失败暴露**：在 `EglRenderStrategy::recreate_render_context` 中保持当前窗口 `EGLSurface` 与 `EGLContext` 绑定状态，经 `free_render_context_on_current` 清理旧 blit GL 资源与旧 `mpv_render_context` 后原地重建，再通过 `request_video_rearm` 恢复视频输出；若硬件驱动拒绝创建 `gpu-next`，Native 保留失败错误码和尝试档位并通知 UI，由错误卡片提供显式的「切换到 gpu」，不自动回退。
* **UI 状态一致**：`GyroPlayerEngine.configure` 下发异步切换指令后先乐观同步目标后端，待重建完成触发 `FILE_LOADED`/`FIRST_FRAME`/`TRACKS_CHANGED`/`PLAYBACK_RESTART` 后核对 `getActiveRenderBackend()`，消除切换过程中的瞬态误报并真实呈现当前后端或失败状态。

---

## 4. 构建期版本自识别与 `mpv 0.42.0` 能力接入

* **构建期自动扫描版本**：`app/build.gradle.kts` 在配置期以 256 KiB 流式窗口扫描随包 `libmpv.so` 提取 `mpv vX.Y.Z` 写入 `BuildConfig.MPV_VERSION`（当前产物为 `0.42.0`），不再依赖硬编码字符串，也不在运行期额外查询 `mpv-version` / `ffmpeg` 属性；通过 `EngineCoreInfoProvider` 跨模块边界提供给设置页（展示 `版本` 与 `mpv X.Y.Z · 后端`）和播放页「媒体信息」面板。
* **`mpv 0.42.0` 新能力**：
  * **节目 / 多版本切换 (`edition-list` / `edition`)**：支持 HLS 多码率变体与 MPEG-TS 多节目流识别，在视频拥有多个 edition 时于播放器画面面板动态展示并切换。
  * **轨道封装时长 (`track-list/N/demux-duration`)**：解析并附加至音频与字幕轨道副标题展示。
  * **`libplacebo-version` 诊断**：当渲染后端实际运行于 `gpu-next` 时，在媒体信息面板展示当前 `libplacebo` 运行版本号。
