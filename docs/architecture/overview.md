# Gyro Project Overview (Auto-Generated)

> 单页全局雷达：打开这一页即可看清项目当前的**模块体量、超大文件、现行决策规格、待办余量、后台组件、权限和全部设置项**。
> 所有表格均由 [`scripts/sync_architecture_diagrams.py`](../../scripts/sync_architecture_diagrams.py) 确定性抽取，并由 `jj_guard.py check` 与 CI 自动校验防漂移。

<!-- GENERATED:PROJECT_OVERVIEW:START -->
### 模块体量与健康度

| 模块 | 层级 | 主源文件 | 主代码行 | 测试文件 | 最大文件（行） |
| --- | --- | ---: | ---: | ---: | --- |
| `:app` | App Shell | 23 | 5,302 | 8 | `GyroNavDisplay.kt (986)` ⚠ |
| `:feature:library` | Feature | 9 | 3,053 | 5 | `LocalLibraryScreen.kt (836)` ⚠ |
| `:feature:remote` | Feature | 16 | 6,841 | 6 | `NetworkSourcesScreen.kt (782)` |
| `:feature:playlist` | Feature | 6 | 3,084 | 2 | `CollectionDetailScreen.kt (1047)` ⚠ |
| `:feature:history` | Feature | 5 | 954 | 2 | `RecentTab.kt (345)` |
| `:feature:search` | Feature | 2 | 1,059 | 1 | `SearchScreen.kt (674)` |
| `:feature:downloads` | Feature | 10 | 3,806 | 2 | `DownloadsItemCards.kt (929)` ⚠ |
| `:feature:browser` | Feature | 27 | 9,744 | 3 | `BrowserSnifferBridge.kt (845)` ⚠ |
| `:feature:player` | Feature | 107 | 28,258 | 60 | `PlayerScreen.kt (1147)` ⚠ |
| `:feature:settings` | Feature | 36 | 12,371 | 11 | `AiSubtitleSettingsSheets.kt (938)` ⚠ |
| `:core:domain` | Domain & Engine | 13 | 846 | 3 | `ObserveMediaFeedUseCase.kt (195)` |
| `:core:playback` | Domain & Engine | 29 | 4,191 | 11 | `MediaLoadOrchestrator.kt (645)` |
| `:core:aisubtitle` | Domain & Engine | 16 | 4,519 | 15 | `LiveSubtitleOrchestrator.kt (698)` |
| `:core:engine` | Domain & Engine | 40 | 9,397 | 41 | `GyroPlayerEngine.kt (931)` ⚠ |
| `:core:engine-api` | Domain & Engine | 24 | 1,266 | 2 | `PlayerEngine.kt (221)` |
| `:core:ai-runtime` | Domain & Engine | 3 | 733 | 1 | `SherpaOnnxSpeechRuntime.kt (572)` |
| `:core:navigation` | Domain & Engine | 1 | 183 | 1 | `Screen.kt (183)` |
| `:core:data` | Data | 95 | 16,073 | 43 | `DefaultDownloadRepository.kt (1029)` ⚠ |
| `:core:network` | Data | 38 | 7,196 | 22 | `CastMediaServer.kt (619)` |
| `:core:database` | Data | 26 | 1,489 | 1 | `GyroDatabase.kt (284)` |
| `:core:datastore` | Data | 5 | 219 | 1 | `DataStoreModule.kt (57)` |
| `:core:designsystem` | Foundation | 46 | 10,913 | 7 | `GyroSettingComponents.kt (1296)` ⚠ |
| `:core:ui` | Foundation | 24 | 4,554 | 8 | `VideoThumbnail.kt (401)` |
| `:core:common` | Foundation | 10 | 641 | 3 | `MediaPermissions.kt (213)` |
| `:core:model` | Foundation | 60 | 6,585 | 34 | `AiSubtitleModels.kt (666)` |
| `:core:testing` | Foundation | 10 | 848 | 1 | `FakeMpvNativeBridge.kt (481)` |
| `crates/gyro-engine` | Native | 21 | 14,373 | - | `jni.rs (1623)` |
| **合计** | - | **702** | **158,498** | **294** | `⚠` 表示单文件 ≥ 800 行 |

### 现行决策与踩坑规格（`docs/features/`）

| 文档 | 标题 | 引用路径校验 |
| --- | --- | --- |
| [`gallery-thumbnails.md`](../features/gallery-thumbnails.md) | Gallery & Video Thumbnails 决策、约束与不变量 | ✓ 11 个路径存在 |
| [`local-library.md`](../features/local-library.md) | Local Library, Permissions & Local Playlists | ✓ 0 个路径存在 |
| [`offline-downloads.md`](../features/offline-downloads.md) | Offline Downloads 决策、约束与不变量 | ✓ 6 个路径存在 |

### 待办文件雷达（`docs/*_todo.md`）

| 文件 | 未完成 `- [ ]` | 已完成 `- [x]` |
| --- | ---: | ---: |
| [`ai_live_subtitles_todo.md`](../ai_live_subtitles_todo.md) | 9 | 31 |
| [`download_audit_todo.md`](../download_audit_todo.md) | 1 | 12 |

### 后台组件与权限（`AndroidManifest.xml`）

- **权限（15）**：`INTERNET` · `CHANGE_WIFI_MULTICAST_STATE` · `ACCESS_LOCAL_NETWORK` · `VIBRATE` · `ACCESS_NETWORK_STATE` · `READ_EXTERNAL_STORAGE` · `READ_MEDIA_VIDEO` · `READ_MEDIA_VISUAL_USER_SELECTED` · `READ_MEDIA_AUDIO` · `FOREGROUND_SERVICE` · `FOREGROUND_SERVICE_MEDIA_PLAYBACK` · `FOREGROUND_SERVICE_DATA_SYNC` · `RUN_USER_INITIATED_JOBS` · `POST_NOTIFICATIONS` · `POST_PROMOTED_NOTIFICATIONS`

| 类型 | 组件 | 属性 |
| --- | --- | --- |
| Service | `AppLocalesMetadataHolderService` | `exported=false` |
| Service | `PlaybackService` | `fgs=mediaPlayback, exported=true` |
| Service | `DownloadService` | `fgs=dataSync, exported=false` |
| Service | `DownloadJobService` | `perm=BIND_JOB_SERVICE, exported=false` |
| Service | `ModelDownloadService` | `fgs=dataSync, exported=false` |
| Service | `ModelDownloadJobService` | `perm=BIND_JOB_SERVICE, exported=false` |
| Receiver | `DownloadActionReceiver` | `exported=false` |

### 用户设置项（`UserSettings`，共 85 项）

| 设置项 | 类型 | 默认值 |
| --- | --- | --- |
| `themeMode` | `ThemeMode` | `ThemeMode.SYSTEM` |
| `dynamicColor` | `Boolean` | `false` |
| `expressiveUi` | `Boolean` | `false` |
| `autoResume` | `Boolean` | `true` |
| `autoPip` | `Boolean` | `true` |
| `playbackOrientation` | `String` | `"by_video"` |
| `backgroundAudio` | `Boolean` | `false` |
| `screenshotIncludeSubtitles` | `Boolean` | `true` |
| `seekStepSeconds` | `Int` | `10` |
| `defaultHwdec` | `String` | `HWDEC_HARDWARE` |
| `hdrOutputMode` | `String` | `HDR_OUTPUT_AUTO` |
| `toneMappingAlgorithm` | `String` | `TONE_MAPPING_AUTO` |
| `gamutMappingMode` | `String` | `GAMUT_MAPPING_AUTO` |
| `inverseToneMapping` | `Boolean` | `false` |
| `highQualityRendering` | `Boolean` | `false` |
| `ambientMode` | `Boolean` | `false` |
| `interpolation` | `Boolean` | `false` |
| `renderBackend` | `String` | `RENDER_BACKEND_GPU` |
| `audioPassthrough` | `Boolean` | `false` |
| `stereoDownmix` | `Boolean` | `false` |
| `audioNormalizeDownmix` | `Boolean` | `false` |
| `dialogueBoost` | `Boolean` | `false` |
| `headphoneCrossfeed` | `Boolean` | `false` |
| `audioChannelMode` | `String` | `AUDIO_CHANNEL_MODE_STEREO` |
| `equalizerGains` | `List<Double>` | `emptyList()` |
| `preferredAudioLanguages` | `String` | `""` |
| `subAutoLoad` | `Boolean` | `true` |
| `preferredSubtitleLanguages` | `String` | `""` |
| `subtitleScale` | `Double` | `1.0` |
| `subtitlePositionPercent` | `Long` | `100L` |
| `secondarySubtitlePositionPercent` | `Long` | `0L` |
| `subAssOverrideMode` | `String` | `SUB_ASS_OVERRIDE_RESPECT` |
| `subtitleCodepage` | `String` | `SUBTITLE_CODEPAGE_AUTO` |
| `subtitleColor` | `String` | `SUBTITLE_COLOR_WHITE` |
| `subtitleBorderSize` | `Double` | `SUBTITLE_BORDER_SIZE_DEFAULT` |
| `subtitleBackColor` | `String` | `SUBTITLE_BACK_COLOR_TRANSPARENT` |
| `subtitleFontFamily` | `String` | `""` |
| `debandStrength` | `String` | `"off"` |
| `deinterlace` | `Boolean` | `false` |
| `nightMode` | `Boolean` | `false` |
| `gesturesEnabled` | `Boolean` | `true` |
| `gestureConfig` | `PlayerGestureConfig` | `PlayerGestureConfig()` |
| `skipIntroSeconds` | `Int` | `0` |
| `skipOutroSeconds` | `Int` | `0` |
| `autoSkipIntroOutro` | `Boolean` | `false` |
| `playlistRepeatMode` | `String` | `""` |
| `hiddenFolders` | `Set<FolderId>` | `emptySet()` |
| `recentSearchQueries` | `List<String>` | `emptyList()` |
| `onlineSubtitleSources` | `Map<String, OnlineSubtitleSourceConfig>` | `emptyMap()` |
| `customOnlineSubtitleSources` | `List<CustomOnlineSubtitleSource>` | `emptyList()` |
| `subtitleStylePresets` | `List<SubtitleStylePreset>` | `emptyList()` |
| `aiSubtitle` | `AiSubtitleSettings` | `AiSubtitleSettings()` |
| `localFolderViewMode` | `String` | `VIEW_MODE_GRID` |
| `localFolderSortOrder` | `String` | `"NAME_ASC"` |
| `folderDetailViewMode` | `String` | `VIEW_MODE_LIST` |
| `folderDetailSortOrder` | `String` | `"DATE_MODIFIED_DESC"` |
| `networkSourceViewMode` | `String` | `VIEW_MODE_GRID` |
| `networkSourceSortOrder` | `String` | `"NAME_ASC"` |
| `remoteBrowserViewMode` | `String` | `VIEW_MODE_LIST` |
| `remoteBrowserSortOrder` | `String` | `"NAME_ASC"` |
| `playlistViewMode` | `String` | `VIEW_MODE_LIST` |
| `playlistSortOrder` | `String` | `"CREATED_AT_DESC"` |
| `collectionDetailViewMode` | `String` | `VIEW_MODE_LIST` |
| `collectionDetailSortOrder` | `String` | `"CREATED_AT_DESC"` |
| `subtitleFontsSortOrder` | `String` | `"NAME_ASC"` |
| `danmakuEnabled` | `Boolean` | `false` |
| `danmakuConfig` | `DanmakuConfig` | `DanmakuConfig()` |
| `danmakuDisplay` | `DanmakuDisplaySettings` | `DanmakuDisplaySettings()` |
| `downloadWifiOnly` | `Boolean` | `false` |
| `downloadAutoResume` | `Boolean` | `true` |
| `downloadMaxConcurrentTasks` | `Int` | `DEFAULT_DOWNLOAD_MAX_CONCURRENT_TASKS` |
| `downloadSpeedLimitKbps` | `Int` | `0` |
| `browserBottomAddressBar` | `Boolean` | `true` |
| `browserImmersiveScrollHide` | `Boolean` | `false` |
| `browserSearchEngine` | `String` | `"google"` |
| `browserDesktopModeByDefault` | `Boolean` | `false` |
| `browserRestoreSession` | `Boolean` | `false` |
| `browserAdBlockEnabled` | `Boolean` | `true` |
| `browserBlockThirdPartyCookies` | `Boolean` | `true` |
| `browserBlockMixedContent` | `Boolean` | `false` |
| `browserAutoDarkening` | `Boolean` | `false` |
| `browserInterceptDirectMedia` | `Boolean` | `true` |
| `browserSnifferBlockedHosts` | `Set<String>` | `emptySet()` |
| `verboseLogging` | `Boolean` | `false` |
| `developerOptionsEnabled` | `Boolean` | `false` |
<!-- GENERATED:PROJECT_OVERVIEW:END -->
