package dev.gyro.feature.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.SnackbarKind
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.common.permission.MediaPermissionSnapshot
import dev.gyro.core.common.permission.MediaPermissionState
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.control.GyroCircleActionButton
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.component.chrome.rememberCollapseProgress
import dev.gyro.core.designsystem.component.platform.rememberLocalNetworkPermissionRunner
import dev.gyro.core.designsystem.component.platform.rememberMediaPermissionController
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.navigation.SearchScope
import dev.gyro.core.ui.handleMediaItemActionOutcome
import dev.gyro.feature.library.HomeLocalTab
import dev.gyro.feature.library.LocalLibraryUiState
import dev.gyro.feature.library.LocalLibraryViewModel
import dev.gyro.feature.playlist.FavoritesUiState
import dev.gyro.feature.playlist.FavoritesViewModel
import dev.gyro.feature.playlist.HomePlaylistTab
import dev.gyro.feature.playlist.PlaylistSelectionState
import dev.gyro.feature.remote.HomeNetworkTab
import dev.gyro.feature.remote.NetworkSourceSortOrder
import dev.gyro.feature.remote.NetworkSourceViewMode
import dev.gyro.feature.remote.NetworkSourcesUiEvent
import dev.gyro.feature.remote.NetworkSourcesViewModel
import kotlinx.coroutines.launch

enum class HomeTab {
    LOCAL,
    NETWORK,
    PLAYLIST,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    localViewModel: LocalLibraryViewModel,
    networkViewModel: NetworkSourcesViewModel,
    onOpenFolder: (FolderId) -> Unit,
    onOpenAllVideos: () -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    modifier: Modifier = Modifier,
    onPlayPlaylistWithHeaders: (VideoMediaItem, List<VideoMediaItem>, Map<String, String>) -> Unit = { item, list, _ ->
        onPlayVideo(item, list)
    },
    onOpenSingleUri: (Uri) -> Unit = {},
    onOpenSingleUriWithTitle: (Uri, String?) -> Unit = { uri, _ -> onOpenSingleUri(uri) },
    onOpenStreamWithHeaders: (Uri, Map<String, String>) -> Unit = { uri, _ -> onOpenSingleUri(uri) },
    onOpenSettings: () -> Unit = {},
    onOpenRemoteSource: (String) -> Unit = {},
    onOpenRemoteBrowser: (sourceId: String, initialPath: String?) -> Unit = { id, _ -> onOpenRemoteSource(id) },
    onOpenCollection: (folderId: String, title: String) -> Unit = { _, _ -> },
    onEditRemoteSource: (String?) -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onOpenFolderManagement: () -> Unit = {},
    onOpenSearch: (SearchScope) -> Unit = {},
    onWarmUpPlayer: () -> Unit = {},
    selectedRemoteSourceId: String? = null,
    favoritesViewModel: FavoritesViewModel? = null,
    onTabChanged: (HomeTab) -> Unit = {},
) {
    val uiState by localViewModel.uiState.collectAsStateWithLifecycle()
    val resumeRecord by localViewModel.resumeRecord.collectAsStateWithLifecycle()
    val favoritesState = favoritesViewModel?.state?.collectAsStateWithLifecycle()?.value ?: FavoritesUiState()
    val favoriteFolders = favoritesState.allFolders
    val remoteSources by networkViewModel.remoteSources.collectAsStateWithLifecycle()
    val remoteConnectionStatuses by networkViewModel.remoteConnectionStatuses.collectAsStateWithLifecycle()
    val isRefreshingRemoteSources by networkViewModel.isRefreshingRemoteSources.collectAsStateWithLifecycle()
    val isResolvingStream by networkViewModel.isResolvingStream.collectAsStateWithLifecycle()
    val networkSourceViewMode by networkViewModel.viewMode.collectAsStateWithLifecycle()
    val networkSourceSortOrder by networkViewModel.sortOrder.collectAsStateWithLifecycle()
    val resources = LocalResources.current

    // 首页就绪且短暂空闲后预热 mpv native 核心
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(1_500)
        onWarmUpPlayer()
    }

    val permissionController = rememberMediaPermissionController(
        state = MediaPermissionState(
            snapshot = MediaPermissionSnapshot(
                granted = uiState.hasPermission,
                isPartial = uiState.isPartialPermission,
            ),
            isPermanentlyDenied = uiState.isPermissionPermanentlyDenied,
        ),
        onBeginPrompt = localViewModel::beginMediaPermissionRequest,
        onResolvePrompt = localViewModel::resolveMediaPermissionRequest,
        onReturnedFromSettings = localViewModel::onReturnedFromMediaSettings,
    )

    val snackbarHostState = LocalSnackbarHostState.current
    val coroutineScope = rememberCoroutineScope()
    val localNetworkDeniedMsg = stringResource(R.string.remote_local_network_permission_required)
    val withLocalNetworkPermission = rememberLocalNetworkPermissionRunner()

    val context = androidx.compose.ui.platform.LocalContext.current
    val openSingleVideoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val displayName = runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
                }
            }.getOrNull()
            localViewModel.openLocalFileUri(
                uri = uri,
                displayName = displayName,
                onPlaySingle = onOpenSingleUri,
                onPlayPlaylist = onPlayPlaylistWithHeaders,
            )
        }
    }

    LaunchedEffect(networkViewModel) {
        networkViewModel.events.collect { event ->
            when (event) {
                is NetworkSourcesUiEvent.ActionFeedback -> {
                    handleMediaItemActionOutcome(
                        outcome = event.outcome,
                        resources = resources,
                        snackbarHostState = snackbarHostState,
                    )
                }
                is NetworkSourcesUiEvent.ShowMessage -> {
                    snackbarHostState.showTransient(event.message)
                }
            }
        }
    }

    HomeContent(
        uiState = uiState,
        resumeRecord = resumeRecord,
        remoteSources = remoteSources,
        remoteConnectionStatuses = remoteConnectionStatuses,
        isRefreshingRemoteSources = isRefreshingRemoteSources,
        selectedRemoteSourceId = selectedRemoteSourceId,
        networkSourceViewMode = networkSourceViewMode,
        networkSourceSortOrder = networkSourceSortOrder,
        snackbarHostState = snackbarHostState,
        onOpenFolder = onOpenFolder,
        onOpenAllVideos = onOpenAllVideos,
        onPlayVideo = onPlayVideo,
        onResolveFolderQueue = localViewModel::playbackQueueFor,
        onOpenUri = onOpenSingleUri,
        onOpenUriWithTitle = onOpenSingleUriWithTitle,
        onOpenRemoteSource = { id ->
            withLocalNetworkPermission(
                onGranted = { onOpenRemoteSource(id) },
                onDenied = {
                    coroutineScope.launch {
                        snackbarHostState.showTransient(localNetworkDeniedMsg, SnackbarKind.ERROR)
                    }
                },
            )
        },
        onOpenRemoteBrowser = { id, initialPath ->
            withLocalNetworkPermission(
                onGranted = { onOpenRemoteBrowser(id, initialPath) },
                onDenied = {
                    coroutineScope.launch {
                        snackbarHostState.showTransient(localNetworkDeniedMsg, SnackbarKind.ERROR)
                    }
                },
            )
        },
        onEditRemoteSource = onEditRemoteSource,
        onOpenCollection = onOpenCollection,
        onDeleteRemoteSource = { networkViewModel.deleteRemoteSource(it) },
        onRefreshRemoteSources = { networkViewModel.refreshRemoteSources(it) },
        onTestRemoteSource = { networkViewModel.testRemoteSource(it) },
        onOpenHistory = onOpenHistory,
        onOpenDownloads = onOpenDownloads,
        onOpenSearch = onOpenSearch,
        onAddFavorite = { uri, title, parentId -> networkViewModel.addFavorite(uri, title, parentId) },
        onAddFavoriteToNewFolder = { uri, title, folderName ->
            networkViewModel.addFavoriteToNewFolder(uri, title, folderName)
        },
        onOpenSettings = onOpenSettings,
        onRequestPermission = { permissionController.requestOrManage(openSettingsWhenGranted = false) },
        onSelectPartialVideos = { permissionController.launchSystemPrompt() },
        onOpenAppSettings = { permissionController.openSettings() },
        onPickVideoToPlay = { openSingleVideoPicker.launch(LOCAL_FILE_PICKER_MIME_TYPES) },
        isPermissionPermanentlyDenied = uiState.isPermissionPermanentlyDenied,
        onOpenFolderManagement = onOpenFolderManagement,
        onHideFolder = { folderId, displayName ->
            localViewModel.hideFolder(folderId)
            coroutineScope.launch {
                snackbarHostState.showTransient(
                    resources.getString(R.string.folder_hidden_toast_fmt, displayName),
                    SnackbarKind.CONFIRM,
                )
            }
        },
        onSelectLocalFolderViewMode = localViewModel::setLocalFolderViewMode,
        onSelectLocalFolderSortOrder = localViewModel::setLocalFolderSortOrder,
        onSelectNetworkSourceViewMode = networkViewModel::setViewMode,
        onSelectNetworkSourceSortOrder = networkViewModel::setSortOrder,
        onRefresh = { localViewModel.refreshVideos() },
        onPlayNetworkStream = { uri ->
            networkViewModel.recordNetworkStream(uri)
            onOpenSingleUri(uri)
        },
        onPlayNetworkStreamWithHeaders = { uri, headers ->
            networkViewModel.recordNetworkStream(uri, headers)
            onOpenStreamWithHeaders(uri, headers)
        },
        isResolvingStream = isResolvingStream,
        onSubmitNetworkLink = { url, headers, favoriteFolderId, newFolderName, onDone ->
            networkViewModel.openNetworkLink(
                url = url,
                headers = headers,
                favoriteFolderId = favoriteFolderId,
                newFolderName = newFolderName,
                onPlaySingle = { targetUri, effectiveHeaders ->
                    if (effectiveHeaders.isNotEmpty()) {
                        onOpenStreamWithHeaders(targetUri, effectiveHeaders)
                    } else {
                        onOpenSingleUri(targetUri)
                    }
                },
                onPlayPlaylist = onPlayPlaylistWithHeaders,
                onDone = onDone,
            )
        },
        onShowMessage = { message ->
            coroutineScope.launch { snackbarHostState.showTransient(message) }
        },
        favoriteFolders = favoriteFolders,
        favoritesViewModel = favoritesViewModel,
        onTabChanged = onTabChanged,
        modifier = modifier
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeContent(
    uiState: LocalLibraryUiState,
    remoteSources: List<RemoteSource>,
    onOpenFolder: (FolderId) -> Unit,
    onOpenAllVideos: () -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onOpenSettings: () -> Unit,
    onRequestPermission: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    remoteConnectionStatuses: Map<String, dev.gyro.core.data.remote.RemoteConnectionStatus> = emptyMap(),
    isRefreshingRemoteSources: Boolean = false,
    selectedRemoteSourceId: String? = null,
    resumeRecord: PlaybackProgress? = null,
    networkSourceViewMode: NetworkSourceViewMode = NetworkSourceViewMode.GRID,
    networkSourceSortOrder: NetworkSourceSortOrder = NetworkSourceSortOrder(),
    onResolveFolderQueue: suspend (FolderId?) -> List<VideoMediaItem> = { emptyList() },
    onOpenRemoteSource: (String) -> Unit = {},
    onOpenRemoteBrowser: (sourceId: String, initialPath: String?) -> Unit = { id, _ -> onOpenRemoteSource(id) },
    onOpenCollection: (folderId: String, title: String) -> Unit = { _, _ -> },
    onEditRemoteSource: (String?) -> Unit = {},
    onDeleteRemoteSource: (String) -> Unit = {},
    onRefreshRemoteSources: (Boolean) -> Unit = {},
    onTestRemoteSource: (RemoteSource) -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onAddFavorite: (String, String, String) -> Unit = { _, _, _ -> },
    onAddFavoriteToNewFolder: (String, String, String) -> Unit = { _, _, _ -> },
    favoriteFolders: List<FavoriteNode> = emptyList(),
    onOpenUri: (Uri) -> Unit = {},
    onOpenUriWithTitle: (Uri, String?) -> Unit = { uri, _ -> onOpenUri(uri) },
    onPlayNetworkStream: (Uri) -> Unit = {},
    onPlayNetworkStreamWithHeaders: (Uri, Map<String, String>) -> Unit = { uri, _ -> onPlayNetworkStream(uri) },
    isResolvingStream: Boolean = false,
    onSubmitNetworkLink: ((
        url: String,
        headers: Map<String, String>,
        favoriteFolderId: String?,
        newFolderName: String?,
        onDone: () -> Unit,
    ) -> Unit)? = null,
    onShowMessage: (String) -> Unit = {},
    onAddCustomFolder: () -> Unit = {},
    onOpenFolderManagement: () -> Unit = {},
    onSelectPartialVideos: () -> Unit = onRequestPermission,
    onOpenAppSettings: () -> Unit = onRequestPermission,
    onPickVideoToPlay: () -> Unit = {},
    onOpenSearch: (SearchScope) -> Unit = {},
    onHideFolder: (folderId: FolderId, displayName: String) -> Unit = { _, _ -> },
    onSelectLocalFolderViewMode: (dev.gyro.core.ui.FolderViewMode) -> Unit = {},
    onSelectLocalFolderSortOrder: (dev.gyro.feature.library.FolderSortOrder) -> Unit = {},
    onSelectNetworkSourceViewMode: (NetworkSourceViewMode) -> Unit = {},
    onSelectNetworkSourceSortOrder: (NetworkSourceSortOrder) -> Unit = {},
    isPermissionPermanentlyDenied: Boolean = false,
    snackbarHostState: SnackbarHostState = LocalSnackbarHostState.current,
    favoritesViewModel: FavoritesViewModel? = null,
    onTabChanged: (HomeTab) -> Unit = {},
) {
    var currentTab by rememberSaveable { mutableStateOf(HomeTab.LOCAL) }
    var showStreamDialog by remember { mutableStateOf(false) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    val playlistSelectionState = remember { PlaylistSelectionState() }
    val isPlaylistSelectionMode = currentTab == HomeTab.PLAYLIST && playlistSelectionState.isSelectionMode
    val hideBottomChrome = isPlaylistSelectionMode

    val favoritesState = favoritesViewModel?.state?.collectAsStateWithLifecycle()?.value ?: FavoritesUiState()
    val playlistViewMode = favoritesViewModel?.viewMode?.collectAsStateWithLifecycle()?.value
        ?: dev.gyro.feature.playlist.PlaylistViewMode.LIST

    val localGridState = rememberLazyGridState()
    val localListState = rememberLazyGridState()
    val networkListState = rememberLazyListState()
    val playlistGridState = rememberLazyGridState()
    val playlistListState = rememberLazyGridState()
    val coroutineScope = rememberCoroutineScope()
    val localCollapseState = rememberCollapseProgress(localGridState)
    val localListCollapseState = rememberCollapseProgress(localListState)
    val networkCollapseState = rememberCollapseProgress(networkListState)
    val playlistCollapseState = rememberCollapseProgress(playlistGridState)
    val playlistListCollapseState = rememberCollapseProgress(playlistListState)
    val collapseProgressProvider: () -> Float = {
        when (currentTab) {
            HomeTab.LOCAL -> {
                if (uiState.localFolderViewMode == dev.gyro.core.ui.FolderViewMode.GRID) {
                    localCollapseState.value
                } else {
                    localListCollapseState.value
                }
            }
            HomeTab.NETWORK -> networkCollapseState.value
            HomeTab.PLAYLIST -> {
                if (playlistViewMode == dev.gyro.feature.playlist.PlaylistViewMode.GRID) {
                    playlistCollapseState.value
                } else {
                    playlistListCollapseState.value
                }
            }
        }
    }
    val topScrimAlphaProvider: () -> Float = {
        val p = collapseProgressProvider().coerceIn(0f, 1f)
        FastOutSlowInEasing.transform(((p - 0.15f) / 0.70f).coerceIn(0f, 1f))
    }


    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        topScrimAlphaProvider = topScrimAlphaProvider,
        applyImePadding = false,
        contentMaxWidth = if (currentTab == HomeTab.LOCAL) {
            GyroAdaptiveWidthDefaults.FolderGridMaxWidth
        } else {
            GyroAdaptiveWidthDefaults.MediaListMaxWidth
        },
        topBar = {
            HomeTopBar(
                currentTab = currentTab,
                onOpenHistory = onOpenHistory,
                onOpenDownloads = onOpenDownloads,
                onOpenSearch = onOpenSearch,
                onOpenFolderManagement = onOpenFolderManagement,
                onAddRemoteSource = { onEditRemoteSource(null) },
                isPartialPermission = uiState.isPartialPermission,
                hasOfflineDownloads = uiState.offlineDownloads.hasAny,
                onSelectPartialVideos = onSelectPartialVideos,
                onPickLocalFile = onPickVideoToPlay,
                onOpenSettings = onOpenSettings,
                collapseProgressProvider = collapseProgressProvider,
                isSelectionMode = isPlaylistSelectionMode,
                selectedCount = playlistSelectionState.selectedCount,
                allSelected = playlistSelectionState.allSelected,
                onClearSelection = playlistSelectionState::clear,
                onToggleSelectAll = playlistSelectionState::toggleSelectAll,
            )
        },
        floatingBottomBar = if (!hideBottomChrome) {
            {
                GyroFloatingNavigationBar(
                    currentTab = currentTab,
                    onTabSelected = { tab ->
                        val changed = tab != currentTab
                        currentTab = tab
                        if (changed) {
                            playlistSelectionState.clear()
                            onTabChanged(tab)
                        }
                    },
                )
            }
        } else {
            null
        },
        floatingActionButton = if (!hideBottomChrome) {
            {
                val baseContainer = if (GyroColors.IsDark) GyroColors.SurfaceVariant else GyroColors.Surface
                val fabIcon = when (currentTab) {
                    HomeTab.LOCAL -> GyroIcons.Play
                    HomeTab.NETWORK -> GyroIcons.Link
                    HomeTab.PLAYLIST -> GyroIcons.Add
                }
                val fabDescription = when (currentTab) {
                    HomeTab.LOCAL -> stringResource(R.string.home_continue_watching)
                    HomeTab.NETWORK -> stringResource(R.string.action_open_network_stream)
                    HomeTab.PLAYLIST -> stringResource(R.string.playlist_new)
                }
                Box(
                    modifier = Modifier.size(60.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    GyroCircleActionButton(
                        onClick = {
                            when (currentTab) {
                                HomeTab.LOCAL -> {
                                    val readyFeed = uiState.mediaFeed as? MediaFeedState.Ready
                                    val firstLocalVideo = readyFeed?.rawVideos?.firstOrNull()
                                    when {
                                        resumeRecord != null -> {
                                            val matched = readyFeed?.rawVideos?.firstOrNull {
                                                it.uriString == resumeRecord.uriString
                                            }
                                            if (matched != null) {
                                                coroutineScope.launch {
                                                    val folderQueue = onResolveFolderQueue(matched.typedFolderId)
                                                    onPlayVideo(matched, folderQueue.ifEmpty { listOf(matched) })
                                                }
                                            } else {
                                                onOpenUriWithTitle(
                                                    resumeRecord.uriString.toUri(),
                                                    resumeRecord.title.takeIf { it.isNotBlank() },
                                                )
                                            }
                                        }
                                        firstLocalVideo != null -> {
                                            coroutineScope.launch {
                                                val queue = onResolveFolderQueue(null)
                                                onPlayVideo(firstLocalVideo, queue.ifEmpty { listOf(firstLocalVideo) })
                                            }
                                        }
                                        else -> onPickVideoToPlay()
                                    }
                                }
                                HomeTab.NETWORK -> showStreamDialog = true
                                HomeTab.PLAYLIST -> showCreatePlaylistDialog = true
                            }
                        },
                        icon = fabIcon,
                        contentDescription = fabDescription,
                        size = 60.dp,
                        iconSize = 26.dp,
                        containerColor = baseContainer,
                        contentColor = GyroColors.Primary,
                        border = null,
                    )
                }
            }
        } else {
            null
        },
    ) { contentPadding ->
        when (currentTab) {
            HomeTab.LOCAL -> {
                HomeLocalTab(
                    uiState = uiState,
                    onOpenFolder = onOpenFolder,
                    onOpenAllVideos = onOpenAllVideos,
                    onOpenDownloads = onOpenDownloads,
                    onRequestPermission = onRequestPermission,
                    onAddCustomFolder = onAddCustomFolder,
                    onOpenFolderManagement = onOpenFolderManagement,
                    onSelectPartialVideos = onSelectPartialVideos,
                    onOpenAppSettings = onOpenAppSettings,
                    onHideFolder = onHideFolder,
                    onSelectViewMode = onSelectLocalFolderViewMode,
                    onSelectSortOrder = onSelectLocalFolderSortOrder,
                    onRefresh = onRefresh,
                    isPermissionPermanentlyDenied = isPermissionPermanentlyDenied,
                    gridState = localGridState,
                    listState = localListState,
                    collapseProgressProvider = collapseProgressProvider,
                    contentPadding = contentPadding,
                )
            }
            HomeTab.NETWORK -> {
                HomeNetworkTab(
                    remoteSources = remoteSources,
                    remoteConnectionStatuses = remoteConnectionStatuses,
                    isRefreshingRemoteSources = isRefreshingRemoteSources,
                    selectedRemoteSourceId = selectedRemoteSourceId,
                    favoriteFolders = favoriteFolders,
                    onOpenRemoteSource = onOpenRemoteSource,
                    onEditRemoteSource = onEditRemoteSource,
                    onDeleteRemoteSource = onDeleteRemoteSource,
                    onRefreshRemoteSources = onRefreshRemoteSources,
                    onTestRemoteSource = onTestRemoteSource,
                    onPlayNetworkStream = onPlayNetworkStream,
                    onPlayNetworkStreamWithHeaders = onPlayNetworkStreamWithHeaders,
                    isResolvingStream = isResolvingStream,
                    onSubmitNetworkLink = onSubmitNetworkLink,
                    onAddFavorite = onAddFavorite,
                    onAddFavoriteToNewFolder = onAddFavoriteToNewFolder,
                    showStreamDialog = showStreamDialog,
                    onOpenStreamDialog = { showStreamDialog = true },
                    onDismissStreamDialog = { showStreamDialog = false },
                    listState = networkListState,
                    collapseProgressProvider = collapseProgressProvider,
                    viewMode = networkSourceViewMode,
                    sortOrder = networkSourceSortOrder,
                    onSelectViewMode = onSelectNetworkSourceViewMode,
                    onSelectSortOrder = onSelectNetworkSourceSortOrder,
                    contentPadding = contentPadding,
                )
            }
            HomeTab.PLAYLIST -> {
                HomePlaylistTab(
                    favoritesState = favoritesState,
                    favoritesViewModel = favoritesViewModel,
                    onPlayVideo = onPlayVideo,
                    onOpenUri = onOpenUri,
                    onOpenRemoteBrowser = onOpenRemoteBrowser,
                    onOpenCollection = onOpenCollection,
                    onShowMessage = onShowMessage,
                    showCreatePlaylistDialog = showCreatePlaylistDialog,
                    onOpenCreatePlaylistDialog = { showCreatePlaylistDialog = true },
                    onDismissCreatePlaylistDialog = { showCreatePlaylistDialog = false },
                    gridState = playlistGridState,
                    listState = playlistListState,
                    collapseProgressProvider = collapseProgressProvider,
                    selectionState = playlistSelectionState,
                    contentPadding = contentPadding,
                )
            }
        }
    }
}

private val LOCAL_FILE_PICKER_MIME_TYPES = arrayOf(
    "video/*",
    "audio/x-mpegurl",
    "application/vnd.apple.mpegurl",
    "application/x-mpegurl",
)
