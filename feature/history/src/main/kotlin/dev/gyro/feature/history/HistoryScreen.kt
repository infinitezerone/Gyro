package dev.gyro.feature.history

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.SnackbarKind
import dev.gyro.core.designsystem.component.chrome.showTransient
import kotlinx.coroutines.launch
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.control.GyroSegmentedControl
import dev.gyro.core.ui.component.media.FavoriteFolderOption
import dev.gyro.core.ui.component.media.FavoriteTargetPickerSheet
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.overlay.GyroMediaDetailsDialog
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.component.overlay.MediaDetailRow
import dev.gyro.core.designsystem.component.overlay.MediaDetailSection
import dev.gyro.core.designsystem.component.overlay.formatMediaDateTime
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.ui.buildPlaybackDetailSection
import dev.gyro.core.ui.buildStreamDetailSections
import dev.gyro.core.ui.formatStreamSubtitle
import dev.gyro.core.domain.usecase.MediaItemActionOutcome
import dev.gyro.core.ui.showFavoriteAddedFeedback
import dev.gyro.core.ui.showMediaDeleteFailedFeedback
import dev.gyro.core.ui.showMediaDeletedFeedback
import dev.gyro.core.ui.rememberLocalMediaStreamInfo
import dev.gyro.core.ui.resolveLocalDisplayPath

/**
 * Tab destinations exposed by [HistoryScreen] (decoupled from `:core:navigation`).
 */
enum class HistoryPageTab {
    PLAYBACK,
    BROWSER,
}

/**
 * 播放历史独立浏览页。
 *
 * 全量展示最近播放记录（本地、网络源、流媒体）与内置浏览器访问历史，支持过滤、搜索、从头播放与移除。
 */
@Composable
fun HistoryScreen(
    onBack: () -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onOpenUri: (PlaybackProgress) -> Unit,
    modifier: Modifier = Modifier,
    initialTab: HistoryPageTab = HistoryPageTab.PLAYBACK,
    initialFilter: RecentFilter = RecentFilter.ALL,
    onPlayVideoFromStart: (VideoMediaItem, List<VideoMediaItem>) -> Unit = onPlayVideo,
    onOpenUriFromStart: (PlaybackProgress) -> Unit = onOpenUri,
    onOpenFolder: (FolderId) -> Unit = {},
    onOpenRemoteBrowser: (sourceId: String, initialPath: String?) -> Unit = { _, _ -> },
    onOpenBrowserUrl: (String) -> Unit = {},
    viewModel: HistoryViewModel,
) {
    val history by viewModel.accessibleHistory.collectAsStateWithLifecycle()
    val browserHistory by viewModel.browserHistory.collectAsStateWithLifecycle()
    val browserSearchQuery by viewModel.browserSearchQuery.collectAsStateWithLifecycle()
    val libraryVideos by viewModel.libraryVideos.collectAsStateWithLifecycle()
    val favoriteFolders by viewModel.favoriteFolders.collectAsStateWithLifecycle()
    val offlineUris by viewModel.offlineUris.collectAsStateWithLifecycle()
    // Keyed on initialTab so user switches survive rotation/recomposition while a new route
    // targeting the opposite tab (e.g. two-pane replace) opens the requested tab.
    var selectedTab by rememberSaveable(initialTab) { mutableIntStateOf(initialTab.ordinal) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showClearBrowserConfirm by remember { mutableStateOf(false) }
    var favoriteRequest by remember { mutableStateOf<Pair<String, String>?>(null) }
    var detailTargetRecord by remember { mutableStateOf<PlaybackProgress?>(null) }
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val coroutineScope = rememberCoroutineScope()
    val layoutDirection = LocalLayoutDirection.current

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is HistoryUiEvent.ActionFeedback -> {
                    when (val outcome = event.outcome) {
                        is MediaItemActionOutcome.Deleted ->
                            showMediaDeletedFeedback(outcome.displayName, resources, snackbarHostState)
                        is MediaItemActionOutcome.DeleteFailed ->
                            showMediaDeleteFailedFeedback(outcome.reason, resources, snackbarHostState)
                        is MediaItemActionOutcome.AddedToFavorite ->
                            showFavoriteAddedFeedback(outcome.folderTitle, resources, snackbarHostState)
                        is MediaItemActionOutcome.RequiresDeleteConsent -> Unit
                    }
                }
                is HistoryUiEvent.ShowMessage -> {
                    snackbarHostState.showTransient(event.message)
                }
                is HistoryUiEvent.Notice -> {
                    val (resId, kind) = when (event.notice) {
                        HistoryNotice.PLAYBACK_REMOVED ->
                            R.string.history_playback_removed to SnackbarKind.CONFIRM
                        HistoryNotice.PLAYBACK_CLEARED ->
                            R.string.history_playback_cleared to SnackbarKind.RESULT
                        HistoryNotice.BROWSER_REMOVED ->
                            R.string.history_browser_removed to SnackbarKind.CONFIRM
                        HistoryNotice.BROWSER_CLEARED ->
                            R.string.history_browser_cleared to SnackbarKind.RESULT
                    }
                    snackbarHostState.showTransient(resources.getString(resId), kind = kind)
                }
            }
        }
    }

    if (showClearConfirm) {
        GyroConfirmDialog(
            title = stringResource(R.string.history_clear_confirm_title),
            message = stringResource(R.string.history_clear_confirm_message),
            confirmText = stringResource(R.string.action_clear),
            onConfirm = {
                showClearConfirm = false
                viewModel.clearPlaybackHistory()
            },
            onDismiss = { showClearConfirm = false },
            isDestructive = true,
        )
    }

    if (showClearBrowserConfirm) {
        GyroConfirmDialog(
            title = stringResource(R.string.browser_history_clear_title),
            message = stringResource(R.string.browser_history_clear_message),
            confirmText = stringResource(R.string.action_clear),
            onConfirm = {
                showClearBrowserConfirm = false
                viewModel.clearBrowserHistory()
            },
            onDismiss = { showClearBrowserConfirm = false },
            isDestructive = true,
        )
    }

    favoriteRequest?.let { (uri, title) ->
        FavoriteTargetPickerSheet(
            folders = favoriteFolders.map { FavoriteFolderOption(it.id, it.title) },
            onPickFolder = { folderId ->
                favoriteRequest = null
                viewModel.addFavorite(uri, title, folderId)
            },
            onCreateNewFolder = { folderName ->
                favoriteRequest = null
                viewModel.addFavoriteToNewFolder(uri, title, folderName)
            },
            onDismiss = { favoriteRequest = null },
        )
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.MediaListMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(
                    if (selectedTab == 0) R.string.home_history_title else R.string.history_tab_browser,
                ),
                onBack = onBack,
                actions = {
                    val canClear = if (selectedTab == 0) history.isNotEmpty() else browserHistory.isNotEmpty()
                    if (canClear) {
                        GyroFloatingTopBarActionButton(
                            onClick = {
                                if (selectedTab == 0) {
                                    showClearConfirm = true
                                } else {
                                    showClearBrowserConfirm = true
                                }
                            },
                            icon = GyroIcons.Delete,
                            contentDescription = stringResource(R.string.history_clear_all),
                        )
                    }
                },
            )
        },
        content = { contentPadding ->
            fun playLocalWithFolderQueue(
                record: PlaybackProgress,
                play: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
            ) {
                val localMatch = libraryVideos.firstOrNull { it.uriString == record.uriString }
                val item = localMatch ?: record.toContinueItem()
                val queue = localMatch?.folderId
                    ?.takeIf { it.isNotBlank() }
                    ?.let { folderId -> libraryVideos.filter { it.folderId == folderId } }
                    ?.takeIf { it.isNotEmpty() }
                    ?: listOf(item)
                play(item, queue)
            }

            fun launchRecord(record: PlaybackProgress, fromStart: Boolean) {
                if (record.isRemotePlayback) {
                    val openUri = if (fromStart) onOpenUriFromStart else onOpenUri
                    openUri(record)
                } else {
                    playLocalWithFolderQueue(
                        record = record,
                        play = if (fromStart) onPlayVideoFromStart else onPlayVideo,
                    )
                }
            }

            val tabBarPadding = PaddingValues(
                start = contentPadding.calculateStartPadding(layoutDirection) + 16.dp,
                end = contentPadding.calculateEndPadding(layoutDirection) + 16.dp,
                top = contentPadding.calculateTopPadding() + 4.dp,
                bottom = 8.dp,
            )
            val tabContentPadding = PaddingValues(
                start = contentPadding.calculateStartPadding(layoutDirection),
                end = contentPadding.calculateEndPadding(layoutDirection),
                top = 0.dp,
                bottom = contentPadding.calculateBottomPadding(),
            )

            Column(modifier = Modifier.fillMaxSize()) {
                GyroSegmentedControl(
                    options = listOf(
                        stringResource(R.string.history_tab_playback),
                        stringResource(R.string.history_tab_browser),
                    ),
                    selectedIndex = selectedTab,
                    onSelect = { selectedTab = it },
                    modifier = Modifier.padding(tabBarPadding),
                )

                if (selectedTab == 0) {
                    RecentTab(
                        history = history,
                        offlineUris = offlineUris,
                        initialFilter = initialFilter,
                        onPlayItem = { record -> launchRecord(record, fromStart = false) },
                        onPlayFromStart = { record -> launchRecord(record, fromStart = true) },
                        onDeleteItem = { record ->
                            viewModel.deletePlaybackRecord(record.uriString.toUri())
                        },
                        onAddFavorite = { record ->
                            favoriteRequest = record.uriString to record.title.ifBlank { record.uriString }
                        },
                        canOpenFolder = { record ->
                            when {
                                RemoteUri.isRemoteUri(record.uriString) ->
                                    RemoteUri.sourceId(record.uriString) != null
                                !record.isRemotePlayback -> {
                                    val localMatch = libraryVideos
                                        .firstOrNull { it.uriString == record.uriString }
                                    !localMatch?.folderId.isNullOrBlank()
                                }
                                else -> false
                            }
                        },
                        onOpenFolder = { record ->
                            if (RemoteUri.isRemoteUri(record.uriString)) {
                                val sourceId = RemoteUri.sourceId(record.uriString)
                                if (sourceId != null) {
                                    onOpenRemoteBrowser(sourceId, RemoteUri.parentPath(record.uriString))
                                }
                            } else {
                                val folderId = libraryVideos
                                    .firstOrNull { it.uriString == record.uriString }
                                    ?.typedFolderId
                                if (folderId != null) {
                                    onOpenFolder(folderId)
                                }
                            }
                        },
                        onViewDetails = { record -> detailTargetRecord = record },
                        contentPadding = tabContentPadding,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    BrowserHistoryTab(
                        entries = browserHistory,
                        searchQuery = browserSearchQuery,
                        onSearchQueryChange = viewModel::setBrowserSearchQuery,
                        onOpenUrl = onOpenBrowserUrl,
                        onDeleteItem = viewModel::deleteBrowserHistoryItem,
                        onShowMessage = { message, kind ->
                            coroutineScope.launch {
                                snackbarHostState.showTransient(message, kind = kind)
                            }
                        },
                        contentPadding = tabContentPadding,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    )

    detailTargetRecord?.let { record ->
        val localMatch = libraryVideos.firstOrNull { it.uriString == record.uriString }
        val displayTitle = localMatch?.displayName
            ?: record.title.ifBlank { record.uriString.substringAfterLast('/') }
        val sourceLabel = when (RemoteUri.type(record.uriString)) {
            RemoteSourceType.WEBDAV -> stringResource(R.string.remote_type_webdav)
            RemoteSourceType.OPENLIST -> stringResource(R.string.remote_type_openlist)
            RemoteSourceType.SMB -> stringResource(R.string.remote_type_smb)
            null -> if (record.isNetworkStream) {
                formatStreamSubtitle(record.uriString)
            } else {
                stringResource(R.string.home_local_group)
            }
        }
        val pathOrLinkRow = when {
            localMatch != null -> resolveLocalDisplayPath(localMatch)?.let {
                MediaDetailRow(stringResource(R.string.media_details_path), it, copyable = true)
            }
            RemoteUri.isRemoteUri(record.uriString) -> {
                val remotePath = RemoteUri.path(record.uriString)?.ifBlank { "/" } ?: "/"
                MediaDetailRow(stringResource(R.string.media_details_path), remotePath, copyable = true)
            }
            record.isNetworkStream ->
                MediaDetailRow(stringResource(R.string.media_details_link), record.uriString, copyable = true)
            else -> null
        }
        val width = localMatch?.width?.takeIf { it > 0 } ?: record.videoWidth
        val height = localMatch?.height?.takeIf { it > 0 } ?: record.videoHeight
        val durationMs = localMatch?.durationMs?.takeIf { it > 0L } ?: record.durationMs
        val formatBadge = localMatch?.let {
            it.mimeType?.substringAfterLast('/')?.uppercase()
                ?: it.displayName.substringAfterLast('.', "").takeIf { ext -> ext.isNotBlank() }?.uppercase()
        }
        val probeUri = when {
            localMatch != null -> localMatch.uriString
            record.uriString.startsWith("file:", ignoreCase = true) ||
                record.uriString.startsWith("content:", ignoreCase = true) -> record.uriString
            else -> null
        }
        val (streamInfo, isProbing) = rememberLocalMediaStreamInfo(probeUri)
        val fileRows = listOfNotNull(
            MediaDetailRow(stringResource(R.string.video_details_filename), displayTitle, copyable = true),
            pathOrLinkRow,
            MediaDetailRow(stringResource(R.string.media_details_source), sourceLabel),
            localMatch?.let { MediaDetailRow(stringResource(R.string.video_details_size), it.formattedSize) },
            formatBadge?.let { MediaDetailRow(stringResource(R.string.video_details_format), it) },
            localMatch?.let { formatMediaDateTime(it.dateModified) }?.let {
                MediaDetailRow(stringResource(R.string.media_details_modified_time), it)
            },
        )
        val streamSections = buildStreamDetailSections(
            streamInfo = streamInfo,
            width = width,
            height = height,
            durationMs = durationMs,
        )
        val playbackSection = buildPlaybackDetailSection(record)
        GyroMediaDetailsDialog(
            title = stringResource(R.string.video_details_title),
            sections = buildList {
                add(MediaDetailSection(stringResource(R.string.media_details_section_file), fileRows))
                addAll(streamSections)
                playbackSection?.let(::add)
            },
            isLoadingExtra = isProbing,
            onDismiss = { detailTargetRecord = null },
        )
    }
}
