package dev.gyro.player.navigation

import android.net.Uri
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroEmptyState
import dev.gyro.core.designsystem.component.chrome.GyroWindowWidthClass
import dev.gyro.core.designsystem.component.chrome.rememberGyroWindowMetrics
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroMotion
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.navigation.HistoryPlaybackFilter
import dev.gyro.core.navigation.Screen
import dev.gyro.core.model.SearchScope
import dev.gyro.core.navigation.isHomeDestination
import dev.gyro.core.ui.HomeBottomChromeHostState
import dev.gyro.core.ui.HomeBottomChromeOverlay
import dev.gyro.core.ui.HomeTab
import dev.gyro.core.ui.LocalHomeBottomChromeHost
import dev.gyro.feature.downloads.DownloadsScreen
import dev.gyro.feature.library.FolderDetailScreen
import dev.gyro.feature.library.FolderDetailViewModel
import dev.gyro.feature.library.LocalLibraryRoute
import dev.gyro.feature.library.LocalLibraryViewModel
import dev.gyro.feature.player.PlayerScreen
import dev.gyro.feature.player.PlayerViewModel
import dev.gyro.feature.playlist.CollectionDetailScreen
import dev.gyro.feature.playlist.CollectionDetailViewModel
import dev.gyro.feature.playlist.FavoritesViewModel
import dev.gyro.feature.playlist.PlaylistRoute
import dev.gyro.feature.remote.NetworkSourcesRoute
import dev.gyro.feature.remote.NetworkSourcesViewModel
import dev.gyro.feature.remote.RemoteBrowserScreen
import dev.gyro.feature.remote.RemoteBrowserViewModel
import dev.gyro.feature.remote.RemoteSourceEditorScreen
import dev.gyro.feature.remote.RemoteSourceEditorViewModel
import dev.gyro.feature.search.SearchScreen
import dev.gyro.feature.search.SearchViewModel
import dev.gyro.feature.settings.AboutScreen
import dev.gyro.feature.settings.AudioSettingsScreen
import dev.gyro.feature.settings.DanmakuSettingsScreen
import dev.gyro.feature.settings.DebugMenuScreen
import dev.gyro.feature.settings.SettingsScreen
import dev.gyro.feature.settings.SubtitleFontsScreen
import dev.gyro.feature.settings.SubtitleSettingsScreen
import dev.gyro.feature.settings.VideoRenderingSettingsScreen
import dev.gyro.feature.settings.backup.BackupRestoreScreen
import dev.gyro.feature.settings.diagnostics.DiagnosticsScreen
import dev.gyro.feature.settings.folders.FolderManagementScreen
import dev.gyro.feature.settings.gestures.GestureSettingsScreen
import dev.gyro.feature.settings.mpv.MpvConfigEditorScreen
import dev.gyro.feature.settings.storage.StorageManagementScreen
import dev.gyro.feature.settings.subtitle.AiSubtitleSettingsScreen
import dev.gyro.feature.settings.subtitle.OnlineSubtitleSourcesScreen
import dev.gyro.player.MainActivityViewModel
import java.io.File

/**
 * Top-level navigation display orchestrating screens and transitions via Navigation 3.
 */
@Composable
fun GyroNavDisplay(
    appState: GyroAppState,
    viewModel: MainActivityViewModel,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Invoked once the player destination has actually left the screen.
     *
     * Fires from the player entry's composition disposal, which Nav3 performs only after the pop
     * transition has finished — the earliest moment at which tearing the session down can no longer
     * pull the video surface out of a visible screen.
     */
    onPlayerExited: () -> Unit = {},
) {
    val sessionInfo by viewModel.sessionInfo.collectAsStateWithLifecycle()
    val isResolvingExternal by viewModel.isResolvingExternalRequest.collectAsStateWithLifecycle()
    val activityViewModelStoreOwner = checkNotNull(LocalViewModelStoreOwner.current)
    val windowMetrics = rememberGyroWindowMetrics()
    val isTwoPane = windowMetrics.widthClass == GyroWindowWidthClass.Expanded
    val sceneStrategy = remember(isTwoPane) {
        GyroListDetailSceneStrategy<NavKey>(isTwoPaneEnabled = isTwoPane)
    }

    // Warm the mpv native core once the home screen is ready and briefly idle (runs once; keeps the external VIEW/SEND zero-library start path)
    var playerWarmedUp by rememberSaveable { mutableStateOf(false) }
    val isOnHome = appState.currentScreen?.isHomeDestination == true
    LaunchedEffect(isOnHome) {
        if (isOnHome && !playerWarmedUp) {
            kotlinx.coroutines.delay(1_500)
            viewModel.warmUpPlayerEngine()
            playerWarmedUp = true
        }
    }

    fun selectHomeTab(tab: HomeTab) {
        val target = when (tab) {
            HomeTab.LOCAL -> Screen.Local
            HomeTab.NETWORK -> Screen.Network
            HomeTab.PLAYLIST -> Screen.Playlist
        }
        appState.selectHomeDestination(target, isTwoPane)
    }

    fun launchVideo(
        item: VideoMediaItem,
        currentList: List<VideoMediaItem>,
        httpHeaders: Map<String, String> = emptyMap(),
        startPositionOverrideMs: Long? = null,
        preferOnline: Boolean = false,
    ) {
        viewModel.onPlayVideo(
            item = item,
            currentList = currentList,
            httpHeaders = httpHeaders,
            startPositionOverrideMs = startPositionOverrideMs,
            preferOnline = preferOnline,
        )
        appState.navigateToPlayer(item.uriString.toUri())
    }

    fun launchUri(
        uri: Uri,
        httpHeaders: Map<String, String> = emptyMap(),
        httpHeadersExplicit: Boolean = false,
        displayTitle: String? = null,
        startPositionOverrideMs: Long? = null,
        preferOnline: Boolean = false,
        thumbnailUrl: String? = null,
    ) {
        viewModel.onPlaySingleUri(
            uri = uri,
            httpHeaders = httpHeaders,
            httpHeadersExplicit = httpHeadersExplicit,
            displayTitle = displayTitle,
            startPositionOverrideMs = startPositionOverrideMs,
            preferOnline = preferOnline,
            thumbnailUrl = thumbnailUrl,
        )
        appState.navigateToPlayer(uri)
    }

    /** Playback history record: httpHeadersExplicit is omitted; MediaLoadOrchestrator decrypts saved headers per item on demand via getProgress(uri). */
    fun launchPlaybackRecord(record: PlaybackProgress, fromStart: Boolean = false) {
        launchUri(
            uri = record.uriString.toUri(),
            displayTitle = record.title.takeIf { it.isNotBlank() },
            startPositionOverrideMs = if (fromStart) 0L else null,
        )
    }


    val homeBottomChromeHost = remember { HomeBottomChromeHostState() }
    val activeHomeTab = if (!isTwoPane && appState.backStack.size == 1) {
        when (appState.backStack.lastOrNull()) {
            Screen.Local -> HomeTab.LOCAL
            Screen.Network -> HomeTab.NETWORK
            Screen.Playlist -> HomeTab.PLAYLIST
            else -> null
        }
    } else {
        null
    }

    CompositionLocalProvider(
        LocalHomeBottomChromeHost provides (if (!isTwoPane) homeBottomChromeHost else null),
    ) {
        Box(modifier = modifier.fillMaxSize()) {
            NavDisplay(
                backStack = appState.backStack,
                modifier = Modifier.fillMaxSize(),
                sceneStrategies = listOf(sceneStrategy),
                entryDecorators = listOf(
                    rememberSaveableStateHolderNavEntryDecorator(),
                    rememberViewModelStoreNavEntryDecorator()
                ),
                onBack = {
                    val popped = appState.popBack()
                    if (popped == null) {
                        onFinish()
                    }
                },
                transitionSpec = {
                    val isHomeTabSwitch = initialState.entries.size == 1 &&
                        targetState.entries.size == 1 &&
                        GyroListDetailSceneStrategy.isHomeListPane(initialState.entries.first()) &&
                        GyroListDetailSceneStrategy.isHomeListPane(targetState.entries.first())
                    if (isHomeTabSwitch) {
                        fadeIn(tween(160)) togetherWith ExitTransition.KeepUntilTransitionsFinished
                    } else {
                slideInHorizontally(
                    initialOffsetX = { fullWidth -> fullWidth },
                    animationSpec = GyroMotion.navSlideSpec,
                ) togetherWith
                    slideOutHorizontally(
                        targetOffsetX = { fullWidth -> -fullWidth / 4 },
                        animationSpec = GyroMotion.navSlideSpec,
                    ) +
                    fadeOut(
                        targetAlpha = 0.0f,
                        animationSpec = GyroMotion.navFadeSpec,
                    )
            }
        },
        popTransitionSpec = {
            slideInHorizontally(
                initialOffsetX = { fullWidth -> -fullWidth / 4 },
                animationSpec = GyroMotion.navSlideSpec,
            ) +
                fadeIn(
                    initialAlpha = 0.0f,
                    animationSpec = GyroMotion.navFadeSpec,
                ) togetherWith
                slideOutHorizontally(
                    targetOffsetX = { fullWidth -> fullWidth },
                    animationSpec = GyroMotion.navSlideSpec,
                )
        },
        predictivePopTransitionSpec = {
            slideInHorizontally(
                initialOffsetX = { fullWidth -> -fullWidth / 4 },
                animationSpec = GyroMotion.navSlideSpec,
            ) +
                fadeIn(
                    initialAlpha = 0.0f,
                    animationSpec = GyroMotion.navFadeSpec,
                ) togetherWith
                slideOutHorizontally(
                    targetOffsetX = { fullWidth -> fullWidth },
                    animationSpec = GyroMotion.navSlideSpec,
                )
        },
        entryProvider = entryProvider {
            entry<Screen.Local>(
                metadata = GyroListDetailSceneStrategy.listPane(GyroListDetailSceneStrategy.GROUP_HOME),
            ) {
                LocalLibraryRoute(
                    viewModel = hiltViewModel<LocalLibraryViewModel>(
                        viewModelStoreOwner = activityViewModelStoreOwner,
                    ),
                    onSelectTab = ::selectHomeTab,
                    onOpenFolder = { folderId ->
                        appState.openHomeDetail(Screen.FolderDetail(folderId), isTwoPane)
                    },
                    onOpenAllVideos = {
                        appState.openHomeDetail(Screen.FolderDetail(null), isTwoPane)
                    },
                    onPlayVideo = { item, currentList -> launchVideo(item, currentList) },
                    onPlayPlaylistWithHeaders = { item, currentList, headers ->
                        launchVideo(item, currentList, httpHeaders = headers)
                    },
                    onOpenSingleUri = { uri -> launchUri(uri) },
                    onOpenSingleUriWithTitle = { uri, title ->
                        launchUri(uri, displayTitle = title)
                    },
                    onOpenSettings = {
                        appState.navigateToSettings()
                    },
                    onOpenHistory = {
                        appState.openHomeDetail(Screen.History(), isTwoPane)
                    },
                    onOpenDownloads = {
                        appState.openHomeDetail(Screen.Downloads, isTwoPane)
                    },
                    onOpenFolderManagement = {
                        appState.openHomeDetail(Screen.FolderManagement, isTwoPane)
                    },
                    onOpenSearch = {
                        appState.openSearch(scope = SearchScope.LOCAL)
                    },
                    onOpenLocalPlaylists = {
                        appState.openHomeDetail(Screen.LocalPlaylists, isTwoPane)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            entry<Screen.LocalPlaylists>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_HOME),
            ) {
                dev.gyro.feature.library.LocalPlaylistsRoute(
                    viewModel = hiltViewModel<LocalLibraryViewModel>(
                        viewModelStoreOwner = activityViewModelStoreOwner,
                    ),
                    onBack = { appState.popBack() },
                    onOpenLocalM3u = { folderId, title ->
                        appState.backStack.add(Screen.CollectionDetail(folderId, title))
                    },
                    onPlayPlaylistWithHeaders = { item, currentList, headers ->
                        launchVideo(item, currentList, httpHeaders = headers)
                    },
                    onOpenSingleUri = { uri -> launchUri(uri) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            entry<Screen.Network>(
                metadata = GyroListDetailSceneStrategy.listPane(GyroListDetailSceneStrategy.GROUP_HOME),
            ) {
                NetworkSourcesRoute(
                    viewModel = hiltViewModel<NetworkSourcesViewModel>(
                        viewModelStoreOwner = activityViewModelStoreOwner,
                    ),
                    onSelectTab = ::selectHomeTab,
                    onOpenRemoteSource = { sourceId ->
                        appState.openHomeDetail(Screen.RemoteBrowser(sourceId), isTwoPane)
                    },
                    onEditRemoteSource = { sourceId ->
                        appState.openHomeDetail(Screen.RemoteSourceEditor(sourceId), isTwoPane)
                    },
                    onEditRemoteSourceWithType = { type ->
                        appState.openHomeDetail(
                            Screen.RemoteSourceEditor(sourceId = null, initialType = type),
                            isTwoPane,
                        )
                    },
                    onOpenBrowser = {
                        appState.openHomeDetail(Screen.Browser(), isTwoPane)
                    },
                    onOpenHistory = {
                        appState.openHomeDetail(Screen.History(), isTwoPane)
                    },
                    onOpenNetworkHistory = {
                        appState.openHomeDetail(
                            Screen.History(initialFilter = HistoryPlaybackFilter.REMOTE),
                            isTwoPane,
                        )
                    },
                    onOpenDownloads = {
                        appState.openHomeDetail(Screen.Downloads, isTwoPane)
                    },
                    onOpenSettings = {
                        appState.navigateToSettings()
                    },
                    onOpenUriFromStart = { record ->
                        launchPlaybackRecord(record, fromStart = true)
                    },
                    onOpenSingleUri = { uri -> launchUri(uri) },
                    onOpenStreamWithHeaders = { uri, headers ->
                        launchUri(uri, httpHeaders = headers, httpHeadersExplicit = true)
                    },
                    onPlayPlaylistWithHeaders = { item, currentList, headers ->
                        launchVideo(item, currentList, httpHeaders = headers)
                    },
                    selectedRemoteSourceId = if (isTwoPane) {
                        (appState.currentScreen as? Screen.RemoteBrowser)?.sourceId
                            ?: (appState.currentScreen as? Screen.RemoteSourceEditor)?.sourceId
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            entry<Screen.Playlist>(
                metadata = GyroListDetailSceneStrategy.listPane(GyroListDetailSceneStrategy.GROUP_HOME),
            ) {
                PlaylistRoute(
                    viewModel = hiltViewModel<FavoritesViewModel>(
                        viewModelStoreOwner = activityViewModelStoreOwner,
                    ),
                    onSelectTab = ::selectHomeTab,
                    onPlayVideo = { item, currentList -> launchVideo(item, currentList) },
                    onOpenUri = { uri -> launchUri(uri) },
                    onOpenRemoteBrowser = { sourceId, initialPath ->
                        appState.openHomeDetail(Screen.RemoteBrowser(sourceId, initialPath), isTwoPane)
                    },
                    onOpenCollection = { folderId, title ->
                        appState.openHomeDetail(Screen.CollectionDetail(folderId, title), isTwoPane)
                    },
                    onOpenHistory = {
                        appState.openHomeDetail(Screen.History(), isTwoPane)
                    },
                    onOpenDownloads = {
                        appState.openHomeDetail(Screen.Downloads, isTwoPane)
                    },
                    onOpenSettings = {
                        appState.navigateToSettings()
                    },
                    onOpenSearch = {
                        appState.openSearch(scope = SearchScope.PLAYLIST)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            entry<Screen.FolderDetail>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_HOME),
            ) { folderDetailRoute ->
                FolderDetailScreen(
                    onBack = {
                        if (appState.popBack() == null) onFinish()
                    },
                    onPlayVideo = { item, currentList -> launchVideo(item, currentList) },
                    onPlayVideoFromStart = { item, currentList ->
                        launchVideo(item, currentList, startPositionOverrideMs = 0L)
                    },
                    onOpenUri = { uri -> launchUri(uri) },
                    onOpenSearch = { folderId ->
                        appState.openSearch(initialFolder = folderId)
                    },
                    viewModel = hiltViewModel<FolderDetailViewModel, FolderDetailViewModel.Factory>(
                        key = folderDetailRoute.folderId?.value ?: "__all_videos__",
                    ) { factory ->
                        factory.create(folderDetailRoute.folderId)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            entry<Screen.Search> { searchRoute ->
                SearchScreen(
                    onBack = { appState.popBack() },
                    onOpenFolder = { folderId ->
                        appState.backStack.add(Screen.FolderDetail(folderId))
                    },
                    onPlayVideo = { item, currentList -> launchVideo(item, currentList) },
                    onPlayVideoFromStart = { item, currentList ->
                        launchVideo(item, currentList, startPositionOverrideMs = 0L)
                    },
                    onOpenCollection = { folderId, title ->
                        appState.backStack.add(Screen.CollectionDetail(folderId, title))
                    },
                    onOpenRemoteBrowser = { sourceId, initialPath ->
                        appState.backStack.add(Screen.RemoteBrowser(sourceId, initialPath))
                    },
                    onOpenUri = { uri -> launchUri(uri) },
                    viewModel = hiltViewModel<SearchViewModel, SearchViewModel.Factory>(
                        key = "${searchRoute.scope.name}:${searchRoute.initialFolder?.value ?: "__global__"}",
                    ) { factory ->
                        factory.create(searchRoute.initialFolder, searchRoute.scope)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            entry<Screen.RemoteBrowser>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_HOME),
            ) { browserRoute ->
                RemoteBrowserScreen(
                    onBack = { appState.popBack() },
                    onPlayVideo = { item, currentList ->
                        viewModel.onPlayVideo(item, currentList)
                        appState.navigateToPlayer(item.uriString.toUri())
                    },
                    onEditSource = { id ->
                        appState.backStack.add(Screen.RemoteSourceEditor(id))
                    },
                    onOpenDownloads = {
                        appState.navigateToDownloads()
                    },
                    viewModel = hiltViewModel<RemoteBrowserViewModel, RemoteBrowserViewModel.Factory>(
                        key = "${browserRoute.sourceId}:${browserRoute.initialPath.orEmpty()}",
                    ) { factory ->
                        factory.create(browserRoute.sourceId, browserRoute.initialPath)
                    },
                )
            }
            entry<Screen.RemoteSourceEditor>(
                metadata = GyroListDetailSceneStrategy.detailPane(
                    GyroListDetailSceneStrategy.GROUP_HOME,
                    GyroListDetailSceneStrategy.GROUP_SETTINGS,
                ),
            ) { editorRoute ->
                RemoteSourceEditorScreen(
                    onBack = { appState.popBack() },
                    onSavedAndBrowse = if (editorRoute.browseAfterSave) {
                        { savedId ->
                            val browser = Screen.RemoteBrowser(savedId)
                            if (isTwoPane) {
                                appState.openHomeDetail(browser, true)
                            } else {
                                appState.replaceCurrentWith(browser)
                            }
                        }
                    } else {
                        null
                    },
                    onDeleted = {
                        appState.popAfterRemoteSourceDeleted(editorRoute.sourceId)
                    },
                    onOpenExistingSource = { existingId ->
                        val browser = Screen.RemoteBrowser(existingId)
                        if (isTwoPane) {
                            appState.openHomeDetail(browser, true)
                        } else {
                            appState.replaceCurrentWith(browser)
                        }
                    },
                    viewModel = hiltViewModel<RemoteSourceEditorViewModel, RemoteSourceEditorViewModel.Factory>(
                        key = editorRoute.sourceId
                            ?: "__new_remote_source__${editorRoute.initialType?.name.orEmpty()}",
                    ) { factory ->
                        factory.create(editorRoute.sourceId, editorRoute.initialType)
                    },
                )
            }
            entry<Screen.History>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_HOME),
            ) { historyRoute ->
                dev.gyro.feature.history.HistoryScreen(
                    initialFilter = when (historyRoute.initialFilter) {
                        HistoryPlaybackFilter.ALL -> dev.gyro.feature.history.RecentFilter.ALL
                        HistoryPlaybackFilter.LOCAL -> dev.gyro.feature.history.RecentFilter.LOCAL
                        HistoryPlaybackFilter.REMOTE -> dev.gyro.feature.history.RecentFilter.REMOTE
                    },
                    onBack = { appState.popBack() },
                    onPlayVideo = { item, currentList -> launchVideo(item, currentList) },
                    onPlayVideoFromStart = { item, currentList ->
                        launchVideo(item, currentList, startPositionOverrideMs = 0L)
                    },
                    onOpenUri = { record -> launchPlaybackRecord(record) },
                    onOpenUriFromStart = { record ->
                        launchPlaybackRecord(record, fromStart = true)
                    },
                    onOpenFolder = { folderId ->
                        appState.backStack.add(Screen.FolderDetail(folderId))
                    },
                    onOpenRemoteBrowser = { sourceId, initialPath ->
                        appState.backStack.add(Screen.RemoteBrowser(sourceId, initialPath))
                    },
                    modifier = Modifier.fillMaxSize(),
                    viewModel = hiltViewModel(),
                )
            }
            entry<Screen.BrowserHistory>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_HOME),
            ) {
                dev.gyro.feature.browser.BrowserHistoryRoute(
                    onBack = { appState.popBack() },
                    onOpenUrl = { url -> appState.openBrowserFromHistory(url) },
                    modifier = Modifier.fillMaxSize(),
                    viewModel = hiltViewModel(),
                )
            }
            entry<Screen.Browser>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_HOME),
            ) { key ->
                dev.gyro.feature.browser.BrowserRoute(
                    initialUrl = key.initialUrl,
                    onBack = { appState.popBack() },
                    onOpenHistory = {
                        appState.openBrowserHistoryFromBrowser()
                    },
                    pendingUrl = appState.pendingBrowserUrl,
                    onConsumePendingUrl = { appState.consumePendingBrowserUrl() },
                    onPlayMedia = { url, title, headers, posterUrl ->
                        launchUri(
                            uri = url.toUri(),
                            httpHeaders = headers,
                            httpHeadersExplicit = headers.isNotEmpty(),
                            displayTitle = title.takeIf { it.isNotBlank() },
                            thumbnailUrl = posterUrl,
                        )
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            entry<Screen.CollectionDetail>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_HOME),
            ) { route ->
                CollectionDetailScreen(
                    onBack = { appState.popBack() },
                    onOpenCollection = { subId, subTitle ->
                        appState.backStack.add(Screen.CollectionDetail(subId, subTitle))
                    },
                    onPlayVideo = { item, currentList ->
                        viewModel.onPlayVideo(item, currentList)
                        appState.navigateToPlayer(item.uriString.toUri())
                    },
                    onPlayPlaylistWithHeaders = { item, currentList, headers ->
                        launchVideo(item, currentList, httpHeaders = headers)
                    },
                    onOpenUri = { uri ->
                        viewModel.onPlaySingleUri(uri)
                        appState.navigateToPlayer(uri)
                    },
                    onPlayOnline = { uri, title ->
                        launchUri(
                            uri = uri,
                            displayTitle = title,
                            preferOnline = true,
                        )
                    },
                    onOpenRemoteBrowser = { sourceId, initialPath ->
                        appState.backStack.add(Screen.RemoteBrowser(sourceId, initialPath))
                    },
                    onOpenDownloads = {
                        appState.navigateToDownloads()
                    },
                    viewModel = hiltViewModel<CollectionDetailViewModel, CollectionDetailViewModel.Factory>(
                        key = route.folderId,
                    ) { factory ->
                        factory.create(route.folderId, route.title)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            entry<Screen.Downloads>(
                metadata = GyroListDetailSceneStrategy.detailPane(
                    GyroListDetailSceneStrategy.GROUP_HOME,
                    GyroListDetailSceneStrategy.GROUP_SETTINGS,
                ),
            ) {
                DownloadsScreen(
                    onBack = { appState.popBack() },
                    onPlay = { task, completedTasks ->
                        val targetPath = task.localPath ?: return@DownloadsScreen
                        val targetFile = File(targetPath)
                        if (!targetFile.isFile) return@DownloadsScreen
                        val playlist = completedTasks.mapNotNull { entry ->
                            val path = entry.localPath ?: return@mapNotNull null
                            val file = File(path)
                            if (!file.isFile) return@mapNotNull null
                            val canonicalUri = entry.remoteUri.ifBlank { Uri.fromFile(file).toString() }
                            VideoMediaItem(
                                id = entry.id.hashCode().toLong(),
                                uriString = canonicalUri,
                                displayName = entry.fileName,
                                durationMs = 0L,
                                sizeBytes = entry.totalBytes.takeIf { it > 0L } ?: file.length(),
                                width = 0,
                                height = 0,
                                dateModified = entry.completedAtMs ?: entry.updatedAtMs,
                                folderName = "Downloads",
                            )
                        }
                        val targetCanonicalUri = task.remoteUri.ifBlank { Uri.fromFile(targetFile).toString() }
                        val targetItem = playlist.firstOrNull {
                            it.id == task.id.hashCode().toLong() || it.uriString == targetCanonicalUri
                        } ?: VideoMediaItem(
                            id = task.id.hashCode().toLong(),
                            uriString = targetCanonicalUri,
                            displayName = task.fileName,
                            durationMs = 0L,
                            sizeBytes = task.totalBytes.takeIf { it > 0L } ?: targetFile.length(),
                            width = 0,
                            height = 0,
                            dateModified = task.completedAtMs ?: task.updatedAtMs,
                            folderName = "Downloads",
                        )
                        launchVideo(targetItem, playlist.ifEmpty { listOf(targetItem) })
                    },
                    modifier = Modifier.fillMaxSize(),
                    viewModel = hiltViewModel(),
                )
            }
            entry<Screen.Player> { playerScreen ->
                val playerViewModel: PlayerViewModel = hiltViewModel()
                // The player scene is disposed only once its exit transition is over. Guarding on the
                // back stack keeps a configuration-change replay (which also disposes composition)
                // from being mistaken for the user leaving.
                DisposableEffect(playerScreen) {
                    onDispose {
                        if (!appState.isPlayerOnStack) onPlayerExited()
                    }
                }
                val targetInitUri = if (sessionInfo.isActive && sessionInfo.activeUri != null) {
                    sessionInfo.activeUri
                } else {
                    playerScreen.uri
                }
                LaunchedEffect(playerScreen, isResolvingExternal) {
                    if (!isResolvingExternal && !sessionInfo.isActive) {
                        playerViewModel.initialize(targetInitUri)
                    }
                }
                PlayerScreen(
                    viewModel = playerViewModel,
                    currentUri = targetInitUri ?: playerScreen.uri,
                    isActiveDestination = appState.currentScreen is Screen.Player,
                    isExitingDestination = !appState.isPlayerOnStack,
                    isRootDestination = appState.backStack.size == 1 && appState.currentScreen is Screen.Player,
                    onBack = {
                        if (appState.popBack() == null) onFinish()
                    },
                    onOpenSettings = {
                        appState.navigateToSettings()
                    },
                    onOpenOnlineSubtitleSources = {
                        appState.openOnlineSubtitleSourcesFromPlayer(isTwoPane)
                    },
                    onOpenAiSubtitleSettings = {
                        appState.openAiSubtitleSettingsFromPlayer(isTwoPane)
                    },
                    onOpenDiagnostics = {
                        appState.openDiagnosticsFromPlayer(isTwoPane)
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.Settings>(
                metadata = GyroListDetailSceneStrategy.listPane(
                    group = GyroListDetailSceneStrategy.GROUP_SETTINGS,
                    placeholder = {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            GyroEmptyState(
                                icon = GyroIcons.Settings,
                                title = stringResource(R.string.settings_two_pane_placeholder_title),
                                description = stringResource(R.string.settings_two_pane_placeholder_desc),
                            )
                        }
                    },
                ),
            ) {
                SettingsScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        if (appState.popSettings() == null) onFinish()
                    },
                    onOpenFolderManagement = {
                        appState.openSettingsDetail(Screen.FolderManagement, isTwoPane)
                    },
                    onNavigateToStorageManagement = {
                        appState.openSettingsDetail(Screen.StorageManagement, isTwoPane)
                    },
                    onNavigateToDownloads = {
                        appState.openSettingsDetail(Screen.Downloads, isTwoPane)
                    },
                    onNavigateToBackupRestore = {
                        appState.openSettingsDetail(Screen.BackupRestore, isTwoPane)
                    },
                    onNavigateToGestures = {
                        appState.openSettingsDetail(Screen.GestureSettings, isTwoPane)
                    },
                    onNavigateToVideoRendering = {
                        appState.openSettingsDetail(Screen.VideoRenderingSettings, isTwoPane)
                    },
                    onNavigateToAudio = {
                        appState.openSettingsDetail(Screen.AudioSettings, isTwoPane)
                    },
                    onNavigateToSubtitle = {
                        appState.openSettingsDetail(Screen.SubtitleSettings, isTwoPane)
                    },
                    onNavigateToDanmaku = {
                        appState.openSettingsDetail(Screen.DanmakuSettings, isTwoPane)
                    },
                    onNavigateToDebugMenu = { appState.openSettingsDetail(Screen.DebugMenu, isTwoPane) },
                    onNavigateToAbout = { appState.openSettingsDetail(Screen.About, isTwoPane) },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.AudioSettings>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_SETTINGS),
            ) {
                AudioSettingsScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        if (appState.popBack() == null) onFinish()
                    },
                    onNavigateToMpvConfig = {
                        appState.openSettingsDetail(Screen.MpvConfigEditor, isTwoPane)
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.SubtitleSettings>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_SETTINGS),
            ) {
                SubtitleSettingsScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        if (appState.popBack() == null) onFinish()
                    },
                    onNavigateToOnlineSubtitleSources = {
                        appState.navigateToOnlineSubtitleSources()
                    },
                    onNavigateToAiSubtitleSettings = {
                        appState.navigateToAiSubtitleSettings()
                    },
                    onNavigateToSubtitleFonts = {
                        appState.navigateToSubtitleFonts()
                    },
                    onNavigateToMpvConfig = {
                        appState.openSettingsDetail(Screen.MpvConfigEditor, isTwoPane)
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.DanmakuSettings>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_SETTINGS),
            ) {
                DanmakuSettingsScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        if (appState.popBack() == null) onFinish()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.SubtitleFonts>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_SETTINGS),
            ) {
                SubtitleFontsScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        if (appState.popBack() == null) onFinish()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.OnlineSubtitleSources>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_SETTINGS),
            ) {
                OnlineSubtitleSourcesScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        if (appState.popBack() == null) onFinish()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.AiSubtitleSettings>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_SETTINGS),
            ) {
                AiSubtitleSettingsScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        if (appState.popBack() == null) onFinish()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.VideoRenderingSettings>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_SETTINGS),
            ) {
                VideoRenderingSettingsScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        if (appState.popBack() == null) onFinish()
                    },
                    onNavigateToMpvConfig = {
                        appState.openSettingsDetail(Screen.MpvConfigEditor, isTwoPane)
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.FolderManagement>(
                metadata = GyroListDetailSceneStrategy.detailPane(
                    GyroListDetailSceneStrategy.GROUP_HOME,
                    GyroListDetailSceneStrategy.GROUP_SETTINGS,
                ),
            ) {
                FolderManagementScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        if (appState.popBack() == null) onFinish()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.StorageManagement>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_SETTINGS),
            ) {
                StorageManagementScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        if (appState.popBack() == null) onFinish()
                    },
                    onNavigateToDownloads = {
                        appState.openSettingsDetail(Screen.Downloads, isTwoPane)
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.BackupRestore>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_SETTINGS),
            ) {
                BackupRestoreScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        if (appState.popBack() == null) onFinish()
                    },
                    onAddWebDavSource = {
                        appState.backStack.add(
                            Screen.RemoteSourceEditor(
                                initialType = RemoteSourceType.WEBDAV,
                                browseAfterSave = false,
                            ),
                        )
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.About>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_SETTINGS),
            ) {
                AboutScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        if (appState.popBack() == null) onFinish()
                    },
                    onNavigateToDiagnostics = {
                        appState.openSettingsDetail(Screen.Diagnostics, isTwoPane)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            entry<Screen.Diagnostics>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_SETTINGS),
            ) {
                DiagnosticsScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        if (appState.popBack() == null) onFinish()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.DebugMenu>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_SETTINGS),
            ) {
                DebugMenuScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        if (appState.popBack() == null) onFinish()
                    },
                    onNavigateToMpvConfig = {
                        appState.openSettingsDetail(Screen.MpvConfigEditor, isTwoPane)
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.MpvConfigEditor>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_SETTINGS),
            ) {
                MpvConfigEditorScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        if (appState.popBack() == null) onFinish()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.GestureSettings>(
                metadata = GyroListDetailSceneStrategy.detailPane(GyroListDetailSceneStrategy.GROUP_SETTINGS),
            ) {
                GestureSettingsScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        if (appState.popBack() == null) onFinish()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
            )
            if (!isTwoPane) {
                HomeBottomChromeOverlay(
                    hostState = homeBottomChromeHost,
                    activeTab = activeHomeTab,
                    onSelectTab = ::selectHomeTab,
                )
            }
        }
    }
}
