package dev.gyro.feature.library

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.chrome.GyroEmptyState
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.component.media.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.media.MediaActionItem
import dev.gyro.core.designsystem.component.media.MediaFolderRow
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.LocalM3uFile
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.model.localM3uFolderId
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalPlaylistsRoute(
    viewModel: LocalLibraryViewModel,
    onBack: () -> Unit,
    onOpenLocalM3u: (folderId: String, title: String) -> Unit,
    onPlayPlaylistWithHeaders: (VideoMediaItem, List<VideoMediaItem>, Map<String, String>) -> Unit,
    onOpenSingleUri: (Uri) -> Unit,
    modifier: Modifier = Modifier,
) {
    val playlists by viewModel.localM3uFiles.collectAsStateWithLifecycle()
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
    var actionTarget by remember { mutableStateOf<LocalM3uFile?>(null) }
    var deleteTarget by remember { mutableStateOf<LocalM3uFile?>(null) }
    var pendingDelete by remember { mutableStateOf<LocalM3uFile?>(null) }

    val deleteIntentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val deletedFile = pendingDelete
        pendingDelete = null
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.refreshLocalM3uFiles()
            if (deletedFile != null) {
                coroutineScope.launch {
                    snackbarHostState.showTransient(
                        resources.getString(R.string.playlist_local_m3u_deleted_fmt, deletedFile.title),
                    )
                }
            }
        }
    }

    actionTarget?.let { file ->
        MediaActionBottomSheet(
            title = file.title,
            subtitle = "${file.folderName} · ${file.displayName}",
            actions = listOf(
                MediaActionItem(
                    label = stringResource(R.string.action_play),
                    icon = GyroIcons.Play,
                    onClick = {
                        actionTarget = null
                        viewModel.openLocalM3u(
                            file = file,
                            onPlayPlaylist = onPlayPlaylistWithHeaders,
                            onPlaySingle = onOpenSingleUri,
                            onError = {
                                coroutineScope.launch { snackbarHostState.showTransient(openFailedMessage) }
                            },
                        )
                    },
                ),
                MediaActionItem(
                    label = stringResource(R.string.playlist_save_to_collection),
                    icon = GyroIcons.Add,
                    onClick = {
                        actionTarget = null
                        viewModel.importLocalM3uToCollection(
                            file = file,
                            onResult = { title, count ->
                                coroutineScope.launch {
                                    snackbarHostState.showTransient(
                                        resources.getString(
                                            R.string.playlist_local_m3u_saved_fmt,
                                            title,
                                            count,
                                        ),
                                    )
                                }
                            },
                            onError = {
                                coroutineScope.launch { snackbarHostState.showTransient(openFailedMessage) }
                            },
                        )
                    },
                ),
                MediaActionItem(
                    label = stringResource(R.string.playlist_local_m3u_delete_action),
                    icon = GyroIcons.Delete,
                    onClick = {
                        actionTarget = null
                        deleteTarget = file
                    },
                    isDestructive = true,
                ),
            ),
            onDismiss = { actionTarget = null },
        )
    }

    deleteTarget?.let { file ->
        GyroConfirmDialog(
            title = stringResource(R.string.playlist_local_m3u_delete_title),
            message = stringResource(R.string.playlist_local_m3u_delete_confirm_fmt, file.displayName),
            confirmText = stringResource(R.string.action_confirm),
            onConfirm = {
                deleteTarget = null
                coroutineScope.launch {
                    when (val res = viewModel.deleteLocalM3uFile(file)) {
                        MediaDeleteResult.Deleted -> {
                            snackbarHostState.showTransient(
                                resources.getString(R.string.playlist_local_m3u_deleted_fmt, file.title),
                            )
                        }
                        is MediaDeleteResult.RequiresIntentSender -> {
                            pendingDelete = file
                            deleteIntentLauncher.launch(
                                IntentSenderRequest.Builder(res.intentSender).build(),
                            )
                        }
                        is MediaDeleteResult.Failed -> {
                            snackbarHostState.showTransient(deleteFailedMessage)
                        }
                    }
                }
            },
            onDismiss = { deleteTarget = null },
            isDestructive = true,
        )
    }

    var pullRefreshing by remember { mutableStateOf(false) }
    val pullToRefreshState = rememberPullToRefreshState()
    LaunchedEffect(pullRefreshing) {
        if (pullRefreshing) {
            delay(300)
            pullRefreshing = false
        }
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.MediaListMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.local_playlists_title),
                onBack = onBack,
            )
        },
    ) { contentPadding ->
        PullToRefreshBox(
            isRefreshing = pullRefreshing,
            onRefresh = {
                pullRefreshing = true
                viewModel.refreshLocalM3uFiles()
            },
            state = pullToRefreshState,
            modifier = Modifier.fillMaxSize(),
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullToRefreshState,
                    isRefreshing = pullRefreshing,
                    containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else GyroColors.Surface,
                    color = GyroColors.Primary,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = contentPadding.calculateTopPadding()),
                )
            },
        ) {
            if (playlists.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(contentPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    GyroEmptyState(
                        icon = GyroIcons.PlaylistPlay,
                        title = stringResource(R.string.local_playlists_empty_title),
                        description = stringResource(R.string.local_playlists_empty_subtitle),
                        modifier = Modifier.testTag("local_playlists_empty"),
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = contentPadding,
                ) {
                    itemsIndexed(
                        items = playlists,
                        key = { _, file -> file.uriString },
                    ) { index, file ->
                        val itemCountText = resources.getString(R.string.playlist_item_count_fmt, file.itemCount)
                        MediaFolderRow(
                            name = file.title,
                            subtitle = "${file.folderName} · $itemCountText · ${file.formatLabel}",
                            onClick = {
                                onOpenLocalM3u(localM3uFolderId(file.uriString), file.title)
                            },
                            onLongClick = { actionTarget = file },
                            showDivider = index < playlists.lastIndex,
                            modifier = Modifier.testTag("local_playlist_row_$index"),
                        )
                    }
                }
            }
        }
    }
}
