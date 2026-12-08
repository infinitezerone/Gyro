# Home Features, Coordinators & Navigation 3

## Module Ego Graph

<!-- GENERATED:EGO_HOME_NAV:START -->
_Only direct edges touching `Subsystem Focus` are shown; see [README.md](README.md) for the full module graph._

```mermaid
flowchart LR
  subgraph sg_callers["Callers (→ Focus)"]
    mod_app[":app"]
    mod_feature_player[":feature:player"]
    mod_feature_remote[":feature:remote"]
    mod_feature_settings[":feature:settings"]
  end
  subgraph sg_focus["Subsystem Focus"]
    mod_core_navigation[":core:navigation"]
    mod_feature_home[":feature:home"]
  end
  subgraph sg_deps["Direct Dependencies (Focus →)"]
    mod_core_data[":core:data"]
    mod_core_designsystem[":core:designsystem"]
    mod_core_domain[":core:domain"]
    mod_core_model[":core:model"]
  end
  mod_app --> mod_core_navigation
  mod_app --> mod_feature_home
  mod_core_navigation -. api .-> mod_core_model
  mod_feature_home --> mod_core_data
  mod_feature_home --> mod_core_designsystem
  mod_feature_home --> mod_core_domain
  mod_feature_home --> mod_core_model
  mod_feature_home --> mod_core_navigation
  mod_feature_player --> mod_core_navigation
  mod_feature_remote --> mod_core_navigation
  mod_feature_settings --> mod_core_navigation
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
| `Screen.Home` | — | Home list | `CollectionDetail`, `FolderDetail`, `FolderManagement`, `History`, `Player`, `RemoteBrowser`, `RemoteSourceEditor`, `Search`, `Settings` |
| `Screen.RemoteBrowser` | `val sourceId: String, val initialPath: String? = null` | Home detail | `Player`, `RemoteSourceEditor` |
| `Screen.RemoteSourceEditor` | `val sourceId: String? = null` | Home detail | `RemoteBrowser` |
| `Screen.History` | — | Home detail | `FolderDetail`, `Player`, `RemoteBrowser` |
| `Screen.FolderDetail` | `val folderId: FolderId? = null` | Home detail | `Player`, `Search` |
| `Screen.CollectionDetail` | `val folderId: String, val title: String` | Home detail | `Player`, `RemoteBrowser` |
| `Screen.Player` | `val uri: Uri` | Fullscreen | `OnlineSubtitleSources`, `Settings` |
| `Screen.Search` | `val initialFolder: FolderId? = null` | Fullscreen | `FolderDetail`, `Player` |
| `Screen.Settings` | — | Settings list | `AudioSettings`, `FolderManagement`, `GestureSettings`, `MpvConfigEditor`, `SubtitleSettings`, `VideoRenderingSettings` |
| `Screen.FolderManagement` | — | Home / Settings detail | — |
| `Screen.MpvConfigEditor` | — | Settings detail | — |
| `Screen.GestureSettings` | — | Settings detail | — |
| `Screen.VideoRenderingSettings` | — | Settings detail | `MpvConfigEditor` |
| `Screen.AudioSettings` | — | Settings detail | `MpvConfigEditor` |
| `Screen.SubtitleSettings` | — | Settings detail | `MpvConfigEditor`, `OnlineSubtitleSources`, `SubtitleFonts` |
| `Screen.SubtitleFonts` | — | Settings detail | — |
| `Screen.OnlineSubtitleSources` | — | Settings detail | — |
<!-- GENERATED:NAV_ROUTES:END -->

## Home Tab ViewModels & `FolderId` Boundary

<!-- SYMBOLS: feature/home/src/main/kotlin/dev/gyro/feature/home/LocalLibraryViewModel.kt::LocalLibraryViewModel,LocalLibraryUiState -->
<!-- SYMBOLS: feature/home/src/main/kotlin/dev/gyro/feature/home/NetworkSourcesViewModel.kt::NetworkSourcesViewModel,ResolvedStreamMedia -->
<!-- SYMBOLS: feature/home/src/main/kotlin/dev/gyro/feature/home/FavoritesViewModel.kt::FavoritesViewModel,FavoritesUiState -->
<!-- SYMBOLS: feature/home/src/main/kotlin/dev/gyro/feature/home/HistoryViewModel.kt::HistoryViewModel -->
<!-- SYMBOLS: core/domain/src/main/kotlin/dev/gyro/core/domain/usecase/ManageMediaItemActionsUseCase.kt::ManageMediaItemActionsUseCase,MediaItemActionOutcome -->
<!-- SYMBOLS: core/model/src/main/kotlin/dev/gyro/core/model/FolderId.kt::FolderId,FolderIdSerializer -->
```mermaid
flowchart LR
  subgraph sg_tabs["Per-Tab & Screen ViewModels"]
    Home["HomeScreen"] --> LocalVM["LocalLibraryViewModel"]
    Home --> NetVM["NetworkSourcesViewModel"]
    Home --> FavVM["FavoritesViewModel"]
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
