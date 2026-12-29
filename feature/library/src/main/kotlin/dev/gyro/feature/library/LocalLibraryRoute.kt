package dev.gyro.feature.library

import android.app.Activity
import android.net.Uri
import android.provider.OpenableColumns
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.common.permission.MediaPermissionSnapshot
import dev.gyro.core.common.permission.MediaPermissionState
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.SnackbarKind
import dev.gyro.core.designsystem.component.chrome.rememberCollapseProgress
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.component.platform.rememberMediaPermissionController
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.LocalM3uFile
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.ui.FolderViewMode
import dev.gyro.core.ui.HomeScaffold
import dev.gyro.core.ui.HomeTab
import kotlinx.coroutines.launch

@Suppress("LongParameterList")
@Composable
fun LocalLibraryRoute(
    viewModel: LocalLibraryViewModel,
    onSelectTab: (HomeTab) -> Unit,
    onOpenFolder: (FolderId) -> Unit,
    onOpenAllVideos: () -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onPlayPlaylistWithHeaders: (VideoMediaItem, List<VideoMediaItem>, Map<String, String>) -> Unit,
    onOpenSingleUri: (Uri) -> Unit,
    onOpenSingleUriWithTitle: (Uri, String?) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenFolderManagement: () -> Unit,
    onOpenSearch: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenLocalM3u: (folderId: String, title: String) -> Unit = { _, _ -> },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val localM3uFiles by viewModel.localM3uFiles.collectAsStateWithLifecycle()
    val resumeRecord by viewModel.resumeRecord.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = LocalSnackbarHostState.current
    val coroutineScope = rememberCoroutineScope()

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshLocalM3uFiles()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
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
                        resources.getString(R.string.playlist_local_m3u_deleted_fmt, deletedFile.title)
                    )
                }
            }
        }
    }

    val permissionController = rememberMediaPermissionController(
        state = MediaPermissionState(
            snapshot = MediaPermissionSnapshot(
                granted = uiState.hasPermission,
                isPartial = uiState.isPartialPermission,
            ),
            isPermanentlyDenied = uiState.isPermissionPermanentlyDenied,
        ),
        onBeginPrompt = viewModel::beginMediaPermissionRequest,
        onResolvePrompt = viewModel::resolveMediaPermissionRequest,
        onReturnedFromSettings = viewModel::onReturnedFromMediaSettings,
    )

    val context = LocalContext.current
    val openSingleVideoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val displayName = runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
                }
            }.getOrNull()
            viewModel.openLocalFileUri(
                uri = uri,
                displayName = displayName,
                onPlaySingle = onOpenSingleUri,
                onPlayPlaylist = onPlayPlaylistWithHeaders,
            )
        }
    }

    val gridState = rememberLazyGridState()
    val listState = rememberLazyGridState()
    val gridCollapseState = rememberCollapseProgress(gridState)
    val listCollapseState = rememberCollapseProgress(listState)
    val collapseProgressProvider: () -> Float = {
        if (uiState.localFolderViewMode == FolderViewMode.GRID) {
            gridCollapseState.value
        } else {
            listCollapseState.value
        }
    }

    HomeScaffold(
        currentTab = HomeTab.LOCAL,
        onSelectTab = onSelectTab,
        onOpenHistory = onOpenHistory,
        onOpenDownloads = onOpenDownloads,
        onOpenSearch = onOpenSearch,
        onOpenFolderManagement = onOpenFolderManagement,
        isPartialPermission = uiState.isPartialPermission,
        hasOfflineDownloads = uiState.offlineDownloads.hasAny,
        onSelectPartialVideos = { permissionController.launchSystemPrompt() },
        onPickLocalFile = { openSingleVideoPicker.launch(LOCAL_FILE_PICKER_MIME_TYPES) },
        onOpenSettings = onOpenSettings,
        collapseProgressProvider = collapseProgressProvider,
        fabIcon = GyroIcons.Play,
        fabContentDescription = stringResource(R.string.home_continue_watching),
        onFabClick = {
            val readyFeed = uiState.mediaFeed as? MediaFeedState.Ready
            val firstLocalVideo = readyFeed?.rawVideos?.firstOrNull()
            val activeResume = resumeRecord
            when {
                activeResume != null -> {
                    val matched = readyFeed?.rawVideos?.firstOrNull {
                        it.uriString == activeResume.uriString
                    }
                    if (matched != null) {
                        coroutineScope.launch {
                            val folderQueue = viewModel.playbackQueueFor(matched.typedFolderId)
                            onPlayVideo(matched, folderQueue.ifEmpty { listOf(matched) })
                        }
                    } else {
                        onOpenSingleUriWithTitle(
                            activeResume.uriString.toUri(),
                            activeResume.title.takeIf { it.isNotBlank() },
                        )
                    }
                }
                firstLocalVideo != null -> {
                    coroutineScope.launch {
                        val queue = viewModel.playbackQueueFor(null)
                        onPlayVideo(firstLocalVideo, queue.ifEmpty { listOf(firstLocalVideo) })
                    }
                }
                else -> openSingleVideoPicker.launch(LOCAL_FILE_PICKER_MIME_TYPES)
            }
        },
        modifier = modifier,
    ) { contentPadding ->
        LocalLibraryScreen(
            uiState = uiState,
            localM3uFiles = localM3uFiles,
            onOpenFolder = onOpenFolder,
            onOpenAllVideos = onOpenAllVideos,
            onOpenDownloads = onOpenDownloads,
            onOpenLocalM3u = onOpenLocalM3u,
            onPlayLocalM3u = { file ->
                viewModel.openLocalM3u(
                    file = file,
                    onPlayPlaylist = onPlayPlaylistWithHeaders,
                    onPlaySingle = onOpenSingleUri,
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
            onRequestPermission = { permissionController.requestOrManage(openSettingsWhenGranted = false) },
            onOpenFolderManagement = onOpenFolderManagement,
            onSelectPartialVideos = { permissionController.launchSystemPrompt() },
            onOpenAppSettings = { permissionController.openSettings() },
            onHideFolder = { folderId, displayName ->
                viewModel.hideFolder(folderId)
                coroutineScope.launch {
                    snackbarHostState.showTransient(
                        resources.getString(R.string.folder_hidden_toast_fmt, displayName),
                        SnackbarKind.CONFIRM,
                    )
                }
            },
            onSelectViewMode = viewModel::setLocalFolderViewMode,
            onSelectSortOrder = viewModel::setLocalFolderSortOrder,
            onRefresh = { viewModel.refreshVideos() },
            isPermissionPermanentlyDenied = uiState.isPermissionPermanentlyDenied,
            gridState = gridState,
            listState = listState,
            collapseProgressProvider = collapseProgressProvider,
            contentPadding = contentPadding,
        )
    }
}

private val LOCAL_FILE_PICKER_MIME_TYPES = arrayOf(
    "video/*",
    "audio/x-mpegurl",
    "application/vnd.apple.mpegurl",
    "application/x-mpegurl",
    "audio/x-scpls",
    "application/pls+xml",
)
