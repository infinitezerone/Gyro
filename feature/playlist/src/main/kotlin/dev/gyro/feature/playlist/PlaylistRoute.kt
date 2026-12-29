package dev.gyro.feature.playlist

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.common.permission.hasLocalPlaylistPermission
import dev.gyro.core.common.permission.localPlaylistPermission
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.rememberCollapseProgress
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.model.LocalM3uFile
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.ui.HomeScaffold
import dev.gyro.core.ui.HomeTab
import kotlinx.coroutines.launch

@Suppress("LongParameterList")
@Composable
fun PlaylistRoute(
    viewModel: FavoritesViewModel,
    onSelectTab: (HomeTab) -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onOpenUri: (Uri) -> Unit,
    onOpenRemoteBrowser: (sourceId: String, initialPath: String?) -> Unit,
    onOpenCollection: (folderId: String, title: String) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit,
    modifier: Modifier = Modifier,
    onPlayPlaylistWithHeaders: (VideoMediaItem, List<VideoMediaItem>, Map<String, String>) -> Unit = { item, list, _ ->
        onPlayVideo(item, list)
    },
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val favoritesState by viewModel.state.collectAsStateWithLifecycle()
    val localM3uFiles by viewModel.localM3uFiles.collectAsStateWithLifecycle()
    val playlistViewMode by viewModel.viewMode.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current
    val coroutineScope = rememberCoroutineScope()

    var hasLocalM3uPermission by remember {
        mutableStateOf(hasLocalPlaylistPermission(context))
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasLocalM3uPermission = granted || hasLocalPlaylistPermission(context)
        viewModel.refreshLocalM3uFiles()
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasLocalM3uPermission = hasLocalPlaylistPermission(context)
                viewModel.refreshLocalM3uFiles()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    val selectionState = remember { PlaylistSelectionState() }
    val isSelectionMode = selectionState.isSelectionMode

    val gridState = rememberLazyGridState()
    val listState = rememberLazyGridState()
    val gridCollapseState = rememberCollapseProgress(gridState)
    val listCollapseState = rememberCollapseProgress(listState)
    val collapseProgressProvider: () -> Float = {
        if (playlistViewMode == PlaylistViewMode.GRID) {
            gridCollapseState.value
        } else {
            listCollapseState.value
        }
    }

    val openFailedMessage = stringResource(R.string.playlist_local_m3u_open_failed)
    val deleteFailedMessage = stringResource(R.string.playlist_local_m3u_delete_failed)
    var pendingDeleteM3u by remember { mutableStateOf<LocalM3uFile?>(null) }
    val deleteIntentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val deletedFile = pendingDeleteM3u
        pendingDeleteM3u = null
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.refreshLocalM3uFiles()
            if (deletedFile != null) {
                coroutineScope.launch {
                    snackbarHostState.showTransient(
                        context.getString(R.string.playlist_local_m3u_deleted_fmt, deletedFile.title)
                    )
                }
            }
        }
    }

    HomeScaffold(
        currentTab = HomeTab.PLAYLIST,
        onSelectTab = onSelectTab,
        onOpenHistory = onOpenHistory,
        onOpenDownloads = onOpenDownloads,
        onOpenSearch = onOpenSearch,
        onOpenSettings = onOpenSettings,
        collapseProgressProvider = collapseProgressProvider,
        fabIcon = GyroIcons.Add,
        fabContentDescription = stringResource(R.string.playlist_new),
        onFabClick = { showCreatePlaylistDialog = true },
        hideBottomChrome = isSelectionMode,
        isSelectionMode = isSelectionMode,
        selectedCount = selectionState.selectedCount,
        allSelected = selectionState.allSelected,
        onClearSelection = selectionState::clear,
        onToggleSelectAll = selectionState::toggleSelectAll,
        modifier = modifier,
    ) { contentPadding ->
        PlaylistScreen(
            favoritesState = favoritesState,
            favoritesViewModel = viewModel,
            localM3uFiles = localM3uFiles,
            hasLocalM3uPermission = hasLocalM3uPermission,
            onRequestLocalM3uPermission = {
                permissionLauncher.launch(localPlaylistPermission())
            },
            onPlayLocalM3u = { file ->
                viewModel.openLocalM3u(
                    file = file,
                    onPlayPlaylist = onPlayPlaylistWithHeaders,
                    onPlaySingle = onOpenUri,
                    onError = {
                        coroutineScope.launch { snackbarHostState.showTransient(openFailedMessage) }
                    },
                )
            },
            onImportLocalM3u = { file ->
                viewModel.importLocalM3uToCollection(
                    file = file,
                    onResult = { title, count ->
                        coroutineScope.launch {
                            snackbarHostState.showTransient(
                                context.getString(R.string.playlist_local_m3u_saved_fmt, title, count)
                            )
                        }
                    },
                    onError = {
                        coroutineScope.launch { snackbarHostState.showTransient(openFailedMessage) }
                    },
                )
            },
            onDeleteLocalM3u = { file ->
                coroutineScope.launch {
                    when (val res = viewModel.deleteLocalM3uFile(file)) {
                        MediaDeleteResult.Deleted -> {
                            snackbarHostState.showTransient(
                                context.getString(R.string.playlist_local_m3u_deleted_fmt, file.title)
                            )
                        }
                        is MediaDeleteResult.RequiresIntentSender -> {
                            pendingDeleteM3u = file
                            deleteIntentLauncher.launch(
                                IntentSenderRequest.Builder(res.intentSender).build()
                            )
                        }
                        is MediaDeleteResult.Failed -> {
                            snackbarHostState.showTransient(deleteFailedMessage)
                        }
                    }
                }
            },
            onPlayVideo = onPlayVideo,
            onOpenUri = onOpenUri,
            onOpenRemoteBrowser = onOpenRemoteBrowser,
            onOpenCollection = onOpenCollection,
            onShowMessage = { message ->
                coroutineScope.launch { snackbarHostState.showTransient(message) }
            },
            showCreatePlaylistDialog = showCreatePlaylistDialog,
            onOpenCreatePlaylistDialog = { showCreatePlaylistDialog = true },
            onDismissCreatePlaylistDialog = { showCreatePlaylistDialog = false },
            gridState = gridState,
            listState = listState,
            collapseProgressProvider = collapseProgressProvider,
            selectionState = selectionState,
            contentPadding = contentPadding,
        )
    }
}
