# Local Library, Permissions & Local Playlists

> 维护本地媒体库扫描、Android 分区存储权限模型与本地播单发现的**跨层不变量**、**产品语义**和**Why Not 决策**。

## 权威入口

| 职责 | 入口 |
| :--- | :--- |
| 本地首页 UI 与虚拟目录 | [LocalLibraryScreen.kt](../../feature/library/src/main/kotlin/dev/gyro/feature/library/LocalLibraryScreen.kt) |
| 本地播单二级列表页 | [LocalPlaylistsScreen.kt](../../feature/library/src/main/kotlin/dev/gyro/feature/library/LocalPlaylistsScreen.kt) |
| 本地状态、权限刷新与播单动作 | [LocalLibraryViewModel.kt](../../feature/library/src/main/kotlin/dev/gyro/feature/library/LocalLibraryViewModel.kt) |
| MediaStore / SAF 视频库仓储 | [DefaultMediaRepository.kt](../../core/data/src/main/kotlin/dev/gyro/core/data/repository/DefaultMediaRepository.kt) |
| 本地播单扫描与删除 | [DefaultM3uImportRepository.kt](../../core/data/src/main/kotlin/dev/gyro/core/data/repository/DefaultM3uImportRepository.kt) |
| 权限快照与 API 分级契约 | [MediaPermissions.kt](../../core/common/src/main/kotlin/dev/gyro/core/common/permission/MediaPermissions.kt) |

## 跨层不变量与产品语义

1. **MediaStore 与 SAF 写时解耦、读时去重**：`DefaultMediaRepository` 独立写入 MediaStore 与 SAF 目录，由 `MediaItemDao` 在读取时用 SQL `NOT EXISTS` 去重；撤销 `READ_MEDIA_VIDEO` 后不会残留“被去重隐藏”的 SAF 文件夹。
2. **播单权限随媒体权限一并申请，但视频浏览不依赖音频权限**：Android 13+ 的 `requiredMediaPermissions()` 必须同时包含 `READ_MEDIA_AUDIO`（由 `MediaPermissionTrackerTest` 单测强约束），而 `readMediaPermission()` 仅以视频权限为准——用户拒绝音频权限时视频库仍可正常使用。
3. **「本地」页三大虚拟目录**：
   - `全部视频`：汇总当前可见的视频条目；
   - `离线下载`（`home_offline_downloads_title`）：刻意不叫「下载」，避免与系统公共目录 `Download/` 混淆；
   - `播单`（`Screen.LocalPlaylists`）：自动汇总设备上扫描到的 `.m3u` / `.m3u8` / `.pls`（`MediaStore.Files` `MEDIA_TYPE_PLAYLIST` + SAF 递归深度 `<= 3`），支持查看、播放、保存到合集或从设备删除。

## Why Not 决策

- **为什么不在 MediaStore 自动扫描 `.xspf` / `.txt` 播单？** Android 11+ Scoped Storage 仅把 `.m3u` / `.m3u8` / `.pls` / `.wpl` 归类为 `MEDIA_TYPE_PLAYLIST`，`.xspf` 和 `.txt` 不会暴露给 `READ_MEDIA_AUDIO`；若后续需要自动扫描 `.xspf`，可在已授权 SAF 目录分支单独放开后缀。
- **为什么不申请 `MANAGE_EXTERNAL_STORAGE` 全盘文件权限？** Google Play 对普通视频播放器严格限制该权限；标准媒体权限 + SAF 授权目录即可满足绝大多数场景。
- **为什么本地播单不放在「合集」Tab？** 「合集」Tab 管理应用内虚拟收藏夹与多选编辑，设备上的播单文件具有系统文件删除与路径语义，放在「本地」Tab 操作逻辑更统一。
