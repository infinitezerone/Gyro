# mpv 配置分层管道与移动端不变量架构指南

本文档记录 Gyro Player 引擎层（`core:engine`）中关于 **`libmpv` (v0.42.0) 配置生命周期、五层合并管道、安全保护红线与动态缓存模型** 的架构决策与底层避坑依据（Architecture Decision Record & Rationale）。

---

## 1. 设计哲学与分层合并管道 (5-Layer Declarative Pipeline)

在移动端播放器中，既要保证普通用户开箱即用、无感获得最优解码与极佳音画质，又要为极客发烧友保留 `mpv.conf` 的自由定制空间。
为了解决“用户自定义可能搞崩播放器”与“GUI 策略和配置文件优先级冲突”的问题，引擎采用纯函数式的五层声明式合并管道（由 `MpvOptionConfigurator.resolveEffectiveOptions` 实现）：

```
┌────────────────────────────────────────────────────────┐
│ Layer 5: Engine Lifecycle & Hardware Invariants        │
│          (强制锁定：vo, wid, gpu-context, idle, ao...)   │ ◄── 绝对红线 (最高优先级)
└───────────────────────────▲────────────────────────────┘
                            │
┌───────────────────────────┴────────────────────────────┐
│ Layer 4: GUI Enforced Overrides                        │
│          (GUI 强制接管：hwdec 兜底, framedrop, sub-auto) │ ◄── 业务策略强覆盖 (覆盖用户配置)
└───────────────────────────▲────────────────────────────┘
                            │
┌───────────────────────────┴────────────────────────────┐
│ Layer 3: User Explicit mpv.conf (Sanitized)            │
│          (用户自定义高级配置，自动过滤拦截 Protected Keys)   │ ◄── 发烧友自由沙盒
└───────────────────────────▲────────────────────────────┘
                            │
┌───────────────────────────┴────────────────────────────┐
│ Layer 2: GUI Dynamic Derived Defaults                  │
│          (基于当前设置派生：scale, cscale, tone-mapping)  │ ◄── 推荐默认 (允许用户在 Layer 3 覆盖)
└───────────────────────────▲────────────────────────────┘
                            │
┌───────────────────────────┴────────────────────────────┐
│ Layer 1: Static Baseline Defaults                      │
│          (引擎静态底座：af, network-timeout, user-agent) │ ◄── 兜底基线 (最低优先级)
└────────────────────────────────────────────────────────┘
```

### 为什么有的 GUI 设置在 Layer 2，有的在 Layer 4？

这是保证体验与防御崩溃的核心决策树：

1. **为什么渲染滤镜放在 Layer 2（允许用户覆盖）？**
   * 例如 `scale`（视频缩放）、`dither-depth`（抖动矩阵）：GUI 默认提供了 Bilinear / Spline36 等推荐项。但如果极客用户在 `mpv.conf` 里显式写了 `scale=ewa_lanczos` 或挂载自定义 Shader，这属于高级画质定制，不致命且有明确诉求，因此允许 Layer 3 覆盖 Layer 2。
2. **为什么硬件解码放在 Layer 4（强制覆盖用户配置）？**
   * Android 平台仅支持 `mediacodec` / `mediacodec-copy`。如果允许用户在 `mpv.conf` 中填入桌面端常见的 `hwdec=vaapi`、`hwdec=nvdec` 或 `hwdec=auto`，会导致底层解码器初始化失败并出现严重异常。因此 Layer 4 必须强行锁死为 `$effectiveHwdec,mediacodec-copy` 自动追加回退兜底，禁止绕过。

---

## 2. 移动端受保护不变量清单 (Protected Keys & Hard Invariants)

在 `MpvOption.kt` 中被标记为 `isProtected = true` 的选项，**无论在初始模板还是用户自定义 `mpv.conf` 中，一律在合并管道中静默丢弃（Dropped）并输出警告**。

| 选项 Key | 锁定值 | 致命原因与技术依据 |
| :--- | :--- | :--- |
| **`vo`** | `libmpv` | **渲染管道锚点**。移动端是通过 `SurfaceView` + EGL 挂载由 mpv C API 直接渲染到 Surface（底层可在 UI 设置中按 `MPV_RENDER_API_TYPE_OPENGL` 切换经典 `gpu` 与混合按需离屏合成的 `gpu-next`）。若用户在 `mpv.conf` 改成桌面端独立窗口 `gpu`/`gpu-next`，底层会尝试寻找桌面 X11/Wayland 窗口句柄，导致 `Failed to initialize video output` 永久黑屏或段错误。 |
| **`gpu-context`**| `android` | **EGL 运行环境**。移动端必须强制使用 Android 专用的 EGL 上下文通道。配错将直接导致 JNI 原生崩溃。 |
| **`wid`** | 动态 Native Window | **窗口句柄绑定**。必须由 JNI 原生层传入 `ANativeWindow` 内存指针，严禁任何文本配置干预。 |
| **`gpu-api`** | `opengl` | Gyro 编译链路针对 GLES 优化，若用户强配 `vulkan`（在未经适配分支）会导致设备兼容性闪退。 |
| **`idle`** | `yes` | **进程生命周期保活**。默认为 `no` 时，mpv 在未加载文件或播放列表为空时会自动退出底层 C 进程。Gyro 架构依赖 mpv 实例常驻后台，改为 `no` 会破坏引擎状态机。 |
| **`keep-open`** | `yes` | **播放结束状态截断**。关闭时，播放完毕瞬间 mpv 会立即销毁视频输出；Gyro 需要保持在最后一帧，交由领域层 `PlaybackSession` 决策循环播放、弹出重播还是切下一集。 |
| **`tls-ca-file`**| 沙盒内部 CA Bundle | **HTTPS 证书信任锚点**。Android 存在沙盒与权限隔离，必须由应用内解压并注入证书链。若允许用户覆盖，会导致流媒体播放全部报 `SSL Handshake Failed`。 |
| **`ao`** | `aaudio,audiotrack,opensles` | **音频驱动通道**。Android 设备没有 PulseAudio/ALSA。若用户改写会导致音频彻底静音或驱动死锁。 |
| **`volume-max`** | `200.0` | **软件增益与限幅器基准**。手势只调节 0~100% 物理音量，101~200% 留给软解放大器和防削波 `alimiter`，该基准不能被改动。 |
| **`ytdl`** | `no` | 移动端不带 Python 运行时，开启不仅无效，反而会在解析网络 URL 时尝试 Fork 子进程导致无意义卡顿。 |

---

## 3. Demuxer 动态缓存与预读评估模型 (DemuxerCacheEvaluator)

移动端面临的场景极其多变（从本地闪存文件、局域网高码率 NAS，到公共 WiFi 和昂贵的移动蜂窝网络）。单一写死的缓存配置要么浪费流量引发 OOM，要么导致弱网卡顿。

`DemuxerCacheEvaluator` 依据 **目标协议**、**计费状态 (Metered)** 与 **设备物理内存档位 (DeviceRamTier: LOW ≤ 4.2GB / MEDIUM / HIGH ≥ 10.5GB 及 isLowRamDevice)** 三维联动计算：

```
                      ┌── Local Storage File ────────────► 24/32/48MB Forward (12/16/24MB Back) / 10~20s Readahead
                      │
Target URI ───────────┼── Local NAS (SMB / WebDAV / LAN) ► 64/96/128MB Forward (32/48/64MB Back) / 20~45s Readahead
                      │
                      └── Public Stream (HTTP / HLS) ────┬── Metered 5G/4G ──► 32MB Forward (16MB Back) / 10s Readahead (省流量防偷跑)
                                                         └── Unmetered WiFi ──► 64/96/128MB Forward (32/48/64MB Back) / 15~35s Readahead
```

* **双通道实时同步**：在 `MediaLoadCoordinator.applyCacheProfile` 中，计算出的配额通过 `setOptionString` 与 `setPropertyString` 双通道同步下发，确保在不重启 mpv 实例的前提下瞬时生效。

---

## 4. mpv 0.41.0 → 0.42.0 版本排雷与架构演进

Gyro 构建链已升级至 `mpv 0.42.0`（`BuildConfig.MPV_VERSION` 由 `app/build.gradle.kts` 构建期自动从 `libmpv.so` 提取）。以下历史约束与最新渲染架构决策共同构成配置红线：

* 有关 `gpu` 与 `gpu-next (libplacebo)` 双渲染后端、零黑闪按需混合合成以及热切换实现细节，请参阅：[gpu_next_hybrid_rendering.md](gpu_next_hybrid_rendering.md)。

1. **废弃 `sub-ass-vsfilter-blur-compat`**：
   * 旧版本用于兼容旧版 VSFilter 模糊算法，mpv 0.41 已彻底移除该选项。下发该选项会被 C 引擎返回 `code=-5`（Option not found）。
2. **废弃 `tone-mapping-mode=auto`**：
   * mpv 0.41 中色调映射模式已简化重构，`tone-mapping-mode` 键已被废弃，色调映射算法统一由 `tone-mapping=<algorithm>` 单一属性控制。
3. **GLES 下的 Gamut Clipping 限制**：
   * 在 OpenGL ES 环境中，桌面端的特定色域裁剪选项（如旧版 `gamut-clipping`）在部分驱动上会被拒绝或改名，应依赖统一的 HDR 色调映射管道（`effectiveToneMapping`）控制。
