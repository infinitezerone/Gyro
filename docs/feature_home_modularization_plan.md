# `:feature:home` 彻底拆分与 `:core:ui` 架构拆分方案

> **执行状态（2026-12-08，提交 `107db6a4`）**：本计划已全部实施，包括切片 7。
> 下面的迁移表与步骤是当时的执行蓝图，**与最终代码有几处有意偏差**，维护时以代码为准：
> - `StreamUrlParser` 落在 `:core:model` 而非 `:feature:remote`——播单的 `CollectionDetailViewModel`
>   同样要解析链接，叶子 Feature 之间不能互相依赖；`M3uEntry.toPlaylistMediaItem()` 同理。
> - `filterAccessibleHistory` 与 `MediaFeedQueryState` 落在 `:core:domain/media`——library 与
>   history 共用，不能只归到其中一方。
> - `HomeUiEvent` 拆成 `NetworkSourcesUiEvent`（remote）与 `HistoryUiEvent`（history），不做跨 Feature 共享类型。
> - `HomeFoldersPreview` / `HomeFolderDetailPreview` 仍留在 `:feature:home`——它们渲染的是 `HomeContent`，
>   不属于 library 模块。
> - 切片 7 已完成：`Screen.Search` 带 `SearchScope`（LOCAL / PLAYLIST），作用域由入口锁定，
>   页面内不提供切换器，也不做跨源融合排序。网络 Tab 最终不设搜索入口（远程内容在 `RemoteBrowser` 的「当前目录」里搜），其余两个 Tab 可见放大镜。

> **核心原则**：
> 1. **`:app` 只做装配整合**（Application、`MainActivity`、DI、Playback Service 与 Nav3 路由装配 `GyroNavDisplay`），**不存放具体页面、Tab 或业务 UI 组件**。
> 2. **`:feature:home` 瘦身为纯首页容器壳**（`HomeScreen`、`HomeTopBar`、`GyroFloatingNavigationBar`、`HomeTab`），聚合 3 个独立 Tab 业务模块；具体页面与子流程按领域归属独立 Feature 模块。
> 3. **新增 `:core:ui` 承接跨模块业务共享 UI 组件**（缩略图、视频/文件夹卡片、媒体文本格式化、操作结果反馈），保持 `:core:designsystem` 纯净（继续禁止依赖 `:core:data` 与 `:core:domain`）。

---

## 1. 背景与当前痛点

在完成 `HomeViewModel` 横向拆分为 4 个独立 ViewModel（`LocalLibraryViewModel`、`NetworkSourcesViewModel`、`FavoritesViewModel`、`HistoryViewModel`）后，代码仍集中存放在 `:feature:home` 一个 Gradle 模块内（25 个主源码文件 + 5 个 `component/` 文件 + 7 个单测文件），存在两层主要问题：

1. **模块职责过重且跨域耦合**：本地媒体扫描与目录浏览、网络流解析与远程源列表、收藏夹与播单详情、播放历史、通用搜索全部混在一个模块里；同时远程目录浏览（`RemoteBrowserScreen` / `RemoteSourceEditorScreen`）已在独立的 `:feature:remote`，导致同一“网络媒体”域跨两个模块，而 `SearchScreen` 也因物理位置绑死在本地模块下，不利于向全端聚合搜索（本地 + 远程 + 播单）演进。
2. **业务 UI 无法下沉至 `:core:designsystem`**：[ModuleBoundaryPlugin.kt](file:///Users/geton/Projects/infinitezerone/Gyro/build-logic/convention/src/main/kotlin/dev/gyro/buildlogic/ModuleBoundaryPlugin.kt#L377-L382) 明确禁止 `:core:designsystem` 导入 `dev.gyro.core.data` 与 `dev.gyro.core.domain`。因此 `VideoThumbnail`（依赖 Coil 3 与 `VideoThumbnailLoader` / `:core:data`）、`VideoCard` / `FolderGridCard`（依赖 `VideoThumbnail`）以及 `handleMediaItemActionOutcome`（依赖 `MediaItemActionOutcome` / `:core:domain`）必须进入位于 `:core:designsystem` 与 `:feature:*` 之间的 **`:core:ui`** 层；同时 `MediaFeedQueryState` 属于纯 Flow/Domain 查询组合器，无任何 Android/Compose 依赖，适合下沉到 `:core:domain` 供 `:feature:library` 与 `:feature:search` 共同复用。

---

## 2. 目标模块拓扑与边界设计

### 2.1 依赖拓扑图

```mermaid
flowchart TB
    app[":app (纯装配层：MainActivity / Hilt / GyroNavDisplay)"]

    subgraph home_shell ["首页 3-Tab 容器层"]
        home[":feature:home (HomeScreen / HomeTopBar / FloatingNavBar)"]
    end

    subgraph leaf_features ["独立平级业务 Feature（彼此零依赖）"]
        lib[":feature:library (本地片库 Tab / 文件夹详情)"]
        rem[":feature:remote (网络源 Tab / 直连弹窗 / 远程浏览器与编辑)"]
        ply[":feature:playlist (收藏播单 Tab / 合集详情)"]
        his[":feature:history (播放历史 / 最近观看)"]
        sch[":feature:search (独立搜索页 / 未来聚合搜索)"]
        plyui[":feature:player"]
        set[":feature:settings"]
    end

    subgraph ui_layer ["UI 共享层"]
        cui[":core:ui (业务共用 UI 组件)"]
        cds[":core:designsystem (纯设计系统：主题/图标/无业务插槽卡片)"]
    end

    subgraph core_layer ["领域与数据核心层"]
        dom[":core:domain"]
        dat[":core:data"]
        nav[":core:navigation"]
        mod[":core:model"]
    end

    app --> home
    app --> lib
    app --> rem
    app --> ply
    app --> his
    app --> sch
    app --> plyui
    app --> set

    home --> lib
    home --> rem
    home --> ply
    home --> cui

    lib --> cui
    rem --> cui
    ply --> cui
    his --> cui
    sch --> cui

    cui --> cds
    cui --> dom
    cui --> dat
    cui --> mod

    lib --> dom
    his --> dom
    rem --> dom
    sch --> dom
    ply --> dat
```

### 2.2 各模块职责与 `ModuleBoundaryPlugin` 边界

| 模块 | 职责定位 | 允许依赖的业务下层 | 边界限制（`ModuleBoundaryPlugin`） |
| :--- | :--- | :--- | :--- |
| **`:app`** | 全局装配壳：`GyroApplication`、`MainActivity`、Hilt DI、`GyroNavDisplay` 路由接线 | 所有 `:feature:*` 与所需 `:core:*` | 不存放任何具体 Feature 页面、Tab 或业务组件 |
| **`:core:designsystem`** | 纯设计系统：Colors、Typography、Icons、字符串资源、无业务状态插槽骨架（如 `MediaItemCard(thumbnail = ...)`） | `:core:common`, `:core:model` | 保持严格隔离：禁止 `core.data`, `core.database`, `core.datastore`, `core.domain`, `core.ui`, `engine`, `feature`, `player` |
| **`:core:ui`** *(新增)* | 跨 Feature 共用**业务 UI 组件**：视频缩略图加载、视频/文件夹业务卡片、媒体操作结果提示、媒体展示文本格式化 | `:core:designsystem`, `:core:model`, `:core:data`, `:core:domain`, Coil 3 | 禁止 `core.database`, `core.datastore`, `engine`, `feature`, `player`, `kotlinx.coroutines.Dispatchers` |
| **`:core:domain`** *(增量下沉)* | 领域模型、UseCase 与纯 Flow 查询状态（吸纳 `MediaFeedQueryState`） | `:core:data`, `:core:common`, `:core:model`, `:core:engine-api` | 保持不变：禁止 `database`, `datastore`, `feature`, `player`, `Dispatchers` |
| **`:feature:home`** *(瘦身保留)* | 仅保留首页 3-Tab 容器壳（`HomeScreen`、`HomeTopBar`、`GyroFloatingNavigationBar`、`HomeTab`） | `:core:ui`, `:core:designsystem`, `:feature:library`, `:feature:remote`, `:feature:playlist` | 禁止 `core.database`, `core.datastore`, `engine`, `player`, `kotlinx.coroutines.Dispatchers`；禁止反向依赖 `feature.history` / `feature.search` / `feature.player` / `feature.settings` |
| **`:feature:library`** *(新增)* | 本地媒体全流程：本地库 Tab、目录详情、目录摘要排序与重名消歧 | `:core:ui`, `:core:domain`, `:core:data`, `:core:navigation`, `:core:designsystem`, `:core:model` | 叶子 Feature：禁止其他任何 `:feature:*`、禁止 `database`, `datastore`, `engine`, `player`, `Dispatchers` |
| **`:feature:remote`** *(扩展合并)* | 网络媒体全流程：网络源 Tab、直连播放/解析流弹窗、URL 解析器 + 现有远程目录浏览与源编辑 | `:core:ui`, `:core:domain`, `:core:data`, `:core:navigation`, `:core:designsystem`, `:core:model`, OkHttp/Coil | 补齐进 `ModuleBoundaryPlugin`，同叶子 Feature 规则 |
| **`:feature:playlist`** *(新增)* | 收藏/播单全流程：播单 Tab、收藏夹树、合集详情（Collection）、M3U 导入与排序 | `:core:ui`, `:core:data`, `:core:navigation`, `:core:designsystem`, `:core:model` | 同叶子 Feature 规则 |
| **`:feature:history`** *(新增)* | 播放历史全流程：历史页面、最近观看 Tab、本地/远程历史可达性过滤 | `:core:ui`, `:core:domain`, `:core:data`, `:core:navigation`, `:core:designsystem`, `:core:model` | 同叶子 Feature 规则 |
| **`:feature:search`** *(新增)* | 分域与统一搜索全流程：承接 `SearchScreen` 与 `SearchViewModel`，支持按入口页面默认锁定搜索域（本地库 / 网络源与直连流 / 收藏播单），并在 `Screen.Search` 路由传参后统一收口原 `HomeTopBar` 内的 Network/Playlist 内联搜索框；后续扩展跨源融合搜索时只需在此模块内合并多源结果，零波及其他 Feature | `:core:ui`, `:core:domain`, `:core:data`, `:core:navigation`, `:core:designsystem`, `:core:model` | 同叶子 Feature 规则 |

---

## 3. 逐文件迁移映射表（覆盖 `feature/home` 全部源码与测试）

### 3.1 迁入 `:core:ui`（`dev.gyro.core.ui`）

| 原路径（`feature/home` 下） | 目标路径 / 包名 | 迁移说明 |
| :--- | :--- | :--- |
| `VideoThumbnail.kt` | `core/ui/src/main/kotlin/dev/gyro/core/ui/VideoThumbnail.kt` | 依赖 `VideoThumbnailLoader` (`:core:data`) + Coil `AsyncImage`，对外暴露 `VideoThumbnail` |
| `MediaItemActionFeedback.kt` | `core/ui/src/main/kotlin/dev/gyro/core/ui/MediaItemActionFeedback.kt` | `handleMediaItemActionOutcome` 改为 `public`，供 `:feature:library`、`:feature:history`、`:feature:home` 共同调用 |
| `component/VideoCard.kt` | `core/ui/src/main/kotlin/dev/gyro/core/ui/VideoCard.kt` | `VideoCard` 及 `resolveLocalDisplayPath` 一并公开，供 `:feature:library` 与 `:feature:history` 复用 |
| `component/FolderGridCard.kt` | `core/ui/src/main/kotlin/dev/gyro/core/ui/FolderGridCard.kt` | 含 `FolderGridCard`、`LocalFolderGridItem`、`FolderViewMode`（同时服务本地库与详情页） |
| `component/MediaItemCard.kt` | `core/ui/src/main/kotlin/dev/gyro/core/ui/MediaTextFormatters.kt` | 含 `parseLocalTitleAndFormat`、`parseStreamProtocolBadge`、`formatStreamSubtitle`、`buildNetworkStreamRowText`，命名上与 `:core:designsystem` 的 `MediaItemCard` 区分 |
| `test/.../component/MediaItemCardTest.kt` | `core/ui/src/test/kotlin/dev/gyro/core/ui/MediaTextFormattersTest.kt` | 跟随格式化 helper 迁入 `:core:ui` 单测 |

### 3.2 下沉 `:core:domain`（`dev.gyro.core.domain`）

| 原路径（`feature/home` 下） | 目标路径 / 包名 | 迁移说明 |
| :--- | :--- | :--- |
| `MediaFeedQueryState.kt` | `core/domain/src/main/kotlin/dev/gyro/core/domain/MediaFeedQueryState.kt` | 仅依赖 `MediaPermissionState` (`:core:common`)、`SettingsRepository` (`:core:data`)、`MediaFeedQuery`/`VideoSortOrder` (`:core:domain`) 与 `FolderId` (`:core:model`)，无任何 UI 依赖；下沉后供 `:feature:library` 与 `:feature:search` 共享 |

### 3.3 保留在 `:feature:home`（`dev.gyro.feature.home`）

| 文件 | 归属与调整说明 |
| :--- | :--- |
| `HomeScreen.kt` | 保留首页 3-Tab 容器、`HomeTab` 枚举、`HomeContent`、Snackbar / 权限 / 跳转回调编排，接入拆出后的 3 个 Tab 入口及对应 ViewModel |
| `HomeTopBar.kt` | 随 `HomeTab` 联动切换标题、搜索框及右上角操作按钮 |
| `component/GyroFloatingNavigationBar.kt` | 首页悬浮底栏，依赖同模块内的 `HomeTab` |
| `HomePreview.kt` | **按 Preview 所属模块拆散**：`HomeScreenPreview` / `HomeScreenLightPreview` 留 `:feature:home`；`FolderGrid*` / `MediaCardsEdgeCasesPreview` 移至 `:core:ui`；`HomeFoldersPreview` / `HomeFolderDetailPreview` 移至 `:feature:library`；`RecentTabPreview` 移至 `:feature:history` |

### 3.4 迁入 `:feature:library`（`dev.gyro.feature.library`）

| 原路径（`feature/home` 下） | 目标路径（`feature/library` 下） | 说明 |
| :--- | :--- | :--- |
| `HomeLocalTab.kt` | `.../HomeLocalTab.kt` | 本地库 Tab 入口，供 `:feature:home` 的 `HomeScreen` 嵌入 |
| `LocalLibraryViewModel.kt` | `.../LocalLibraryViewModel.kt` | 本地片库扫描、权限、隐藏目录、排序与视图状态 |
| `FolderDetailScreen.kt` | `.../FolderDetailScreen.kt` | 目录详情页 |
| `FolderDetailTopBar.kt` | `.../FolderDetailTopBar.kt` | 目录详情顶栏 |
| `FolderDetailViewModel.kt` | `.../FolderDetailViewModel.kt` | 目录详情状态与播放队列解析 |
| `component/MediaFolderRow.kt` | `.../LocalFolderSummary.kt` | 含 `FolderSortField`、`FolderSortOrder`、`LocalFolderSummary`、`buildLocalFolderSummaries`、`withFolderPathHints`、`folderReadableLabel` |
| `test/.../FolderDetailAndSearchViewModelTest.kt`（FolderDetail 部分） | `.../test/.../FolderDetailViewModelTest.kt` | 从原混编单测拆出目录详情部分 |
| `test/.../component/FolderDisambiguationTest.kt` | `.../test/.../FolderDisambiguationTest.kt` | 同名文件夹路径消歧单测 |
| `test/.../HomeViewModelTest.kt`（Local 用例） | `.../test/.../LocalLibraryViewModelTest.kt` | 从 `HomeViewModelTest` 剥离的本地片库用例 |

### 3.5 迁入 `:feature:remote`（`dev.gyro.feature.remote`）

| 原路径（`feature/home` 下） | 目标路径（`feature/remote` 下） | 说明 |
| :--- | :--- | :--- |
| `HomeNetworkTab.kt` | `.../HomeNetworkTab.kt` | 网络源与直连历史 Tab，与 `RemoteBrowserScreen`、`RemoteSourceEditorScreen` 同处 `:feature:remote` |
| `NetworkSourcesViewModel.kt` | `.../NetworkSourcesViewModel.kt` | 网络流解析、远程源健康刷新（`HomeUiEvent` 建议更名为 `NetworkSourcesUiEvent`） |
| `OpenNetworkStreamDialog.kt` | `.../OpenNetworkStreamDialog.kt` | 直连网络流弹窗 |
| `StreamUrlParser.kt` | `.../StreamUrlParser.kt` | URL / cURL 智能解析工具 |
| `test/.../StreamUrlParserTest.kt` | `.../test/.../StreamUrlParserTest.kt` | 协议解析单测 |
| `test/.../HomeViewModelTest.kt`（Network 用例） | `.../test/.../NetworkSourcesViewModelTest.kt` | 从 `HomeViewModelTest` 剥离的网络源连接/解析用例 |

### 3.6 迁入 `:feature:playlist`（`dev.gyro.feature.playlist`）

| 原路径（`feature/home` 下） | 目标路径（`feature/playlist` 下） | 说明 |
| :--- | :--- | :--- |
| `HomePlaylistTab.kt` | `.../HomePlaylistTab.kt` | 收藏夹/播单 Tab 入口 |
| `FavoritesViewModel.kt` | `.../FavoritesViewModel.kt` | 收藏树、M3U 导入、排序状态管理 |
| `CollectionDetailScreen.kt` | `.../CollectionDetailScreen.kt` | 收藏合集详情页（Collection） |
| `CollectionDetailViewModel.kt` | `.../CollectionDetailViewModel.kt` | 合集详情 ViewModel |
| `PlaylistComponents.kt` | `.../PlaylistComponents.kt` | `PlaylistSortField`、`PlaylistSortOrder`、收藏网格/列表卡片、详情与重命名弹窗 |
| `test/.../PlaylistSortTest.kt` | `.../test/.../PlaylistSortTest.kt` | 播单排序逻辑单测 |
| `test/.../HomeViewModelTest.kt`（Favorites/Playlist 用例） | `.../test/.../FavoritesViewModelTest.kt` | 从 `HomeViewModelTest` 剥离的收藏夹用例 |

### 3.7 迁入 `:feature:history`（`dev.gyro.feature.history`）

| 原路径（`feature/home` 下） | 目标路径（`feature/history` 下） | 说明 |
| :--- | :--- | :--- |
| `HistoryScreen.kt` | `.../HistoryScreen.kt` | 历史记录独立页面 |
| `HistoryViewModel.kt` | `.../HistoryViewModel.kt` | 含 `HistoryViewModel` 与 `filterAccessibleHistory` |
| `RecentTab.kt` | `.../RecentTab.kt` | 历史记录分组与卡片渲染，调用 `:core:ui` 的 `VideoThumbnail` 与 `formatStreamSubtitle` |
| `test/.../AccessibleHistoryFilterTest.kt` | `.../test/.../AccessibleHistoryFilterTest.kt` | 历史可达性过滤单测 |
| `test/.../HomeViewModelTest.kt`（History 用例） | `.../test/.../HistoryViewModelTest.kt` | 从 `HomeViewModelTest` 剥离的历史 ViewModel 单测 |

### 3.8 迁入 `:feature:search`（`dev.gyro.feature.search`）

| 原路径（`feature/home` 下） | 目标路径（`feature/search` 下） | 说明 |
| :--- | :--- | :--- |
| `SearchScreen.kt` | `.../SearchScreen.kt` | 独立搜索页入口，复用 `:core:ui` 的 `VideoCard`、`handleMediaItemActionOutcome` 与 `:core:designsystem` 的 `MediaFolderRow` |
| `SearchViewModel.kt` | `.../SearchViewModel.kt` | 当前基于 `:core:domain` 的 `MediaFeedQueryState` + `ObserveMediaFeedUseCase` + `FavoritesRepository` + `SettingsRepository` 搜索与保存历史；后续可扩展接入远程源与播单仓库实现跨源搜索 |
| `test/.../FolderDetailAndSearchViewModelTest.kt`（Search 部分） | `.../test/.../SearchViewModelTest.kt` | 从原混编单测拆出搜索相关用例 |

---

## 4. 构建脚本与工程配置联动清单

1. **`settings.gradle.kts`**：
   - 新增 `include(":core:ui")`、`include(":feature:library")`、`include(":feature:playlist")`、`include(":feature:history")`、`include(":feature:search")`。
   - 保留 `include(":feature:home")`、`include(":feature:remote")`。
2. **`core/ui/build.gradle.kts`**（新建）：
   - 插件：`gyro.android.library`、`gyro.android.compose`。
   - 依赖：`implementation(project(":core:common"))`、`implementation(project(":core:model"))`、`implementation(project(":core:designsystem"))`、`implementation(project(":core:data"))`、`implementation(project(":core:domain"))`、`implementation(libs.coil.compose)`、`implementation(libs.androidx.compose.material3)`、`testImplementation(project(":core:testing"))`。
3. **`build-logic/.../AndroidFeatureConventionPlugin.kt`**：
   - 默认添加 `add("implementation", project(":core:ui"))`，所有 Feature 模块自动享有 `:core:ui`。
4. **`build-logic/.../AndroidApplicationConventionPlugin.kt`**：
   - 在现有 `:feature:home`、`:feature:player`、`:feature:settings`、`:feature:remote` 基础上，新增 `:feature:library`、`:feature:playlist`、`:feature:history`、`:feature:search`，确保 `:app` 的 `GyroNavDisplay` 能装配全部页面的路由与 ViewModel。
5. **`feature/*/build.gradle.kts`**：
   - `feature/home/build.gradle.kts`：保留 `gyro.android.feature`、`gyro.android.hilt`；依赖 `project(":feature:library")`、`project(":feature:remote")`、`project(":feature:playlist")`（不再需要直接引用 `libs.coil.compose` 或 `:core:domain`，除非 `HomeScreen` 事件反馈显式依赖 `MediaItemActionOutcome`，此时保留 `project(":core:domain")` 或在 `:core:ui` 转发处理）。
   - `feature/library/build.gradle.kts`、`feature/history/build.gradle.kts`、`feature/search/build.gradle.kts`（均新建）：`gyro.android.feature`、`gyro.android.hilt`、`implementation(project(":core:domain"))`。
   - `feature/playlist/build.gradle.kts`（新建）：`gyro.android.feature`、`gyro.android.hilt`。
   - `feature/remote/build.gradle.kts`：已有 `gyro.android.feature`、`gyro.android.hilt`、`:core:domain`、`coil`、`okhttp`，无需额外改大框架，按需精简不再直接用到的依赖。
6. **`build-logic/.../ModuleBoundaryPlugin.kt`**：
   - 新增 `":core:ui"` 规则：允许 `core:designsystem` / `core:data` / `core:domain` / `core:model`，禁止 `core.database`、`core.datastore`、`engine`、`feature`、`player`、`kotlinx.coroutines.Dispatchers`。
   - 更新 `":feature:home"` 规则：只允许组合 `feature.library` / `feature.remote` / `feature.playlist`，禁止 `feature.history`、`feature.search`、`feature.player`、`feature.settings` 以及底层越界包。
   - 新增 `":feature:library"`、`":feature:playlist"`、`":feature:history"`、`":feature:search"` 并补全 `":feature:remote"`：除禁止 `database` / `datastore` / `engine` / `player` / `Dispatchers` 外，显式禁止引入同层其他 `dev.gyro.feature.*` 包（注意避开自身包前缀匹配误伤，例如对 `:feature:library` 禁止 `dev.gyro.feature.home`、`dev.gyro.feature.remote`、`dev.gyro.feature.playlist`、`dev.gyro.feature.history`、`dev.gyro.feature.search`、`dev.gyro.feature.player`、`dev.gyro.feature.settings`）。
7. **装配层与架构图同步**：
   - [GyroNavDisplay.kt](file:///Users/geton/Projects/infinitezerone/Gyro/app/src/main/kotlin/dev/gyro/player/navigation/GyroNavDisplay.kt)：仅更新各 Screen / ViewModel 的 package import（`dev.gyro.feature.home.*` -> 各自对应 `feature.<domain>.*`，`HomeScreen` 仍在 `dev.gyro.feature.home`）。
   - `scripts/sync_architecture_diagrams.py` 与 `docs/architecture/*.md`：将新模块（`:core:ui`、`:feature:library`、`:feature:playlist`、`:feature:history`、`:feature:search`）纳入 `EGO_HOME_NAV` 等图表关注节点并重新生成架构图。

---

## 5. 推荐垂直拆分步骤（每个切片独立编译、测试并 `jj commit`）

1. **切片 1：建立 `:core:ui` 并下沉 `MediaFeedQueryState` 至 `:core:domain`**
   - 注册 `:core:ui` 到 `settings.gradle.kts`、`ModuleBoundaryPlugin.kt`、`AndroidFeatureConventionPlugin.kt`。
   - 迁入 `VideoThumbnail`、`VideoCard`、`FolderGridCard`、`MediaItemActionFeedback`、`MediaTextFormatters` 及 `MediaTextFormattersTest`、`FolderGrid` Preview；将 `MediaFeedQueryState.kt` 迁入 `:core:domain`。
   - 验证：`./gradlew verifyModuleBoundaries :core:domain:detekt :core:domain:testDebugUnitTest :core:ui:detekt :core:ui:testDebugUnitTest :feature:home:detekt :feature:home:testDebugUnitTest :app:assembleDebug`
2. **切片 2：拆出 `:feature:history`**
   - 创建 `:feature:history`，迁入 `HistoryScreen`、`HistoryViewModel`、`RecentTab` 及 `AccessibleHistoryFilterTest`、`HistoryViewModelTest`。
   - 更新 `AndroidApplicationConventionPlugin.kt`、`ModuleBoundaryPlugin.kt`、`GyroNavDisplay.kt`。
   - 验证：`./gradlew verifyModuleBoundaries :feature:history:detekt :feature:history:testDebugUnitTest :feature:home:testDebugUnitTest :app:assembleDebug`
3. **切片 3：拆出 `:feature:search`（先保持现有本地检索行为零回归）**
   - 创建 `:feature:search`，迁入 `SearchScreen`、`SearchViewModel` 及 `SearchViewModelTest`（从 `FolderDetailAndSearchViewModelTest.kt` 拆出）。
   - 更新 `AndroidApplicationConventionPlugin.kt`、`ModuleBoundaryPlugin.kt`、`GyroNavDisplay.kt`。
   - 验证：`./gradlew verifyModuleBoundaries :feature:search:detekt :feature:search:testDebugUnitTest :feature:home:testDebugUnitTest :app:assembleDebug`
4. **切片 4：网络来源收口至 `:feature:remote`**
   - 将 `HomeNetworkTab`、`NetworkSourcesViewModel`、`OpenNetworkStreamDialog`、`StreamUrlParser` 及 `StreamUrlParserTest`、`NetworkSourcesViewModelTest` 迁入 `:feature:remote`。
   - 在 `ModuleBoundaryPlugin.kt` 补齐 `:feature:remote` 边界，让 `:feature:home` 依赖 `:feature:remote`。
   - 验证：`./gradlew verifyModuleBoundaries :feature:remote:detekt :feature:remote:testDebugUnitTest :feature:home:testDebugUnitTest :app:assembleDebug`
5. **切片 5：拆出 `:feature:playlist`**
   - 创建 `:feature:playlist`，迁入 `HomePlaylistTab`、`FavoritesViewModel`、`CollectionDetailScreen`、`CollectionDetailViewModel`、`PlaylistComponents` 及 `PlaylistSortTest`、`FavoritesViewModelTest`。
   - 更新 `AndroidApplicationConventionPlugin.kt`、`ModuleBoundaryPlugin.kt`、`GyroNavDisplay.kt` 与 `:feature:home` 依赖。
   - 验证：`./gradlew verifyModuleBoundaries :feature:playlist:detekt :feature:playlist:testDebugUnitTest :feature:home:testDebugUnitTest :app:assembleDebug`
6. **切片 6：拆出 `:feature:library`（`:feature:home` 彻底收敛为纯 3-Tab 容器壳）**
   - 创建 `:feature:library`，迁入 `HomeLocalTab`、`LocalLibraryViewModel`、`FolderDetail*`、`LocalFolderSummary` 及 `FolderDetailViewModelTest`、`FolderDisambiguationTest`、`LocalLibraryViewModelTest`。
   - 清理 `HomeViewModelTest.kt`（此时已完全拆入 5 个目标 Feature，移除原文件），清理 `:feature:home` 多余依赖。
   - 验证：`./gradlew verifyModuleBoundaries detekt testDebugUnitTest :app:assembleDebug`
7. **切片 7（按需增强）：统一搜索入口与默认作用域路由**
   - 在 `:core:navigation` 的 `Screen.Search` 补充默认作用域参数（`SearchScope.LOCAL` / `NETWORK` / `PLAYLIST`），让 `HomeTopBar` 在 3 个 Tab 下统一跳往 `:feature:search`，在 `SearchViewModel` 按当前页面默认过滤对应数据域，并移除 `HomeTopBar` / `HomeNetworkTab` / `HomePlaylistTab` 冗余的内联搜索态。
   - 验证：`./gradlew verifyModuleBoundaries detekt testDebugUnitTest :app:assembleDebug`
8. **切片 8：架构图同步与收尾验收**
   - 更新 `scripts/sync_architecture_diagrams.py` 并执行 `python3 scripts/sync_architecture_diagrams.py --write`。
   - 最终校验：`python3 scripts/sync_architecture_diagrams.py --check`、`python3 scripts/jj_guard.py check`、`./gradlew verifyModuleBoundaries detekt testDebugUnitTest :app:assembleDebug`。
