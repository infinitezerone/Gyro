# Home Features, Coordinators & Navigation 3

## Module Ego Graph

<!-- GENERATED:EGO_HOME_NAV:START -->
_Only direct edges touching `Subsystem Focus` are shown; see [README.md](README.md) for the layer overview and the per-feature dependency matrix._

```mermaid
flowchart LR
  subgraph sg_callers["Callers (→ Focus)"]
    mod_app[":app"]
  end
  subgraph sg_focus["Subsystem Focus"]
    mod_core_navigation[":core:navigation"]
    mod_feature_downloads[":feature:downloads"]
    mod_feature_history[":feature:history"]
    mod_feature_library[":feature:library"]
    mod_feature_playlist[":feature:playlist"]
    mod_feature_remote[":feature:remote"]
    mod_feature_search[":feature:search"]
  end
  subgraph sg_deps["Direct Dependencies (Focus →)"]
    mod_core_data[":core:data"]
    mod_core_designsystem[":core:designsystem"]
    mod_core_domain[":core:domain"]
    mod_core_model[":core:model"]
    mod_core_ui[":core:ui"]
  end
  mod_app --> mod_core_navigation
  mod_app --> mod_feature_downloads
  mod_app --> mod_feature_history
  mod_app --> mod_feature_library
  mod_app --> mod_feature_playlist
  mod_app --> mod_feature_remote
  mod_app --> mod_feature_search
  mod_core_navigation -. api .-> mod_core_model
  mod_feature_downloads --> mod_core_data
  mod_feature_downloads --> mod_core_designsystem
  mod_feature_downloads --> mod_core_model
  mod_feature_downloads --> mod_core_ui
  mod_feature_history --> mod_core_data
  mod_feature_history --> mod_core_designsystem
  mod_feature_history --> mod_core_domain
  mod_feature_history --> mod_core_model
  mod_feature_history --> mod_core_ui
  mod_feature_library --> mod_core_data
  mod_feature_library --> mod_core_designsystem
  mod_feature_library --> mod_core_domain
  mod_feature_library --> mod_core_model
  mod_feature_library --> mod_core_ui
  mod_feature_playlist --> mod_core_data
  mod_feature_playlist --> mod_core_designsystem
  mod_feature_playlist --> mod_core_model
  mod_feature_playlist --> mod_core_ui
  mod_feature_remote --> mod_core_data
  mod_feature_remote --> mod_core_designsystem
  mod_feature_remote --> mod_core_domain
  mod_feature_remote --> mod_core_model
  mod_feature_remote --> mod_core_ui
  mod_feature_search --> mod_core_data
  mod_feature_search --> mod_core_designsystem
  mod_feature_search --> mod_core_domain
  mod_feature_search --> mod_core_model
  mod_feature_search --> mod_core_ui
```
<!-- GENERATED:EGO_HOME_NAV:END -->

## Navigation 3 Architecture & Route Contracts

<!-- SYMBOLS: app/src/main/kotlin/dev/gyro/player/navigation/GyroAppState.kt::GyroAppState,clearHomeDetail,openOnlineSubtitleSourcesFromPlayer -->
<!-- SYMBOLS: app/src/main/kotlin/dev/gyro/player/navigation/GyroListDetailScene.kt::GyroListDetailSceneStrategy -->
<!-- SYMBOLS: app/src/main/kotlin/dev/gyro/player/navigation/GyroNavDisplay.kt::GyroNavDisplay -->
```mermaid
flowchart TB
  subgraph sg_entries["Entry & Backstack Rules"]
    direction LR
    Launcher(["App Launcher"]) -->|"stack: [Home]"| State["GyroAppState (NavBackStack)"]
    External(["External VIEW / SEND Intent"]) -->|"stack: [Player] (Back exits app)"| State
  end

  State --> Scene["GyroListDetailSceneStrategy (Expanded >= 840dp)"]

  subgraph sg_scenes["Scene Layout Roles"]
    direction LR
    HomePane["GROUP_HOME Two-Pane\nHome (left) + Home details (right)\nTab switch -> clearHomeDetail"]
    SettingsPane["GROUP_SETTINGS Two-Pane\nSettings (left) + Settings details (right)\nPlayer shortcut inserts Settings"]
    FullscreenPane["Single-Pane Fullscreen\nPlayer (SingleTop) · Search"]
  end

  Scene --> HomePane
  Scene --> SettingsPane
  Scene --> FullscreenPane
```

### Route Contract Table

<!-- GENERATED:NAV_ROUTES:START -->
| Route (`Screen`) | Parameters | Two-Pane Role | Navigates To |
|---|---|---|---|
| `Screen.Local` | — | Home list | `Downloads`, `FolderDetail`, `FolderManagement`, `History`, `LocalPlaylists`, `Player`, `Settings` |
| `Screen.Network` | — | Home list | `Browser`, `Downloads`, `History`, `Player`, `RemoteBrowser`, `RemoteSourceEditor`, `Settings` |
| `Screen.Playlist` | — | Home list | `CollectionDetail`, `Downloads`, `History`, `Player`, `RemoteBrowser`, `Settings` |
| `Screen.RemoteBrowser` | `val sourceId: String, val initialPath: String? = null` | Home detail | `Player`, `RemoteSourceEditor` |
| `Screen.History` | `val initialFilter: HistoryPlaybackFilter = HistoryPlaybackFilter.ALL` | Home detail | `FolderDetail`, `Player`, `RemoteBrowser` |
| `Screen.BrowserHistory` | — | Home detail | — |
| `Screen.Browser` | `val initialUrl: String? = null` | Home detail | `Player` |
| `Screen.LocalPlaylists` | — | Home detail | `CollectionDetail`, `Player` |
| `Screen.FolderDetail` | `val folderId: FolderId? = null` | Home detail | `Player` |
| `Screen.CollectionDetail` | `val folderId: String, val title: String` | Home detail | `Player`, `RemoteBrowser` |
| `Screen.Player` | `val uri: Uri` | Fullscreen | `OnlineSubtitleSources`, `Settings` |
| `Screen.Search` | `val initialFolder: FolderId? = null, val scope: SearchScope = SearchScope.LOCAL` | Fullscreen | `CollectionDetail`, `FolderDetail`, `Player`, `RemoteBrowser` |
| `Screen.Settings` | — | Settings list | `About`, `AudioSettings`, `BackupRestore`, `DanmakuSettings`, `DebugMenu`, `Diagnostics`, `Downloads`, `FolderManagement`, `GestureSettings`, `StorageManagement`, `SubtitleSettings`, `VideoRenderingSettings` |
| `Screen.FolderManagement` | — | Home / Settings detail | — |
| `Screen.RemoteSourceEditor` | `val sourceId: String? = null, val initialType: RemoteSourceType? = null, val browseAfterSave: Boolean = true` | Home / Settings detail | `RemoteBrowser` |
| `Screen.Downloads` | — | Home / Settings detail | `Player` |
| `Screen.StorageManagement` | — | Settings detail | `Downloads` |
| `Screen.BackupRestore` | — | Settings detail | `RemoteSourceEditor` |
| `Screen.About` | — | Settings detail | `Diagnostics` |
| `Screen.Diagnostics` | — | Settings detail | — |
| `Screen.DebugMenu` | — | Settings detail | `MpvConfigEditor` |
| `Screen.MpvConfigEditor` | — | Settings detail | — |
| `Screen.GestureSettings` | — | Settings detail | — |
| `Screen.VideoRenderingSettings` | — | Settings detail | `MpvConfigEditor` |
| `Screen.AudioSettings` | — | Settings detail | `MpvConfigEditor` |
| `Screen.SubtitleSettings` | — | Settings detail | `MpvConfigEditor`, `OnlineSubtitleSources`, `SubtitleFonts` |
| `Screen.DanmakuSettings` | — | Settings detail | — |
| `Screen.SubtitleFonts` | — | Settings detail | — |
| `Screen.OnlineSubtitleSources` | — | Settings detail | — |
| `Screen.AiSubtitleSettings` | — | Settings detail | — |
<!-- GENERATED:NAV_ROUTES:END -->

## Search Scopes

搜索域由入口锁定，页面内不提供切换器：首页「本地」Tab 和「播单」Tab 各进各的域，文件夹详情页进入的是该目录内部的本地搜索。网络 Tab 不设搜索入口，远程内容的搜索由 `RemoteBrowserScreen` 的「当前目录搜索」承担。

| 入口 | `SearchScope` | 结果来源 |
|---|---|---|
| 首页「本地」Tab | `LOCAL` | `ObserveMediaFeedUseCase`（目录命中 + 视频命中，带分页与播放进度） |
| 文件夹详情页 | `LOCAL` + `initialFolder` | 同上，但预选该目录作为检索范围 |
| 首页「播单」Tab | `PLAYLIST` | `FavoritesRepository.observeAll()` 中的目录与条目 |

`SearchViewModel` 只订阅本域的数据源（`PLAYLIST` 域不会创建 `MediaFeedQueryState`），
结果通过 `SearchResults` 的两种分支返回，所以不存在跨源融合排序的问题。首页顶栏不再持有内联
搜索态：放大镜只是把当前 Tab 映射成 `SearchScope` 后压栈 `Screen.Search`。

## Home Tab ViewModels & `FolderId` Boundary

<!-- SYMBOLS: feature/library/src/main/kotlin/dev/gyro/feature/library/LocalLibraryViewModel.kt::LocalLibraryViewModel,LocalLibraryUiState -->
<!-- SYMBOLS: feature/remote/src/main/kotlin/dev/gyro/feature/remote/NetworkSourcesViewModel.kt::NetworkSourcesViewModel,ResolvedStreamMedia -->
<!-- SYMBOLS: feature/playlist/src/main/kotlin/dev/gyro/feature/playlist/FavoritesViewModel.kt::FavoritesViewModel,FavoritesUiState -->
<!-- SYMBOLS: feature/history/src/main/kotlin/dev/gyro/feature/history/HistoryViewModel.kt::HistoryViewModel -->
<!-- SYMBOLS: core/domain/src/main/kotlin/dev/gyro/core/domain/usecase/ManageMediaItemActionsUseCase.kt::ManageMediaItemActionsUseCase,MediaItemActionOutcome -->
<!-- SYMBOLS: core/model/src/main/kotlin/dev/gyro/core/model/FolderId.kt::FolderId,FolderIdSerializer -->
```mermaid
flowchart LR
  subgraph sg_tabs["Per-Tab & Screen ViewModels"]
    HomeLocal["LocalLibraryRoute"] --> LocalVM["LocalLibraryViewModel"]
    HomeNetwork["NetworkSourcesRoute"] --> NetVM["NetworkSourcesViewModel"]
    HomePlaylist["PlaylistRoute"] --> FavVM["FavoritesViewModel"]
    History["HistoryScreen"] --> HistVM["HistoryViewModel"]
    NetVM --> Actions["ManageMediaItemActionsUseCase"]
    HistVM --> Actions
    FolderVM["FolderDetailViewModel"] --> Actions
    SearchVM["SearchViewModel"] --> Actions
    Actions -->|"MediaItemActionOutcome"| Feedback["handleMediaItemActionOutcome (Snackbar / Delete consent)"]
  end

  subgraph sg_folder_id["FolderId Strong-Type Boundary"]
    FolderId["FolderId (@Serializable String JSON compat)"]
    FolderId --> Nav["Screen.FolderDetail / Screen.Search"]
    FolderId --> Settings["UserSettings.hiddenFolders & SettingsRepository"]
    FolderId --> Domain["ObserveMediaFeedUseCase & GetPlaybackQueueUseCase"]
  end
```
