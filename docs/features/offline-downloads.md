# Offline Downloads 决策、约束与不变量

> 相关：[HLS 下载设计](../hls_download_design.md) · [审查与真机回归清单](../download_audit_todo.md)
> 详细实现与常数直接看源码；这里只记录**代码树本身表达不了的规则、踩坑与判断依据**。

## 1. 关键入口

| 职责 | 文件 |
| :--- | :--- |
| 队列 / 恢复 / 导出 / 空间预检 | `core/data/src/main/kotlin/dev/gyro/core/data/repository/DefaultDownloadRepository.kt` |
| Room SQL（恢复 / 暂停中断） | `core/database/src/main/kotlin/dev/gyro/core/database/dao/DownloadTaskDao.kt` |
| 多分片直链 / HLS / 重试策略 | `core/data/src/main/kotlin/dev/gyro/core/data/download/`（`MultiPartDownloadRunner.kt`、`HlsDownloadEngine.kt`、`DownloadRetryPolicy.kt`） |
| 共享网络监测 | `core/data/src/main/kotlin/dev/gyro/core/data/util/NetworkMonitor.kt` |
| 后台宿主 / 通知 / 动作 | `app/src/main/kotlin/dev/gyro/player/service/`（`DownloadServiceLauncherImpl.kt`、`DownloadJobService.kt`、`DownloadService.kt`、`DownloadNotifications.kt`、`DownloadActionReceiver.kt`） |
| 下载页 IA / 归组 / 设置面板 | `feature/downloads/src/main/kotlin/dev/gyro/feature/downloads/`（`DownloadsScreen.kt`、`DownloadsGrouping.kt`、`DownloadsItemCards.kt`、`DownloadSettingsSheet.kt`） |

## 2. 外部约束与踩过的坑

- **FFmpeg HLS demuxer 安全白名单拦截 `.seg`**：离线下载早期把切片写成 `.seg`，结果 mpv/FFmpeg 直接报 `is not a common multimedia extension, blocked for security reasons` 无法播放。**规则**：切片必须使用 `ALLOWED_SEGMENT_EXTENSIONS` 里的标准扩展名（`.m4s` / `.ts` / `.vtt` 等），并保留 `repairLegacyHlsSegmentExtensions()` 迁移历史任务。
- **Android 15+ 后台 `dataSync` 配额限制**：前台服务 `dataSync` 存在每日运行配额限制。**规则**：Android 14+ 走 UIDT `DownloadJobService`（`setUserInitiated(true)`），Android 13- 才回退 `DownloadService`；当 `JobScheduler.schedule()` 返回 `RESULT_FAILURE` 时兜底回退 `DownloadService` 并通过 `scheduleFailures` 提示 UI。
- **UIDT `updateTransferredNetworkBytes` 口径**：不能直接报任务累计总字节（会混入历史已完成任务和续传旧字节）。**规则**：由 `DownloadJobTransferTracker` 首帧建立基线，仅累加本次 Job 期间的正向增量。
- **Android 系统会限流高频通知更新**：早期 Room 高频更新导致 `NotificationManagerService` 统计的 `numBlocked` 暴增（所有 Android 机型通用行为）。**规则**：进度通知必须走 trailing-flush 节流；渠道保持 `IMPORTANCE_LOW`（结果通知独立 `offline_downloads_results`）；不要挂无摘要的孤立 `setGroup`。

## 3. 跨层不变量

- **「自动下载」开关（`downloadAutoResume`）必须覆盖两个恢复入口**：关闭时，`recoverInterrupted()`（App 启动）**和** `requeueInterrupted()`（`JobScheduler` 杀进程后自动拉起）都必须读取持久化的 `settings.first().downloadAutoResume`（防止冷启动 DataStore 尚未发射时误读默认值），并把中断的 `DOWNLOADING` 置为 `PAUSED`。手动 `PAUSED` 任务任何时候都不会被自动续传。
- **SMB / WebDAV 不走多分片**：`MultiPartDownloadRunner` 仅用于支持 HTTP `206` 且达到 `DEFAULT_MIN_BYTES` 的直链；NAS 远程读适配器保持单流，避免压垮家庭 NAS。
- **空间预检与非瞬时 HTTP 错误不重试**：`InsufficientStorageException`、`CancellationException` 以及 `DownloadRetryPolicy.NON_RETRYABLE_HTTP_CODE`（400/401/403/404/405/410/416）直接失败，避免无意义退避重试。
- **单视频文件夹语义**：只要归属收藏合集（`collection:*`）或远程父目录（`remote:*`），从入队起就归入同一文件夹，即使只有 `1` 个视频也不拆出；无合集归属的 `HTTP_URL` 直链保持平铺（避免硬套 `/videos/` 这类无意义 URL 路径名）。

## 4. 决策与 Why Not（含重评条件）

| 决策 | 当时依据 | 何时可以推翻 |
| :--- | :--- | :--- |
| 下载设置**不放**「下载通知」常驻开关 | 通知权限是系统级能力，应用内做假开关误导用户；改用首次下载按需申请 + 未授权且有活跃任务时的可关闭引导条 | 基本无需推翻（除非改为应用内独立静音策略） |
| 下载设置**不放**「剩余可用空间」行 | 下载页底部栏已常驻展示 `已用 · 可用`，避免重复 | 底部空间栏被移除时 |
| 下载页采用**顶置动态传输条 + 统一离线片库**（方案 A） | 避免下载队列把离线片库挤出屏幕，且让文件夹从入队到完成位置稳定不跳变 | 仅当用户反馈需要一眼同时展开所有活跃任务详情时 |
| **`NetworkMonitor` 放 `:core:data` 而非独立模块** | 与 Now in Android 和本地 `minibgm` 惯例一致，避免无意义的模块碎片化 | 出现非 `:core:data` 下游且不能依赖 `:core:data` 的纯底层模块需要响应式网络状态时 |
| **「自动下载」开关默认开启，文案对齐 B 站**（`自动下载` / `自动下载未完成的任务`） | 主流用户预期意外杀进程后自动续传；开关留给“划后台=想暂停”的偏好用户 | 真机反馈误解语义时再微调文案 |
| 暂不做 **HLS 单文件导出 / 自定义下载目录** | 按真实需求优先级延后，当前 `.m3u8` 明确不支持单文件导出 | 出现明确导出/外部文件管理需求时（HLS 导出走 FFmpeg remux） |
