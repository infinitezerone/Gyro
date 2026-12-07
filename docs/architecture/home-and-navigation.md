# Home Features, Coordinators & Navigation 3

## Module Ego Graph

<!-- GENERATED:EGO_HOME_NAV:START -->
```mermaid
flowchart LR
  subgraph sg_focus["Subsystem Focus"]
    mod_core_navigation[":core:navigation"]
    mod_feature_home[":feature:home"]
  end
  mod_app[":app"]
  mod_core_data[":core:data"]
  mod_core_designsystem[":core:designsystem"]
  mod_core_domain[":core:domain"]
  mod_core_model[":core:model"]
  mod_feature_player[":feature:player"]
  mod_feature_remote[":feature:remote"]
  mod_feature_settings[":feature:settings"]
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

## Navigation 3 Route Graph

<!-- GENERATED:NAV_ROUTES:START -->
```mermaid
flowchart LR
  NavHost["GyroNavDisplay (Navigation 3)"]
  route_Home["Screen.Home"]
  NavHost --> route_Home
  route_Player["Screen.Player"]
  NavHost --> route_Player
  route_Settings["Screen.Settings"]
  NavHost --> route_Settings
  route_FolderManagement["Screen.FolderManagement"]
  NavHost --> route_FolderManagement
  route_MpvConfigEditor["Screen.MpvConfigEditor"]
  NavHost --> route_MpvConfigEditor
  route_GestureSettings["Screen.GestureSettings"]
  NavHost --> route_GestureSettings
  route_VideoRenderingSettings["Screen.VideoRenderingSettings"]
  NavHost --> route_VideoRenderingSettings
  route_AudioSettings["Screen.AudioSettings"]
  NavHost --> route_AudioSettings
  route_SubtitleSettings["Screen.SubtitleSettings"]
  NavHost --> route_SubtitleSettings
  route_SubtitleFonts["Screen.SubtitleFonts"]
  NavHost --> route_SubtitleFonts
  route_OnlineSubtitleSources["Screen.OnlineSubtitleSources"]
  NavHost --> route_OnlineSubtitleSources
  route_RemoteBrowser["Screen.RemoteBrowser"]
  NavHost --> route_RemoteBrowser
  route_RemoteSourceEditor["Screen.RemoteSourceEditor"]
  NavHost --> route_RemoteSourceEditor
  route_History["Screen.History"]
  NavHost --> route_History
  route_FolderDetail["Screen.FolderDetail"]
  NavHost --> route_FolderDetail
  route_Search["Screen.Search"]
  NavHost --> route_Search
  route_CollectionDetail["Screen.CollectionDetail"]
  NavHost --> route_CollectionDetail
```

| Route (`Screen`) | Parameters | Registered in `GyroNavDisplay` |
|---|---|---|
| `Screen.Home` | — | Yes |
| `Screen.Player` | `val uri: Uri` | Yes |
| `Screen.Settings` | — | Yes |
| `Screen.FolderManagement` | — | Yes |
| `Screen.MpvConfigEditor` | — | Yes |
| `Screen.GestureSettings` | — | Yes |
| `Screen.VideoRenderingSettings` | — | Yes |
| `Screen.AudioSettings` | — | Yes |
| `Screen.SubtitleSettings` | — | Yes |
| `Screen.SubtitleFonts` | — | Yes |
| `Screen.OnlineSubtitleSources` | — | Yes |
| `Screen.RemoteBrowser` | `val sourceId: String, val initialPath: String? = null` | Yes |
| `Screen.RemoteSourceEditor` | `val sourceId: String? = null` | Yes |
| `Screen.History` | — | Yes |
| `Screen.FolderDetail` | `val folderId: FolderId? = null` | Yes |
| `Screen.Search` | `val initialFolder: FolderId? = null` | Yes |
| `Screen.CollectionDetail` | `val folderId: String, val title: String` | Yes |
<!-- GENERATED:NAV_ROUTES:END -->

## Home Coordinator Architecture & `FolderId` Boundary

<!-- SYMBOLS: feature/home/src/main/kotlin/dev/gyro/feature/home/HomeViewModel.kt::HomeViewModel,HomeUiState -->
<!-- SYMBOLS: feature/home/src/main/kotlin/dev/gyro/feature/home/HomeLibraryCoordinator.kt::HomeLibraryCoordinator -->
<!-- SYMBOLS: feature/home/src/main/kotlin/dev/gyro/feature/home/HomeHistoryCoordinator.kt::HomeHistoryCoordinator -->
<!-- SYMBOLS: feature/home/src/main/kotlin/dev/gyro/feature/home/HomeNetworkCoordinator.kt::HomeNetworkCoordinator,ResolvedStreamMedia -->
<!-- SYMBOLS: core/domain/src/main/kotlin/dev/gyro/core/domain/usecase/ManageMediaItemActionsUseCase.kt::ManageMediaItemActionsUseCase,MediaItemActionOutcome -->
<!-- SYMBOLS: core/model/src/main/kotlin/dev/gyro/core/model/FolderId.kt::FolderId,FolderIdSerializer -->
```mermaid
flowchart LR
  VM["HomeViewModel (5 cohesive deps)"] --> Lib["HomeLibraryCoordinator"]
  VM --> Hist["HomeHistoryCoordinator"]
  VM --> Net["HomeNetworkCoordinator"]
  VM --> Actions["ManageMediaItemActionsUseCase"]

  FolderVM["FolderDetailViewModel"] --> Actions
  SearchVM["SearchViewModel"] --> Actions
  Actions -->|"MediaItemActionOutcome"| Feedback["handleMediaItemActionOutcome (Snackbar / Delete consent)"]

  FolderId["FolderId (@Serializable String JSON compat)"]
  FolderId --> Nav["Screen.FolderDetail / Screen.Search"]
  FolderId --> Settings["UserSettings.hiddenFolders & SettingsRepository"]
  FolderId --> Domain["ObserveMediaFeedUseCase & GetPlaybackQueueUseCase"]
```
