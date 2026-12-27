# 离线下载现状审查与待办清单

> 审查基线：`master`（`qsqulknx 628cd266`）
> 相关设计文档：[HLS（M3U8）离线下载调研与设计方案](hls_download_design.md)

结论：**核心传输、持久化队列与 Android 后台服务分流的地基已经较完整**，并非从零起步；但**系统权限、通知体验、网络/空间策略与异常边界**仍不完善，距离成熟下载器体验还有明确缺口。

---

## 1. 已经对接并可用的能力

### 1.1 Android 平台服务与前台通知分流
- **Manifest 声明**（`app/src/main/AndroidManifest.xml:16-20, 158-166`）：
  - 已声明 `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_DATA_SYNC`、`RUN_USER_INITIATED_JOBS`、`POST_NOTIFICATIONS`。
  - 已注册 `DownloadService`（`foregroundServiceType="dataSync"`）和 `DownloadJobService`（`BIND_JOB_SERVICE`，`tools:targetApi="34"`）。
- **按系统版本选择宿主**（`app/src/main/kotlin/dev/gyro/player/service/DownloadServiceLauncherImpl.kt:26-45`）：
  - **Android 14+（API 34+）**：使用 `DownloadJobService`（User-Initiated Data Transfer Job，UIDT，`setUserInitiated(true)`），而不是 `dataSync` 前台服务——可规避 Android 15+ 后台 `dataSync` 每日 6 小时配额限制，并支持在系统任务管理器显示。
  - **Android 13 及以下**：使用 `DownloadService`（`ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC`），且已实现 `onTimeout()` 安全中止并保留本地断点（`app/src/main/kotlin/dev/gyro/player/service/DownloadService.kt:48-82`）。
- **通知渠道与基础进度通知**（`app/src/main/kotlin/dev/gyro/player/service/DownloadNotifications.kt:20-57`）：
  - 已创建低打扰通知渠道 `offline_downloads`（`IMPORTANCE_LOW`、关闭角标、静音、`CATEGORY_PROGRESS`）。
  - 支持基础进度条（有 `progressFraction` 时确定进度，否则 indeterminate）。

### 1.2 传输引擎与队列机制
- **持久化队列与并发控制**（`core/data/src/main/kotlin/dev/gyro/core/data/repository/DefaultDownloadRepository.kt`）：
  - Room 持久化任务表 + `requeueInterrupted()` 中断恢复；本地文件偏移量作为续传真相源。
  - 每次续传重新向源解析签名地址（兼容 OpenList 等有时效的链接），并校验远端 `totalBytes` 与修订标识。
  - 支持最多 **3 个任务并发下载**（`MAX_CONCURRENT_TASKS = 3`），暂停仅取消目标子协程，不影响其余队列任务。
- **直链 HTTP 多分片加速**（`core/data/src/main/kotlin/dev/gyro/core/data/download/MultiPartDownloadRunner.kt`）：
  - 对支持 HTTP `206` 且 `>= 16 MB`（`DEFAULT_MIN_BYTES`）的直链启用 **4 路并行分片**（`DEFAULT_PART_COUNT = 4`）。
  - 每个分片为追加写文件（`<taskDir>/.chunks/part_*.bin` + `meta.txt`），暂停或杀进程后可精确续传；完成后校验分片长度、顺序合并并 `fd.sync()`。
  - `RemoteRangeReaderDownloadAdapter` 保持单流（`supportsRanges = false`），避免压垮 SMB/WebDAV NAS。
- **HLS 点播下载**（`core/data/src/main/kotlin/dev/gyro/core/data/download/HlsDownloadEngine.kt`）：
  - 零新增依赖（`OkHttp` + 协程 + `javax.crypto`），支持 5 并发切片（`MAX_CONCURRENT_SEGMENTS = 5`）、AES-128 解密、指数退避重试（`MAX_RETRIES = 3`，基准 `500 ms`）、64 KB 流式缓冲与 400 ms 节流实时字节进度。
- **导出与空间统计**：支持导出至公共 `Downloads/Gyro`、空间统计与可用空间查询（`measureAvailableBytes()`）。

---

## 2. 现有缺口与 Bug（按优先级）

### P0 · 关键缺口与 Bug
1. ~~**缺少 `POST_NOTIFICATIONS` 运行时权限申请（Android 13+）**~~ ✅ 已在 Slice A 完成
   - 新增 `NotificationPermission.kt`（`rememberNotificationPermissionRequester()`），在 `RemoteBrowserScreen`、`CollectionDetailScreen` 首次加入下载及 `DownloadsScreen` 恢复下载时按需申请一次（不打扰冷启动，拒绝后不反复弹窗）。
2. ~~**`DownloadJobService.updateTransferredNetworkBytes()` 统计口径有误**~~ ✅ 已在 Slice A 完成
   - 新增 `DownloadJobTransferTracker` 并配套单元测试 `DownloadJobTransferTrackerTest`，首帧建立基线排除历史已完成任务与续传旧字节，仅累加本次 Job 期间的正向传输增量。
3. ~~**后台调度失败缺少反馈与兜底**~~ ✅ 已在 Slice C 完成
   - `DownloadServiceLauncherImpl` 在 UIDT `JobScheduler.schedule()` 返回 `RESULT_FAILURE` 时尝试 `DownloadService` 前台服务兜底；若兜底也失败则经 `scheduleFailures` 流通知 UI 弹 snackbar 提示。

### P1 · 通知体验与系统交互
4. ~~**通知栏未适配 3 并发多任务**~~ ✅ 已在 Slice B 完成
   - 新增 `DownloadNotificationTracker`（含单测 `DownloadNotificationTrackerTest`），多任务时展示「正在下载 N 个任务」、总进度百分比、聚合速度与剩余时间 ETA。
5. ~~**通知栏缺少操作按钮**~~ ✅ 已在 Slice B 完成
   - 单任务提供「暂停」、多任务提供「全部暂停」按钮，由 `DownloadActionReceiver`（`android:exported="false"`）通过 `goAsync()` 调用仓库暂停。
6. ~~**缺少下载完成 / 失败结果通知**~~ ✅ 已在 Slice B 完成
   - 新增 `offline_downloads_results` 渠道与独立 ID（`COMPLETED_NOTIFICATION_ID` / `FAILED_NOTIFICATION_ID`），首帧建立状态基线避免历史任务误报，不随前台服务退出而消失。
7. ~~**点击通知不能直达下载页**~~ ✅ 已在 Slice A 完成
   - `DownloadNotifications.ACTION_OPEN_DOWNLOADS` + `MainActivity` + `GyroAppState.navigateToDownloads()`（含单测 `GyroAppStateTest`），支持冷/热启动直达 `Screen.Downloads`。

### P2 · 下载策略与可靠性边界
8. ~~**缺少「仅 Wi-Fi 下载」策略**~~ ✅ 已在 Slice C 完成
   - `UserSettings` 新增 `downloadWifiOnly`、`downloadMaxConcurrentTasks`（1–5）、`downloadSpeedLimitKbps`；联动 `JobInfo.NETWORK_TYPE_UNMETERED` 与 `AndroidDownloadNetworkPolicy`（计费网络下不领新任务，并在下载页提示）。
9. ~~**入队/开跑前缺少磁盘空间预检**~~ ✅ 已在 Slice C 完成
   - `DefaultDownloadRepository.ensureEnoughSpace()` 在已知文件大小且可用空间不足（含 50 MB 安全余量）时抛出 `InsufficientStorageException`，避免写满磁盘。
10. ~~**直链单文件/分片下载缺少自动重试与网络切换退避**~~ ✅ 已在 Slice C 完成
    - 新增 `DownloadRetryPolicy`（3 次指数退避：500 / 1000 / 2000 ms），仅对瞬时 `IOException` 重试，跳过 `400/401/403/404/405/410/416`、空间不足与取消；同时接入 `DefaultDownloadRepository` 与 `MultiPartDownloadRunner`。
11. **全局限速、下载设置面板与真机回归矩阵**
    - [x] 全局下载限速 `DownloadRateLimiter`（`0` 不限速，支持 1 / 2 / 5 / 10 MB/s），接入单流、多分片与 HLS 引擎。
    - [x] 新增 `DownloadSettingsSheet`（下载页右上角齿轮按钮直达）：仅 Wi-Fi 下载、同时下载任务数、全局下载限速、剩余可用空间（通知权限改由未授权且有活跃任务时的列表顶部轻量提示条引导）。
    - [x] 已清理 `DefaultDownloadRepositoryTest.kt:609` 预存冗余 `.toLong()` 警告。
    - [ ] 待真机回归矩阵覆盖：弱网断连、飞行模式恢复、进程被杀重启、低存储、Android 13/14/15/16+ 后台限制及 Task Manager 强停。

---

## 3. 推进切片状态

1. **Slice A — 通知权限与 UIDT Job 修正**（已完成，待提交/真机验证）
   - [x] 在首次触发下载时申请 `POST_NOTIFICATIONS`（不打扰冷启动）。
   - [x] 修复 `DownloadJobService.updateTransferredNetworkBytes()` 统计口径，仅计本次 Job 增量/活跃任务。
   - [x] 通知点击直达下载页（Activity action 路由至 `Screen.Downloads`）。
2. **Slice B — 通知栏多任务与交互升级**（已完成，待提交/真机验证）
   - [x] 多任务并发汇总（正在下载 N 个、总进度、聚合速度/ETA）。
   - [x] 增加暂停/全部暂停动作（`PendingIntent` → `DownloadActionReceiver`）。
   - [x] 发送独立的完成/失败汇总通知（不随前台服务退出而消失）。
3. **Slice C — 策略、下载设置与健壮性补齐**（已完成，待提交/真机验证）
   - [x] 设置项增加「仅 Wi-Fi 下载」「同时下载任务数」「全局下载限速」及 `DownloadSettingsSheet` 面板（未授权且有活跃任务时在下载页顶部显示可关闭的「去开启」引导条）。
   - [x] 开跑前基于 `measureAvailableBytes()` 做空间预检（含 50 MB 余量）。
   - [x] 为直链/分片下载补充有限次瞬时网络错误退避重试，并处理 `scheduleUserInitiatedJob()` 返回 `RESULT_FAILURE` 的兜底与 UI 提示。
