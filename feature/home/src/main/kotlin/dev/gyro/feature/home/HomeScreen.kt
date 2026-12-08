package dev.gyro.feature.home

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.common.permission.MediaPermissionSnapshot
import dev.gyro.core.common.permission.MediaPermissionState
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroCircleActionButton
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroSnackbarHost
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.MediaActionItem
import dev.gyro.core.designsystem.component.rememberCollapseProgress
import dev.gyro.core.designsystem.component.rememberLocalNetworkPermissionRunner
import dev.gyro.core.designsystem.component.rememberMediaPermissionController
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.feature.home.component.GyroFloatingNavigationBar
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
    onOpenFolderManagement: () -> Unit = {},
    onOpenSearch: () -> Unit = onOpenAllVideos,
    onWarmUpPlayer: () -> Unit = {},
    selectedRemoteSourceId: String? = null,
    favoritesViewModel: FavoritesViewModel? = null,
    onTabChanged: (HomeTab) -> Unit = {},
) {
    val uiState by localViewModel.uiState.collectAsStateWithLifecycle()
    val resumeRecord by localViewModel.resumeRecord.collectAsStateWithLifecycle()
    val favoritesState = favoritesViewModel?.state?.collectAsStateWithLifecycle()?.value ?: FavoritesUiState()
    val favoriteFolders = favoritesState.allFolders
    val networkHistory by networkViewModel.recentNetworkStreams.collectAsStateWithLifecycle()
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

    val snackbarHostState = remember { SnackbarHostState() }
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
                is HomeUiEvent.ActionFeedback -> {
                    handleMediaItemActionOutcome(
                        outcome = event.outcome,
                        resources = resources,
                        snackbarHostState = snackbarHostState,
                    )
                }
                is HomeUiEvent.ShowMessage -> {
                    snackbarHostState.showSnackbar(event.message)
                }
            }
        }
    }

    HomeContent(
        uiState = uiState,
        resumeRecord = resumeRecord,
        history = networkHistory,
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
                        snackbarHostState.showSnackbar(localNetworkDeniedMsg)
                    }
                },
            )
        },
        onOpenRemoteBrowser = { id, initialPath ->
            withLocalNetworkPermission(
                onGranted = { onOpenRemoteBrowser(id, initialPath) },
                onDenied = {
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar(localNetworkDeniedMsg)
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
                snackbarHostState.showSnackbar(
                    resources.getString(R.string.folder_hidden_toast_fmt, displayName),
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
        onOpenExistingNetworkStream = { uri ->
            networkViewModel.openNetworkLink(
                url = uri.toString(),
                onPlaySingle = { targetUri, _ -> onOpenSingleUri(targetUri) },
                onPlayPlaylist = onPlayPlaylistWithHeaders,
            )
        },
        onShowMessage = { message ->
            coroutineScope.launch { snackbarHostState.showSnackbar(message) }
        },
        onDeletePlaybackRecord = { uriString ->
            networkViewModel.deletePlaybackRecord(uriString.toUri())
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
    history: List<PlaybackProgress>,
    remoteSources: List<RemoteSource>,
    remoteConnectionStatuses: Map<String, dev.gyro.core.data.remote.RemoteConnectionStatus> = emptyMap(),
    isRefreshingRemoteSources: Boolean = false,
    selectedRemoteSourceId: String? = null,
    resumeRecord: PlaybackProgress? = null,
    networkSourceViewMode: NetworkSourceViewMode = NetworkSourceViewMode.GRID,
    networkSourceSortOrder: NetworkSourceSortOrder = NetworkSourceSortOrder(),
    onOpenFolder: (FolderId) -> Unit,
    onOpenAllVideos: () -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onResolveFolderQueue: suspend (FolderId?) -> List<VideoMediaItem> = { emptyList() },
    onOpenSettings: () -> Unit,
    onRequestPermission: () -> Unit,
    onRefresh: () -> Unit,
    onOpenRemoteSource: (String) -> Unit = {},
    onOpenRemoteBrowser: (sourceId: String, initialPath: String?) -> Unit = { id, _ -> onOpenRemoteSource(id) },
    onOpenCollection: (folderId: String, title: String) -> Unit = { _, _ -> },
    onEditRemoteSource: (String?) -> Unit = {},
    onDeleteRemoteSource: (String) -> Unit = {},
    onRefreshRemoteSources: (Boolean) -> Unit = {},
    onTestRemoteSource: (RemoteSource) -> Unit = {},
    onOpenHistory: () -> Unit = {},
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
    onOpenExistingNetworkStream: (Uri) -> Unit = onOpenUri,
    onShowMessage: (String) -> Unit = {},
    onDeletePlaybackRecord: (String) -> Unit = {},
    onAddCustomFolder: () -> Unit = {},
    onOpenFolderManagement: () -> Unit = {},
    onSelectPartialVideos: () -> Unit = onRequestPermission,
    onOpenAppSettings: () -> Unit = onRequestPermission,
    onPickVideoToPlay: () -> Unit = {},
    onOpenSearch: () -> Unit = onOpenAllVideos,
    onHideFolder: (folderId: FolderId, displayName: String) -> Unit = { _, _ -> },
    onSelectLocalFolderViewMode: (dev.gyro.feature.home.component.FolderViewMode) -> Unit = {},
    onSelectLocalFolderSortOrder: (dev.gyro.feature.home.component.FolderSortOrder) -> Unit = {},
    onSelectNetworkSourceViewMode: (NetworkSourceViewMode) -> Unit = {},
    onSelectNetworkSourceSortOrder: (NetworkSourceSortOrder) -> Unit = {},
    modifier: Modifier = Modifier,
    isPermissionPermanentlyDenied: Boolean = false,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    favoritesViewModel: FavoritesViewModel? = null,
    onTabChanged: (HomeTab) -> Unit = {},
) {
    var currentTab by rememberSaveable { mutableStateOf(HomeTab.LOCAL) }
    var showStreamDialog by remember { mutableStateOf(false) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var isNetworkSearching by rememberSaveable { mutableStateOf(false) }
    var networkSearchQuery by rememberSaveable { mutableStateOf("") }
    var isPlaylistSearching by rememberSaveable { mutableStateOf(false) }
    var playlistSearchQuery by rememberSaveable { mutableStateOf("") }

    BackHandler(enabled = currentTab == HomeTab.NETWORK && isNetworkSearching) {
        isNetworkSearching = false
        networkSearchQuery = ""
    }
    BackHandler(enabled = currentTab == HomeTab.PLAYLIST && isPlaylistSearching) {
        isPlaylistSearching = false
        playlistSearchQuery = ""
    }

    val favoritesState = favoritesViewModel?.state?.collectAsStateWithLifecycle()?.value ?: FavoritesUiState()

    val localGridState = rememberLazyGridState()
    val networkListState = rememberLazyListState()
    val playlistGridState = rememberLazyGridState()
    val coroutineScope = rememberCoroutineScope()
    val localCollapseState = rememberCollapseProgress(localGridState)
    val networkCollapseState = rememberCollapseProgress(networkListState)
    val playlistCollapseState = rememberCollapseProgress(playlistGridState)
    val collapseProgressProvider: () -> Float = {
        when (currentTab) {
            HomeTab.LOCAL -> localCollapseState.value
            HomeTab.NETWORK -> networkCollapseState.value
            HomeTab.PLAYLIST -> playlistCollapseState.value
        }
    }
    val topScrimAlphaProvider: () -> Float = {
        val p = collapseProgressProvider().coerceIn(0f, 1f)
        FastOutSlowInEasing.transform(((p - 0.15f) / 0.70f).coerceIn(0f, 1f))
    }

    val hasLocalAccess = uiState.hasPermission || uiState.hasCustomFolders
    val canSearchNetwork = remember(remoteSources) { remoteSources.isNotEmpty() }
    val canSearchPlaylist = favoritesState.children.isNotEmpty() || favoritesState.allNodes.isNotEmpty()
    val isInlineSearchActive =
        (currentTab == HomeTab.NETWORK && isNetworkSearching) ||
            (currentTab == HomeTab.PLAYLIST && isPlaylistSearching)

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        topScrimAlphaProvider = if (isInlineSearchActive) ({ 1f }) else topScrimAlphaProvider,
        contentMaxWidth = if (currentTab == HomeTab.LOCAL) {
            GyroAdaptiveWidthDefaults.FolderGridMaxWidth
        } else {
            GyroAdaptiveWidthDefaults.MediaListMaxWidth
        },
        snackbarHost = {
            GyroSnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(bottom = 88.dp),
            )
        },
        topBar = {
            HomeTopBar(
                currentTab = currentTab,
                onOpenHistory = onOpenHistory,
                onOpenAllVideos = onOpenAllVideos,
                onOpenSearch = onOpenSearch,
                onOpenFolderManagement = onOpenFolderManagement,
                onAddRemoteSource = { onEditRemoteSource(null) },
                isPartialPermission = uiState.isPartialPermission,
                onSelectPartialVideos = onSelectPartialVideos,
                onPickLocalFile = onPickVideoToPlay,
                onOpenSettings = onOpenSettings,
                canSearchLocal = hasLocalAccess,
                canSearchNetwork = canSearchNetwork,
                isNetworkSearching = isNetworkSearching,
                networkSearchQuery = networkSearchQuery,
                onNetworkSearchQueryChange = { networkSearchQuery = it },
                onToggleNetworkSearch = { active ->
                    isNetworkSearching = active
                    if (!active) networkSearchQuery = ""
                },
                canSearchPlaylist = canSearchPlaylist,
                isPlaylistSearching = isPlaylistSearching,
                playlistSearchQuery = playlistSearchQuery,
                onPlaylistSearchQueryChange = { playlistSearchQuery = it },
                onTogglePlaylistSearch = { active ->
                    isPlaylistSearching = active
                    if (!active) playlistSearchQuery = ""
                },
                collapseProgressProvider = collapseProgressProvider,
            )
        },
        floatingBottomBar = {
            GyroFloatingNavigationBar(
                currentTab = currentTab,
                onTabSelected = { tab ->
                    val changed = tab != currentTab
                    currentTab = tab
                    if (tab != HomeTab.NETWORK && isNetworkSearching) {
                        isNetworkSearching = false
                        networkSearchQuery = ""
                    }
                    if (tab != HomeTab.PLAYLIST && isPlaylistSearching) {
                        isPlaylistSearching = false
                        playlistSearchQuery = ""
                    }
                    if (changed) {
                        onTabChanged(tab)
                    }
                },
            )
        },
        floatingActionButton = {
            if (isInlineSearchActive) return@GyroFloatingPageScaffold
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
                modifier = Modifier.height(56.dp),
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
                    size = 56.dp,
                    iconSize = 26.dp,
                    containerColor = baseContainer,
                    contentColor = GyroColors.Primary,
                    border = null,
                )
            }
        },
    ) { contentPadding ->
        when (currentTab) {
            HomeTab.LOCAL -> {
                HomeLocalTab(
                    uiState = uiState,
                    onOpenFolder = onOpenFolder,
                    onOpenAllVideos = onOpenAllVideos,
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
                    history = history,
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
                    onPlayExistingStream = onOpenExistingNetworkStream,
                    onDeletePlaybackRecord = onDeletePlaybackRecord,
                    onAddFavorite = onAddFavorite,
                    onAddFavoriteToNewFolder = onAddFavoriteToNewFolder,
                    showStreamDialog = showStreamDialog,
                    onOpenStreamDialog = { showStreamDialog = true },
                    onDismissStreamDialog = { showStreamDialog = false },
                    isSearching = isNetworkSearching,
                    searchQuery = networkSearchQuery,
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
                    isSearching = isPlaylistSearching,
                    searchQuery = playlistSearchQuery,
                    gridState = playlistGridState,
                    collapseProgressProvider = collapseProgressProvider,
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
