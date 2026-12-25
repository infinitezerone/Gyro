# HLS（M3U8）离线下载调研与设计方案

本文档整理 Gyro 对 HLS（`.m3u8`）离线下载的现状分析、业界成熟方案调研、零新依赖技术架构、清晰度选择交互设计以及后续实施切片规划，作为后续开发的实施依据。

## 1. 现状与限制

Gyro 当前离线下载引擎基于 `DownloadRangeReader` 与 `DefaultDownloadRepository`，核心模型为**单文件字节范围断点续传**：

- 按 `offset + length` 流式拉取字节块（`Flow<ByteArray>`）。
- 依赖远端 `totalBytes` 与修订标识（如 HTTP `ETag`）校验续传完整性。
- 适合 WebDAV / OpenList / SMB 以及直链 MP4 / MKV 等单个媒体文件。

因此，`StreamUrlParser.isDirectFileDownloadUrl` 目前显式排除了 `.m3u`、`.m3u8` 和 `.mpd`：

- HLS / DASH 链接本身只是**纯文本索引清单**，并非视频主体，直接按单文件下载只会保存一个无法离线播放的清单文件。
- 实际流媒体还涉及多码率 Master Playlist、大量切片（`.ts` / `.m4s`）、`#EXT-X-KEY` 加密、独立音视频/字幕轨以及点播与直播（无 `#EXT-X-ENDLIST`）的区分。

## 2. 业界成熟方案调研

### 2.1 代表产品与工具

| 类别 | 代表项目 | 核心优势 | 局限 / 对 Gyro 的参考价值 |
| --- | --- | --- | --- |
| 开源流媒体下载专项 | **N_m3u8DL-RE** | 高并发切片下载、切片级断点续传、AES-128 解密、多音轨/字幕轨独立选择与混流、广告切片过滤（`DISCONTINUITY`）、无损封装 MP4/MKV | CLI 工具；其「解析 → 并发拉片 → 续传 → 解密 → 合并/封装」链路最值得借鉴 |
| 开源站点解析下载 | **yt-dlp** | 站点解析生态最强，支持大量视频网站与外挂字幕/元数据 | 原生 HLS 拉片并发与抗弱网能力不如 N_m3u8DL-RE；常见做法是 `yt-dlp` 解析地址 + `N_m3u8DL-RE` 下载 |
| Android 商业下载器 | **1DM / 1DM+**（原 IDM+） | 单文件多线程分片加速、M3U8/MPD 并发拉片合并、自定义 Header（`Referer`/`Cookie`/`UA`）、弱网重连与队列管理成熟 | 闭源商业软件；自定义 Header、并发控制与队列体验是移动端标杆 |
| Android 开源下载器 | **Seal** | Material 3 UI 清爽，清晰度/音视频轨/字幕选择交互成熟，底层集成 `yt-dlp + FFmpeg` | 依赖内置运行环境导致安装包体积较大，Gyro 不宜照搬整套依赖 |
| 播放器内置离线缓存 | **Infuse / VidHub / SenPlayer** | 与媒体库深度打通：SMB/WebDAV 整季批量缓存、无感优先播本地、进度同步、空间管理 | 与 Gyro 现有离线下载整合方向一致（已完成优先播本地、徽标、空间统计与合集联动） |

### 2.2 三条技术路线对比

| 方案 | 优点 | 缺点 | 结论 |
| --- | --- | --- | --- |
| **自研轻量切片下载器**（`OkHttp` + 协程 + `javax.crypto`） | **零新增依赖、包体零膨胀**；支持高并发与切片级断点续传；可无缝复用 Gyro 现有下载队列、通知栏进度、空间统计与离线播放 | 不覆盖 Widevine DRM；音视频分轨混流为单个 MP4/MKV 时能力有限（可用本地切片目录 + 改写 `index.m3u8` 规避） | **推荐** |
| **FFmpeg 直接拉流封装**（`-i url -c copy out.mp4`） | 协议兼容性最强，fMP4、分轨、字幕、常见加密均可自动处理 | 默认单线程顺序拉切片，速度慢；难以做到可靠的暂停与断点续传，弱网重连易失败 | 可仅作未来无损 remux 补充，不作为主下载器 |
| **Media3 `HlsDownloader` + `SimpleCache`** | Google 官方维护，原生支持 HLS/DASH、清晰度选择、加密与续传 | 缓存存为 ExoPlayer 专用 `SimpleCache` 分块，**无法直接喂给 `libmpv`**，也无法直接导出为单个视频文件；Gyro 目前仅引入 `media3-session`/`media3-common`，引入整套 `media3-exoplayer` 成本过高 | 不采用 |

## 3. Gyro 零依赖 HLS 点播下载架构

Gyro 现有技术栈（`OkHttp` + Kotlin Coroutines + Android/JDK 原生 `javax.crypto.Cipher`）即可覆盖 90% 以上的常见 HLS 点播（VOD）下载需求，**无需引入任何第三方库**。

```mermaid
flowchart TD
    A["点击下载（.m3u8）"] --> B["OkHttp 拉取并解析清单"]
    B --> C{"是否为 Master Playlist?"}
    C -- "是（含 #EXT-X-STREAM-INF）" --> D{"单条还是批量?"}
    D -- "单条" --> E["GyroOptionBottomSheet 选清晰度"]
    D -- "批量" --> F["自动选最高画质"]
    E --> G["拉取目标 Media Playlist"]
    F --> G
    C -- "否（Media Playlist）" --> H{"含 #EXT-X-ENDLIST?"}
    G --> H
    H -- "否（直播流）" --> I["拒绝入队 / Snackbar 提示（批量计入跳过）"]
    H -- "是（点播流）" --> J["并发下载切片（Semaphore 4-6）+ AES-128 解密"]
    J --> K{"切片格式与轨道"}
    K -- "纯 .ts 切片" --> L["顺序合并为单个 .ts 文件"]
    K -- "fMP4 (.m4s) 或音视频分轨" --> M["保留本地目录 + 改写相对路径 index.m3u8"]
```

### 3.1 清单解析（RFC 8216）

纯文本协议，自研轻量解析器即可覆盖：

- **Master Playlist**：解析 `#EXT-X-STREAM-INF`（`BANDWIDTH`、`RESOLUTION`、`FRAME-RATE`、`AUDIO`、`SUBTITLES`）及对应的变体 URL。
- **点播 / 直播判定**：检查目标 Media Playlist 是否包含 `#EXT-X-ENDLIST`；缺失则判定为直播流，直接提示不支持下载。
- **Media Playlist**：解析 `#EXTINF`（用于计算总时长与预估体积）、`#EXT-X-BYTERANGE`、`#EXT-X-MAP`（fMP4 初始化段）、`#EXT-X-KEY`（加密方式、密钥 URI、IV）、`#EXT-X-MEDIA`（独立音视频/字幕轨）。
- **URL 归一化**：按 RFC 3986 相对于清单基地址解析切片、密钥与子清单相对路径，保留原请求所需的 HTTP Headers（`Referer` / `User-Agent` / `Cookie` / 自定义头）。

### 3.2 并发下载与断点续传

- 使用 `OkHttp` + 协程 `Semaphore`（默认 4–6 并发）拉取切片，写入任务专属临时目录，按切片序号命名（如 `00000.part` → `00000.seg` 原子重命名）。
- **切片级断点续传**：暂停或弱网重连后，直接跳过已落盘完成的切片文件；进度按「已完成切片数 / 总切片数」以及累计下载字节数实时上报到现有下载队列与通知栏。
- 失败切片支持有限次指数退避重试；若全部重试失败再标记任务失败并保留已下载切片供用户手动继续。

### 3.3 加密处理

- **`METHOD=NONE`**：直接写入切片字节。
- **`METHOD=AES-128`**：拉取密钥（16 字节）后，使用 JDK/Android 原生 `javax.crypto.Cipher`（`AES/CBC/PKCS5Padding`）解密。若 `#EXT-X-KEY` 未显式指定 `IV`，按 RFC 8216 规范使用 `mediaSequence + segmentIndex` 的 128 位大端序整数作为 IV。
- **不支持范围**：Widevine / FairPlay / `SAMPLE-AES` 等商业 DRM 加密流在探测阶段即明确提示不支持离线下载。

### 3.4 双模式落盘策略

1. **纯 `.ts` 切片（推荐默认路径）**
   - MPEG-TS 天然支持流式拼接，解密后按序号顺序拼成**单个 `.ts` 文件**，随后清理临时切片目录。
   - 优点：无缝接入 Gyro 现有能力——离线播放接管、缩略图生成、异步流详情探测以及「保存到系统下载（`Downloads/Gyro`）」。
2. **fMP4（`.m4s`）或音视频分轨（`#EXT-X-MEDIA`）**
   - 保存为任务专属本地目录 + 将切片、`#EXT-X-MAP`、`#EXT-X-KEY` 改写为本地相对路径的 `index.m3u8`（密钥若已解密则去除 `#EXT-X-KEY`）。
   - `libmpv` 原生可直接播放本地 `index.m3u8`，无需引入 FFmpeg 混流库；同时在存储管理与删除任务时按整个目录回收空间。

## 4. 画质选择交互与 UI 设计

无需新增重型页面或弹窗，直接复用现有底部抽屉 `GyroOptionBottomSheet`，遵循「能不打扰就不打扰」的交互原则。

### 4.1 单条下载智能分流

1. 用户点击「下载」后立即打开轻量探测态，避免网络请求期间无反馈：
   - 可在 `GyroOptionBottomSheet` 抽屉内先展示 loading 状态；若确认不需要选择，自动收起抽屉。
2. 根据探测结果分流：
   - **单码率点播流**（无 Master Playlist 或仅 1 个有效变体）：自动收起抽屉并直接入队下载。
   - **直播流**（目标清单无 `#EXT-X-ENDLIST`）：不入队，底部 Snackbar 提示「暂不支持下载直播流」。
   - **多清晰度 Master Playlist**：平滑切换为清晰度选项列表供用户点选。
   - **不支持的加密 / 解析失败**：收起抽屉并用底部 Snackbar 说明原因。

### 4.2 选项列表信息结构

- 按画质**从高到低**排列（优先分辨率高度，其次 `BANDWIDTH`）。
- 每行展示两层信息：
  - **主标题**：清晰度标签（如 `1080p`、`720p`、`480p`；无 `RESOLUTION` 字段时回退为码率，如 `4.2 Mbps`）。
  - **副标题**：预估大小 + 码率 + 帧率（预估大小可通过 `总时长 × BANDWIDTH / 8` 粗算，例如 `约 620 MB · 4.5 Mbps · 60fps`）。
- 点选任意一项后立即收起抽屉、加入下载队列，并弹出底部 Snackbar（`已加入下载队列` + `查看` 跳转下载页）。

### 4.3 批量下载策略

- 在合集或远程目录多选批量下载时，**不对每条链接逐个弹出画质抽屉**。
- 统一**自动选择最高画质**入队；遇到的直播流或不支持加密的流自动跳过，并在结果提示中计入跳过数量。

## 5. 后续实施切片规划

建议按 3 个独立垂直切片逐步落地：

1. **Slice 1 — 清单解析与探测模型（`core/model` + `core/data`）**
   - 实现 RFC 8216 轻量解析器（Master / Media Playlist、VOD 判定、相对路径归一化、预估体积计算、AES-128 Key/IV 解析）。
   - 补充覆盖多码率、直播、BYTERANGE、fMP4 INIT MAP、AES-128 与异常输入的单元测试。
2. **Slice 2 — 并发切片下载与落盘引擎（`core/data`）**
   - 实现 `HlsDownloadEngine`（`Semaphore` 4–6 并发、切片级断点续传、指数退避重试、AES-128 解密）。
   - 支持纯 `.ts` 单文件合并与 fMP4/分轨本地目录 + 改写 `index.m3u8` 两种落盘模式，并接入 `DefaultDownloadRepository` 与空间统计/删除回收逻辑。
3. **Slice 3 — UI 探测分流与入口放开（`feature/downloads` / `feature/playlist` / `feature/remote` / `feature/player`）**
   - 放开 `.m3u8` 点播流下载资格检查（保留直播与 `.mpd` 限制提示）。
   - 接入 `GyroOptionBottomSheet` 画质选择交互、批量最高画质策略与底部 Snackbar 反馈。
