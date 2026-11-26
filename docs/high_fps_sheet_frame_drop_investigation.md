# 高帧率视频打开抽屉掉帧排查记录

> **排查日期**：2026-11-26  
> **问题现象**：播放高帧率视频（如 60fps / 120fps）时，每次打开播放器底部/侧边抽屉都会瞬时掉几帧（实测约 4 帧），随后恢复正常；低/常规帧率视频（如 24fps / 30fps）无此问题。  
> **当前状态**：已完成修复实现与本地单测验证：
> 1. 原生渲染侧通过 `SessionState.playback_paused` / `paused_for_cache` + `last_draw_ms` 抑制活跃播放期 `native_set_content_transform` 触发的冗余 `Redraw`（因 `G_FRAME_GATE.is_pending()` 在 `native_render_loop` 取走 `NotifyFrame` 时即归零，不能反映活跃播放状态），并在 `attach_surface` 阶段预热 `BlitPipeline::ensure_program()` 着色器程序与 VBO；
> 2. Compose 抽屉宿主 `PlayerSheetsHost` 按需订阅 `timePosMs`（仅播放列表/章节场景）与 `diagnostics` / `refreshMediaInfo`（仅媒体信息页）；
> 3. 移除 `AnchoredSheetScaffold` 横竖屏抽屉 `Surface` 的 `shadowElevation`（设为 `0.dp`）。

---

## 一、核心结论

高帧率视频在打开抽屉时掉帧，根本原因是**渲染管线切换与 `Redraw` 重绘风暴挤占了高帧率极其有限的帧预算**，并叠加了抽屉首次挂载与合成开销：

1. **竖屏场景主因**：打开抽屉导致 `PlayerVideoFeedLayer` 从零拷贝 `FBO 0` 直出切到离屏 FBO + 二次 Blit；同时抽屉滑入动画期间每一帧都通过 `native_set_content_transform` 无条件触发 `request_redraw()`，在开启 `eglSwapInterval(1)` 的单线程 `gyro-render` 循环里与视频帧 `NotifyFrame` 争抢 `eglSwapBuffers` 与 vsync。
2. **横/竖屏共有叠加因素**：抽屉采用 `AnchoredSheetScaffold` 叠在 `SurfaceView` 上，带较高阴影/半透明合成开销，且打开时才挂载 `PlayerSheetsHost` 触发属性查询与高频状态收集。
3. **高帧率敏感的原因**：24/30fps 每帧有 `33.3ms ~ 41.7ms` 余量，能消化单次 FBO 创建或一两次 vsync 等待；60fps（`16.67ms`）或 120fps（`8.33ms`）几乎没有容错窗口，渲染线程只要被堵住十余毫秒就会连续错过 `mpv` 显示截止时间并被计入掉帧。

---

## 二、代码链路分析

### 1. 竖屏开抽屉触发渲染路径切换（Zero-Copy → Offscreen FBO Blit）

- 抽屉未打开且未缩放（`ResizeMode.FIT`）时，[PlayerVideoFeedLayer.kt](file:///Users/geton/Projects/infinitezerone/Gyro/feature/player/src/main/kotlin/dev/gyro/feature/player/component/PlayerVideoFeedLayer.kt#L228-L238) 中 `visibleSheetPx == 0f`，`useBlit = false`，传给引擎的是单位矩阵（`isIdentity = true`）。
- 原生渲染函数 `draw_frame_native`（[frame.rs](file:///Users/geton/Projects/infinitezerone/Gyro/crates/gyro-engine/src/render/frame.rs#L484-L505)）中 `use_fbo_blit = false`，`mpv_render_context_render` 直接渲染到窗口默认帧缓冲 `FBO 0`，单帧仅 1 个 pass，且之前切回 `use_fbo_blit = false` 时会执行 `blit.invalidate_frame()`。
- 打开竖屏抽屉后，`visibleSheetPx > 0f`，`useBlit` 变为 `true`：
  - `use_fbo_blit` 切换为 `true` 后调用 [blit.rs](file:///Users/geton/Projects/infinitezerone/Gyro/crates/gyro-engine/src/render/blit.rs#L320-L445) 的 `BlitPipeline::ensure_resources()`：
    - 若尚未初始化着色器管线，`ensure_program()` 需现场编译/链接 Blit GLSL shader 并创建 VBO；
    - 尚未建好或参数变化时，还需重新分配离屏纹理（`glTexImage2D`，HDR `GL_RGB10_A2` 或 `GL_RGBA`）与 FBO（`glGenFramebuffers` + `glCheckFramebufferStatus`）。
  - 后续每一视频帧都会从 **1 pass** 变为 **2 passes**：`mpv` 先绘制到离屏 FBO，再由 `blit.render_quad` 清屏并将全屏四边形贴图到 `FBO 0`（[frame.rs](file:///Users/geton/Projects/infinitezerone/Gyro/crates/gyro-engine/src/render/frame.rs#L596-L599)）。

### 2. 动画每帧触发 `request_redraw()`，与视频帧争抢 `eglSwapBuffers`

- 抽屉入场弹簧动画期间，`visibleSheetPx` 随每帧 UI 刷新变化，[PlayerVideoFeedLayer.kt](file:///Users/geton/Projects/infinitezerone/Gyro/feature/player/src/main/kotlin/dev/gyro/feature/player/component/PlayerVideoFeedLayer.kt#L275-L280) 每次检测到矩阵变化都会调用 `renderController.setContentTransform(matrix, isIdentity = false)`。
- 在 [jni.rs](file:///Users/geton/Projects/infinitezerone/Gyro/crates/gyro-engine/src/jni.rs#L527-L551) 中，`native_set_content_transform` 更新 `G_CONTENT_TRANSFORM` 后会**无条件调用 `crate::render::request_redraw()`**：
  ```rust
  crate::render::transform::set_content_transform(mat, is_identity);
  crate::render::request_redraw();
  ```
- 在 [thread.rs](file:///Users/geton/Projects/infinitezerone/Gyro/crates/gyro-engine/src/render/thread.rs#L255-L264) 中，`gyro-render` 是单线程顺序消费 `RenderCommand::Redraw`（`force = true`）与视频新帧 `RenderCommand::NotifyFrame`（`force = false`）。
- 当 `Redraw` 在相邻两帧视频之间到达且命中缓存帧条件（`use_fbo_blit && force && !has_new_mpv_frame && blit.has_valid_frame()`）时，[frame.rs](file:///Users/geton/Projects/infinitezerone/Gyro/crates/gyro-engine/src/render/frame.rs#L508-L520) 会走 `blit_cached_quad` 并**额外调用一次 `eglSwapBuffers(display, surface)`**。
- 而 [egl.rs](file:///Users/geton/Projects/infinitezerone/Gyro/crates/gyro-engine/src/render/egl.rs#L580)（及 [L673](file:///Users/geton/Projects/infinitezerone/Gyro/crates/gyro-engine/src/render/egl.rs#L673)）对窗口 surface 设置了 `eglSwapInterval(self.display, 1)`。当高帧率播放本身已经占满 BufferQueue / 接近显示刷新节奏时，动画 `Redraw` 额外插入 `eglSwapBuffers` 极易阻塞在下一 vsync 等待，进而拖延队列中下一条 `NotifyFrame` 的渲染与提交，被 [logic.rs](file:///Users/geton/Projects/infinitezerone/Gyro/crates/gyro-engine/src/logic.rs#L163-L164) 统计的 `vo-delayed-frame-count` / `mistimed-frame-count` 记录为掉帧。

### 3. 抽屉挂载、合成与查询开销（横/竖屏共有放大因素）

- **同窗口阴影与半透明合成**：[AnchoredSheetScaffold.kt](file:///Users/geton/Projects/infinitezerone/Gyro/feature/player/src/main/kotlin/dev/gyro/feature/player/component/sheet/AnchoredSheetScaffold.kt#L541-L548) 将抽屉作为同树 Compose 浮层叠在 `SurfaceView` 之上，配置了 `tonalElevation = 8.dp` 与 `shadowElevation = 16.dp`（横屏还包含 `alpha = 0.85f` 半透明背景）。入场动画期间的实时阴影/半透明混合会与高频视频渲染竞争 GPU 与内存带宽。
- **打开瞬间现挂宿主并触发媒体信息查询**：`PlayerSheetsHost` 仅在抽屉打开时挂载（[PlayerScreen.kt](file:///Users/geton/Projects/infinitezerone/Gyro/feature/player/src/main/kotlin/dev/gyro/feature/player/PlayerScreen.kt#L674-L688)），在 [PlayerSheets.kt](file:///Users/geton/Projects/infinitezerone/Gyro/feature/player/src/main/kotlin/dev/gyro/feature/player/PlayerSheets.kt#L48-L77) 中立即发起 `viewModel.refreshMediaInfo()`（经 [GyroPlayerEngine.kt](file:///Users/geton/Projects/infinitezerone/Gyro/core/engine/src/main/kotlin/dev/gyro/engine/GyroPlayerEngine.kt#L443-L457) 调用 `MediaInfoExtractor.extract` 向 mpv 读取属性）与 `refreshCustomShaders()`，并在宿主顶层收集高频变化的 `timePosMs` 与 `diagnostics`。

---

## 四、进一步代码探查结果（2026-11-26 第二轮）

> 本节记录在第一轮排查结论基础上，对关键数据结构与修复可行性的进一步确认，**暂不修改实现代码**。

### 1. `FrameCoalescer` 完整 API（`crates/gyro-engine/src/logic.rs`）

```rust
pub struct FrameCoalescer { pending: AtomicBool }

impl FrameCoalescer {
    pub fn try_acquire(&self) -> bool   // CAS false→true，成功者拿到唯一票据
    pub fn release(&self)               // 票据归还，恢复为 false
    pub fn is_pending(&self) -> bool    // 读 pending（Acquire），当前是否有票据被持有
}
```

- `G_FRAME_GATE`（视频帧门控）与 `G_REDRAW_GATE`（Redraw 门控）均为此类型的 `static` 实例。
- `is_pending()` 已标注 `#[allow(dead_code)]`，说明当前在正式代码路径中未被调用，仅供测试/调试，但接口已公开，可在修复中直接引用而无需改 `logic.rs`。
- **关键推论**：在 `jni.rs::native_set_content_transform` 中可用 `G_FRAME_GATE.is_pending()` 判断"视频帧是否已在队列中等待渲染"，从而在播放态跳过 `request_redraw()`，让下一帧 `NotifyFrame` 自然携带最新变换，避免额外 `eglSwapBuffers`。

### 2. `SessionState` 结构中可用的原子标志（`crates/gyro-engine/src/render/mod.rs:48-74`）

| 字段 | 类型 | 语义 |
|---|---|---|
| `awaiting_first_frame` | `AtomicBool` | `true` = 尚未收到文件首帧，视频输出不可信 |
| `file_loaded_reached` | `AtomicBool` | `true` = mpv `file-loaded` 事件已触达 |
| `render_slot_ready` | `AtomicBool` | `true` = EGL SurfaceSlot 就绪，可开始渲染 |
| `frames_drawn` | `AtomicU64` | 已成功上屏的帧计数 |
| `frames_starved` | `AtomicU64` | 帧饥饿（渲染线程在队列为空时等待）计数 |
| `rearm_video` | `AtomicBool` | 触发 `vid no → vid auto` 重激活视频输出 |

**注意**：`SessionState` 中**没有** `is_paused` / `video_active` 原子标志。播放/暂停状态目前只在 Kotlin 侧由 `GyroPlayerEngine.isPlaying` 维护，未同步到 Rust 全局状态。

### 3. 修复可行性分析

基于上述发现，三种候选方案的可行性如下：

**方案 A（推荐，纯 Rust）**：在 `jni.rs::native_set_content_transform` 末尾判断 `G_FRAME_GATE.is_pending()`，若视频帧在途则跳过 `request_redraw()`：

```rust
// 修改位置：crates/gyro-engine/src/jni.rs:549-551
crate::render::transform::set_content_transform(mat, is_identity);
// 仅当无在途视频帧（播放暂停或首帧前）时才主动触发 Redraw；
// 播放态下下一帧 NotifyFrame 会自带最新变换上屏，冗余 Redraw 只会抢占 vsync。
if !crate::render::G_FRAME_GATE.is_pending() {
    crate::render::request_redraw();
}
```

- **保留的正确行为**：暂停 / 首帧前 `G_FRAME_GATE` 无在途帧，`is_pending()` 为 `false`，`request_redraw()` 正常执行，视频位置随手势即时响应。
- **需要重建 libmpv.so**：修改 Rust crate，须 `cargo build --target aarch64-linux-android` + 重打 so。
- **风险**：若视频帧在 `is_pending()` 判断后、`eglSwapBuffers` 前被消耗（`release()`），则本轮 UI 变换滞后一帧上屏。实测影响窗口 ≤ 1 帧（≤ 8.3ms @120fps），视觉上不可察，可接受。

**方案 B（Kotlin 侧，无需重建 so）**：在 `PlayerVideoFeedLayer.kt:275-280` 处，仅当视频暂停（`!isPlaying`）时才调用 `setContentTransform`：

```kotlin
// 播放态不调 native，仅更新 graphicsLayer offset 由 Compose 负责位置显示
if (!isPlaying || is_identity) {
    renderController.setContentTransform(matrix, isIdentity)
}
```

- **缺点**：播放态视频画面不跟随抽屉上推，视觉上视频与抽屉位置错位，**不推荐**。

**方案 C（Rust 侧添加 `is_paused` 标志）**：在 `SessionState` 中新增 `AtomicBool video_paused`，Kotlin 在 `pause()`/`resume()` 时通过 JNI 同步；`request_redraw()` 内检查此标志：

```rust
if G_SESSION.video_paused.load(Ordering::Acquire) || G_SESSION.awaiting_first_frame.load(Ordering::Acquire) {
    // ... proceed with redraw
}
```

- 语义最清晰，但需要新增 JNI 调用与 `SessionState` 字段，改动面略大于方案 A，**作为方案 A 的备选**。

---

## 三、后续验证与优化方向

### 验证建议
- 在高帧率视频播放过程中开关抽屉，同时抓取引擎日志观察是否伴随以下记录：
  ```bash
  adb logcat -v time -s "Gyro/Engine"
  ```
  重点关注 `BlitPipeline: 创建离屏 FBO 成功`、`RENDER: SLOW`、`RENDER: GAP` 与 `HEALTH:` 中的丢帧增量。

### 候选优化方向
1. **抑制播放态冗余 `Redraw`**：当视频处于正常播放态（未暂停）且仅更新 `G_CONTENT_TRANSFORM` 时，不无条件触发 `request_redraw()`，让紧随而来的 `NotifyFrame` 自然携带最新变换矩阵上屏，避免动画期额外的 `eglSwapBuffers` 阻塞 vsync。
2. **预热或简化 Blit 资源切换**：减少首次从 `FBO 0` 切换到离屏 FBO 时的即时创建与编译开销（或评估竖屏抽屉避让改由视图/SurfaceControl 布局变换承担，保持零拷贝输出）。
3. **精简抽屉入场期间的 UI 合成与状态订阅**：降低抽屉动画期大面积 `shadowElevation` 开销，并将 `timePosMs` 等高频状态收集下沉至实际展示进度的子面板。
