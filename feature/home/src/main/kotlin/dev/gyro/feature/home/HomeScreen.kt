package dev.gyro.feature.home

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.rememberLocalNetworkPermissionRunner
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FavoritesOverview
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
    viewModel: HomeViewModel,
    onOpenFolder: (String) -> Unit,
    onOpenAllVideos: () -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    modifier: Modifier = Modifier,
    onOpenSingleUri: (Uri) -> Unit = {},
    onOpenStreamWithHeaders: (Uri, Map<String, String>) -> Unit = { uri, _ -> onOpenSingleUri(uri) },
    onOpenSettings: () -> Unit = {},
    onOpenRemoteSource: (String) -> Unit = {},
    onEditRemoteSource: (String?) -> Unit = {},
    onOpenFavorites: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onWarmUpPlayer: () -> Unit = {},
    favoritesViewModel: FavoritesViewModel? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val history by viewModel.recentHistory.collectAsStateWithLifecycle()
    val favoritesOverview by viewModel.favoritesOverview.collectAsStateWithLifecycle()
    val favoriteFolders by viewModel.favoriteFolders.collectAsStateWithLifecycle()
    val remoteSources by viewModel.remoteSources.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // 首页就绪且短暂空闲后预热 mpv native 核心
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(1_500)
        onWarmUpPlayer()
    }

    // Permission Launcher (supports Android 14+ partial media access via READ_MEDIA_VISUAL_USER_SELECTED)
    val requiredPermissions = remember {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                arrayOf(
                    Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                )
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
            }
            else -> {
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }
    }

    val checkPermissions: () -> Unit = {
        val hasFull = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
        val hasPartial = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED

        val granted = hasFull || hasPartial
        val isPartial = hasPartial && !hasFull
        viewModel.onPermissionResult(granted, isPartial)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        checkPermissions()
        viewModel.refreshVideos()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                checkPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val localNetworkDeniedMsg = stringResource(R.string.remote_local_network_permission_required)
    val withLocalNetworkPermission = rememberLocalNetworkPermissionRunner()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is HomeUiEvent.RequestDeleteConsent -> {}
                is HomeUiEvent.ShowMessage -> {
                    snackbarHostState.showSnackbar(event.message)
                }
            }
        }
    }

    HomeContent(
        uiState = uiState,
        history = history,
        favoritesOverview = favoritesOverview,
        favoriteFolders = favoriteFolders,
        remoteSources = remoteSources,
        snackbarHostState = snackbarHostState,
        onOpenFolder = onOpenFolder,
        onOpenAllVideos = onOpenAllVideos,
        onPlayVideo = onPlayVideo,
        onOpenUri = onOpenSingleUri,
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
        onEditRemoteSource = onEditRemoteSource,
        onDeleteRemoteSource = { viewModel.deleteRemoteSource(it) },
        onOpenFavorites = onOpenFavorites,
        onOpenHistory = onOpenHistory,
        onAddFavorite = { uri, title, parentId -> viewModel.addFavorite(uri, title, parentId) },
        onAddFavoriteToNewFolder = { uri, title, folderName ->
            viewModel.addFavoriteToNewFolder(uri, title, folderName)
        },
        onOpenSettings = onOpenSettings,
        onRequestPermission = { permissionLauncher.launch(requiredPermissions) },
        onRefresh = { viewModel.refreshVideos() },
        onPlayNetworkStream = { uri ->
            viewModel.recordNetworkStream(uri)
            onOpenSingleUri(uri)
        },
        onPlayNetworkStreamWithHeaders = { uri, headers ->
            viewModel.recordNetworkStream(uri)
            onOpenStreamWithHeaders(uri, headers)
        },
        onShowMessage = { message ->
            coroutineScope.launch { snackbarHostState.showSnackbar(message) }
        },
        onDeletePlaybackRecord = { uriString ->
            viewModel.deletePlaybackRecord(uriString.toUri())
        },
        onPlayRecordFromStart = { record ->
            viewModel.resetProgressAndPlay(
                uri = record.uriString.toUri(),
                isNetworkStream = record.isRemotePlayback,
                title = record.title,
                durationMs = record.durationMs,
            ) {
                onOpenSingleUri(record.uriString.toUri())
            }
        },
        favoritesViewModel = favoritesViewModel,
        modifier = modifier
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeContent(
    uiState: HomeUiState,
    history: List<PlaybackProgress>,
    favoritesOverview: FavoritesOverview,
    remoteSources: List<RemoteSource>,
    onOpenFolder: (String) -> Unit,
    onOpenAllVideos: () -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onOpenSettings: () -> Unit,
    onRequestPermission: () -> Unit,
    onRefresh: () -> Unit,
    onOpenRemoteSource: (String) -> Unit = {},
    onEditRemoteSource: (String?) -> Unit = {},
    onDeleteRemoteSource: (String) -> Unit = {},
    onOpenFavorites: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onAddFavorite: (String, String, String?) -> Unit = { _, _, _ -> },
    onAddFavoriteToNewFolder: (String, String, String) -> Unit = { _, _, _ -> },
    favoriteFolders: List<FavoriteNode> = emptyList(),
    onOpenUri: (Uri) -> Unit = {},
    onPlayNetworkStream: (Uri) -> Unit = {},
    onPlayNetworkStreamWithHeaders: (Uri, Map<String, String>) -> Unit = { uri, _ -> onPlayNetworkStream(uri) },
    onShowMessage: (String) -> Unit = {},
    onDeletePlaybackRecord: (String) -> Unit = {},
    onPlayRecordFromStart: (PlaybackProgress) -> Unit = {},
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    favoritesViewModel: FavoritesViewModel? = null,
) {
    var currentTab by rememberSaveable { mutableStateOf(HomeTab.LOCAL) }

    val favoritesState = favoritesViewModel?.state?.collectAsStateWithLifecycle()?.value ?: FavoritesUiState()
    val isPlaylistTab = currentTab == HomeTab.PLAYLIST
    val isInPlaylistFolder = isPlaylistTab && favoritesState.stack.isNotEmpty()
    val showFloatingBottomBar = !isInPlaylistFolder

    BackHandler(enabled = isInPlaylistFolder) {
        favoritesViewModel?.goUp()
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(bottom = if (showFloatingBottomBar) 76.dp else 12.dp),
            )
        },
        topBar = {
            HomeTopBar(
                currentTab = currentTab,
                isInPlaylistFolder = isInPlaylistFolder,
                playlistFolderTitle = favoritesState.stack.lastOrNull()?.title,
                onPlaylistBack = { favoritesViewModel?.goUp() },
                onOpenHistory = onOpenHistory,
                onOpenAllVideos = onOpenAllVideos,
                onOpenSettings = onOpenSettings,
            )
        },
        floatingBottomBar = if (showFloatingBottomBar) {
            {
                GyroFloatingNavigationBar(
                    currentTab = currentTab,
                    onTabSelected = { currentTab = it },
                )
            }
        } else null,
    ) {
        val topClearance = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() +
            GyroFloatingPageScaffoldDefaults.ContentTopClearance
        val bottomClearance = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
            if (showFloatingBottomBar) GyroFloatingPageScaffoldDefaults.ContentBottomClearance else 24.dp

        val contentPadding = androidx.compose.foundation.layout.PaddingValues(
            top = topClearance + 4.dp,
            bottom = bottomClearance,
        )

        when (currentTab) {
            HomeTab.LOCAL -> {
                HomeLocalTab(
                    uiState = uiState,
                    onOpenFolder = onOpenFolder,
                    onOpenAllVideos = onOpenAllVideos,
                    onRequestPermission = onRequestPermission,
                    contentPadding = contentPadding,
                )
            }
            HomeTab.NETWORK -> {
                HomeNetworkTab(
                    remoteSources = remoteSources,
                    history = history,
                    favoriteFolders = favoriteFolders,
                    onOpenRemoteSource = onOpenRemoteSource,
                    onEditRemoteSource = onEditRemoteSource,
                    onDeleteRemoteSource = onDeleteRemoteSource,
                    onPlayNetworkStream = onPlayNetworkStream,
                    onPlayNetworkStreamWithHeaders = onPlayNetworkStreamWithHeaders,
                    onPlayExistingStream = onOpenUri,
                    onDeletePlaybackRecord = onDeletePlaybackRecord,
                    onAddFavorite = onAddFavorite,
                    onAddFavoriteToNewFolder = onAddFavoriteToNewFolder,
                    contentPadding = contentPadding,
                )
            }
            HomeTab.PLAYLIST -> {
                HomePlaylistTab(
                    favoritesState = favoritesState,
                    favoritesViewModel = favoritesViewModel,
                    onPlayVideo = onPlayVideo,
                    onOpenUri = onOpenUri,
                    onOpenRemoteSource = onOpenRemoteSource,
                    onShowMessage = onShowMessage,
                    contentPadding = contentPadding,
                )
            }
        }
    }
}
