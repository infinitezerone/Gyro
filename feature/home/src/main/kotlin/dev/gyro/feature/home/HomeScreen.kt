package dev.gyro.feature.home

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroCircleActionButton
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.MediaActionItem
import dev.gyro.core.designsystem.component.PartialPermissionActionSheet
import dev.gyro.core.designsystem.component.openAppPermissionSettings
import dev.gyro.core.designsystem.component.rememberLocalNetworkPermissionRunner
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.domain.model.MediaFeedState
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
    onOpenFolderManagement: () -> Unit = {},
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

    val initialPermission = remember(context) { readMediaPermission(context) }
    var permissionSynced by remember { mutableStateOf(false) }
    var lastObservedPermission by remember { mutableStateOf(initialPermission) }
    var hasRequestedMediaPermission by rememberSaveable { mutableStateOf(false) }
    var isPermissionPermanentlyDenied by rememberSaveable { mutableStateOf(false) }
    var rationaleBeforeLaunch by remember { mutableStateOf<Boolean?>(null) }
    var showPartialPermissionSheet by remember { mutableStateOf(false) }
    var refreshOnNextResume by rememberSaveable { mutableStateOf(false) }

    val primaryPermission = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    val openAppSettings = remember(context) {
        {
            refreshOnNextResume = true
            openAppPermissionSettings(context)
        }
    }

    val checkPermissions: (Boolean) -> Unit = { fromUserPrompt ->
        val snapshot = readMediaPermission(context)
        val previous = lastObservedPermission
        lastObservedPermission = snapshot
        permissionSynced = true
        val returningFromSettings = !fromUserPrompt && refreshOnNextResume
        if (returningFromSettings) {
            refreshOnNextResume = false
        }
        if (snapshot.granted) {
            isPermissionPermanentlyDenied = false
            // 从系统设置页更改权限状态或重新挑选部分视频后，主动刷新一次媒体库避免缓存残留
            if (returningFromSettings || (previous != snapshot && previous.granted)) {
                viewModel.refreshVideos()
            }
        } else if (hasRequestedMediaPermission) {
            val activity = context.findActivity()
            val rationaleAfter = activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, primaryPermission)
            val permanentlyDenied = activity != null && !rationaleAfter
            isPermissionPermanentlyDenied = permanentlyDenied
            // 冷重启后本地无持久标记：若发起授权前 rationale=false 且系统直接静默拒绝（rationaleAfter=false），说明早已永久拒绝，直接跳设置页
            if (fromUserPrompt && permanentlyDenied && rationaleBeforeLaunch == false) {
                openAppSettings()
            }
        }
        viewModel.onPermissionResult(snapshot.granted, snapshot.isPartial)
    }

    LaunchedEffect(Unit) {
        checkPermissions(false)
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val localNetworkDeniedMsg = stringResource(R.string.remote_local_network_permission_required)
    val safAddedMsg = stringResource(R.string.home_local_saf_added_scanning)
    val withLocalNetworkPermission = rememberLocalNetworkPermissionRunner()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasRequestedMediaPermission = true
        checkPermissions(true)
        rationaleBeforeLaunch = null
        viewModel.refreshVideos()
    }

    val customFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.addCustomFolder(treeUri)
            coroutineScope.launch {
                snackbarHostState.showSnackbar(safAddedMsg)
            }
        }
    }

    val effectiveUiState = if (!permissionSynced && initialPermission.granted) {
        uiState.copy(
            hasPermission = true,
            isPartialPermission = initialPermission.isPartial,
        )
    } else {
        uiState
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                checkPermissions(false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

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

    if (showPartialPermissionSheet) {
        PartialPermissionActionSheet(
            onSelectMore = {
                permissionLauncher.launch(requiredPermissions)
            },
            onOpenSettings = openAppSettings,
            onDismiss = { showPartialPermissionSheet = false },
        )
    }

    HomeContent(
        uiState = effectiveUiState,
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
        onRequestPermission = {
            when {
                effectiveUiState.isPartialPermission -> {
                    showPartialPermissionSheet = true
                }
                isPermissionPermanentlyDenied -> {
                    openAppSettings()
                }
                else -> {
                    val activity = context.findActivity()
                    rationaleBeforeLaunch = activity?.let {
                        ActivityCompat.shouldShowRequestPermissionRationale(it, primaryPermission)
                    }
                    permissionLauncher.launch(requiredPermissions)
                }
            }
        },
        isPermissionPermanentlyDenied = isPermissionPermanentlyDenied,
        onAddCustomFolder = { customFolderPicker.launch(null) },
        onOpenFolderManagement = onOpenFolderManagement,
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
    onAddCustomFolder: () -> Unit = {},
    onOpenFolderManagement: () -> Unit = {},
    modifier: Modifier = Modifier,
    isPermissionPermanentlyDenied: Boolean = false,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    favoritesViewModel: FavoritesViewModel? = null,
) {
    var currentTab by rememberSaveable { mutableStateOf(HomeTab.LOCAL) }
    var showLocalActionsSheet by remember { mutableStateOf(false) }

    val favoritesState = favoritesViewModel?.state?.collectAsStateWithLifecycle()?.value ?: FavoritesUiState()
    val isPlaylistTab = currentTab == HomeTab.PLAYLIST
    val isInPlaylistFolder = isPlaylistTab && favoritesState.stack.isNotEmpty()
    val showFloatingBottomBar = !isInPlaylistFolder
    val rescanningMsg = stringResource(R.string.home_local_rescanning)

    BackHandler(enabled = isInPlaylistFolder) {
        favoritesViewModel?.goUp()
    }

    val hasLocalAccess = uiState.hasPermission ||
        uiState.hasCustomFolders ||
        (uiState.mediaFeed as? MediaFeedState.Ready)?.let { it.totalCount > 0 } == true

    if (showLocalActionsSheet) {
        val addSafLabel = stringResource(R.string.home_local_add_saf_folder)
        val manageFoldersLabel = stringResource(R.string.cd_manage_authorized_folders)
        val rescanLabel = stringResource(R.string.home_local_rescan)
        val permissionLabel = when {
            isPermissionPermanentlyDenied -> stringResource(R.string.action_open_app_settings)
            uiState.isPartialPermission -> stringResource(R.string.home_partial_permission_action)
            else -> stringResource(R.string.home_local_grant_media_access)
        }
        val actions = buildList {
            add(
                MediaActionItem(
                    label = addSafLabel,
                    icon = GyroIcons.CreateNewFolder,
                    onClick = onAddCustomFolder,
                )
            )
            add(
                MediaActionItem(
                    label = manageFoldersLabel,
                    icon = GyroIcons.FolderOpen,
                    onClick = onOpenFolderManagement,
                )
            )
            add(
                MediaActionItem(
                    label = rescanLabel,
                    icon = GyroIcons.Refresh,
                    onClick = {
                        onRefresh()
                        onShowMessage(rescanningMsg)
                    },
                )
            )
            if (!uiState.hasPermission || uiState.isPartialPermission) {
                add(
                    MediaActionItem(
                        label = permissionLabel,
                        icon = GyroIcons.LockOpen,
                        onClick = onRequestPermission,
                    )
                )
            }
        }
        MediaActionBottomSheet(
            title = stringResource(R.string.home_local_actions_title),
            subtitle = stringResource(R.string.folders_scope_hint),
            actions = actions,
            onDismiss = { showLocalActionsSheet = false },
        )
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(bottom = if (showFloatingBottomBar) 88.dp else 12.dp),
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
                canSearchLocal = hasLocalAccess,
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
        floatingActionButton = {
            AnimatedVisibility(
                visible = currentTab == HomeTab.LOCAL,
                enter = fadeIn(animationSpec = tween(180)) +
                    scaleIn(initialScale = 0.85f, animationSpec = tween(180)),
                exit = fadeOut(animationSpec = tween(140)) +
                    scaleOut(targetScale = 0.85f, animationSpec = tween(140)),
            ) {
                Box(
                    modifier = Modifier.height(56.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    GyroCircleActionButton(
                        onClick = { showLocalActionsSheet = true },
                        icon = GyroIcons.Add,
                        contentDescription = stringResource(R.string.cd_local_library_actions),
                        size = 52.dp,
                        iconSize = 24.dp,
                        containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else GyroColors.Surface,
                        contentColor = GyroColors.Primary,
                        border = null,
                    )
                }
            }
        },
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
                    onAddCustomFolder = onAddCustomFolder,
                    isPermissionPermanentlyDenied = isPermissionPermanentlyDenied,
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

private data class MediaPermissionSnapshot(
    val granted: Boolean,
    val isPartial: Boolean,
)

private fun readMediaPermission(context: Context): MediaPermissionSnapshot {
    val hasFull = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }
    val hasPartial = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED

    val granted = hasFull || hasPartial
    val isPartial = hasPartial && !hasFull
    return MediaPermissionSnapshot(granted = granted, isPartial = isPartial)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
