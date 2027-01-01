package dev.gyro.feature.library

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.component.control.rememberViewModeMotionSpecs
import dev.gyro.core.designsystem.component.control.viewModeSharedContentTransform
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.R
import dev.gyro.core.ui.component.media.FavoriteFolderOption
import dev.gyro.core.ui.component.media.FavoriteTargetPickerSheet
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.chrome.GyroEmptyState
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroLoadingState
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.component.settings.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.settings.GyroOptionItem
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.model.EmbeddedSubtitleTrack
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.model.buildEmbeddedSubtitleExportFilename
import dev.gyro.core.ui.FolderViewMode
import dev.gyro.core.ui.VideoCard
import dev.gyro.core.ui.VideoItemActionOverlays
import dev.gyro.core.domain.usecase.MediaItemActionOutcome
import dev.gyro.core.ui.showFavoriteAddedFeedback
import dev.gyro.core.ui.showMediaDeleteFailedFeedback
import dev.gyro.core.ui.showMediaDeletedFeedback
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/**
 * Local folder detail page (standalone secondary route Screen).
 * When [FolderDetailViewModel.folderId] is null it acts as the flat 'All videos' browse page.
 */
@Composable
fun FolderDetailScreen(
    onBack: () -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onOpenUri: (Uri) -> Unit,
    viewModel: FolderDetailViewModel,
    modifier: Modifier = Modifier,
    onPlayVideoFromStart: (VideoMediaItem, List<VideoMediaItem>) -> Unit = onPlayVideo,
    onOpenSearch: (dev.gyro.core.model.FolderId?) -> Unit = {},
) {
    val folderId = viewModel.folderId
    val displayName by viewModel.displayName.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val favoriteFolders by viewModel.favoriteFolders.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbarHostState = LocalSnackbarHostState.current

    var favoriteTargetItem by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showFavoritePicker by remember { mutableStateOf(false) }
    var actionTargetItem by remember { mutableStateOf<VideoMediaItem?>(null) }
    var detailsTargetItem by remember { mutableStateOf<VideoMediaItem?>(null) }
    var deleteTargetItem by remember { mutableStateOf<VideoMediaItem?>(null) }
    var exportTrackPickerTarget by remember { mutableStateOf<Pair<VideoMediaItem, List<EmbeddedSubtitleTrack>>?>(null) }
    var exportFormatTarget by remember { mutableStateOf<Pair<VideoMediaItem, EmbeddedSubtitleTrack>?>(null) }
    var pendingSafExport by remember { mutableStateOf<Triple<VideoMediaItem, EmbeddedSubtitleTrack, Boolean>?>(null) }
    var probedActionSubtitles by remember { mutableStateOf<Pair<String, List<EmbeddedSubtitleTrack>>?>(null) }

    LaunchedEffect(actionTargetItem?.uriString) {
        val target = actionTargetItem ?: return@LaunchedEffect
        if (probedActionSubtitles?.first == target.uriString) return@LaunchedEffect
        probedActionSubtitles = null
        val tracks = viewModel.listEmbeddedTextSubtitles(target.uriString.toUri())
        probedActionSubtitles = target.uriString to tracks
    }

    val subtitleExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { targetUri: Uri? ->
        val pending = pendingSafExport
        pendingSafExport = null
        if (targetUri != null && pending != null) {
            val (mediaItem, track, preferAss) = pending
            coroutineScope.launch {
                snackbarHostState.showTransient(resources.getString(R.string.sub_export_in_progress))
                val count = viewModel.exportEmbeddedSubtitle(
                    mediaUri = mediaItem.uriString.toUri(),
                    track = track,
                    preferAss = preferAss,
                    targetUri = targetUri,
                )
                snackbarHostState.showTransient(
                    if (count > 0) {
                        resources.getString(R.string.sub_export_success_fmt, count)
                    } else {
                        resources.getString(R.string.sub_export_failed)
                    },
                )
            }
        }
    }

    fun launchSafSubtitleExport(item: VideoMediaItem, track: EmbeddedSubtitleTrack, preferAss: Boolean) {
        val ext = if (preferAss && track.isStyledAss) "ass" else "srt"
        pendingSafExport = Triple(item, track, preferAss)
        subtitleExportLauncher.launch(
            buildEmbeddedSubtitleExportFilename(
                mediaTitle = item.displayName,
                trackLang = track.language,
                trackTitle = track.title,
                extension = ext,
            ),
        )
    }

    val deleteConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.refreshMedia()
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is FolderDetailEvent.ActionFeedback -> {
                    when (val outcome = event.outcome) {
                        is MediaItemActionOutcome.RequiresDeleteConsent ->
                            deleteConsentLauncher.launch(IntentSenderRequest.Builder(outcome.intentSender).build())
                        is MediaItemActionOutcome.Deleted ->
                            showMediaDeletedFeedback(outcome.displayName, resources, snackbarHostState)
                        is MediaItemActionOutcome.DeleteFailed ->
                            showMediaDeleteFailedFeedback(outcome.reason, resources, snackbarHostState)
                        is MediaItemActionOutcome.AddedToFavorite ->
                            showFavoriteAddedFeedback(outcome.folderTitle, resources, snackbarHostState)
                    }
                }
                is FolderDetailEvent.ShowMessage -> {
                    snackbarHostState.showTransient(event.message)
                }
            }
        }
    }

    BackHandler(enabled = uiState.isSearching) {
        viewModel.toggleSearch(false)
    }

    // Favorite dialog
    if (showFavoritePicker && favoriteTargetItem != null) {
        val target = favoriteTargetItem!!
        FavoriteTargetPickerSheet(
            folders = favoriteFolders.map { FavoriteFolderOption(it.id, it.title) },
            onPickFolder = { folderId ->
                showFavoritePicker = false
                favoriteTargetItem = null
                viewModel.addFavorite(target.first, target.second, folderId)
            },
            onCreateNewFolder = { folderName ->
                showFavoritePicker = false
                favoriteTargetItem = null
                viewModel.addFavoriteToNewFolder(target.first, target.second, folderName)
            },
            onDismiss = {
                showFavoritePicker = false
                favoriteTargetItem = null
            },
        )
    }

    val displayTitle = displayName?.ifBlank { stringResource(R.string.home_folder_unknown) }
        ?: stringResource(R.string.home_all_videos)

    val readyFeed = uiState.mediaFeed as? MediaFeedState.Ready
    val totalCount = readyFeed?.totalCount ?: 0

    val viewMode = uiState.viewMode
    val gridState = rememberLazyGridState()
    val listState = rememberLazyGridState()
    val activeGridState = if (viewMode == FolderViewMode.GRID) gridState else listState

    val hasMore = readyFeed?.hasMore == true
    val loadedCount = readyFeed?.filteredVideos?.size ?: 0
    LaunchedEffect(activeGridState, hasMore, loadedCount) {
        if (!hasMore || loadedCount <= 0) return@LaunchedEffect
        snapshotFlow { activeGridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
            .distinctUntilChanged()
            .filter { lastVisible -> lastVisible != null && lastVisible >= loadedCount - 5 }
            .collect {
                viewModel.loadMore()
            }
    }

    val onAddFavoriteHandler: (String, String) -> Unit = remember {
        { uri, title ->
            favoriteTargetItem = uri to title
            showFavoritePicker = true
        }
    }
    val onPlayVideoHandler: (VideoMediaItem) -> Unit = remember(coroutineScope, viewModel, onPlayVideo) {
        { videoItem ->
            coroutineScope.launch {
                onPlayVideo(videoItem, viewModel.playbackQueue())
            }
        }
    }
    val onPlayFromStartHandler: (VideoMediaItem) -> Unit = remember(coroutineScope, viewModel, onPlayVideoFromStart) {
        { videoItem ->
            coroutineScope.launch {
                onPlayVideoFromStart(videoItem, viewModel.playbackQueue())
            }
        }
    }
    val onDeleteHandler: (VideoMediaItem) -> Unit = remember(viewModel) {
        { videoItem -> viewModel.deleteVideo(videoItem) }
    }
    val onMoreClickHandler: (VideoMediaItem) -> Unit = remember {
        { videoItem -> actionTargetItem = videoItem }
    }

    val overlayItem = actionTargetItem ?: detailsTargetItem ?: deleteTargetItem
    if (overlayItem != null) {
        val availableSubtitles = probedActionSubtitles
            ?.takeIf { it.first == overlayItem.uriString }
            ?.second
            .orEmpty()
        VideoItemActionOverlays(
            item = overlayItem,
            playbackProgress = readyFeed?.playbackMap?.get(overlayItem.uriString),
            showActionSheet = actionTargetItem != null,
            showDetailsDialog = detailsTargetItem != null,
            showConfirmDialog = deleteTargetItem != null,
            onPlayFromStart = { onPlayFromStartHandler(overlayItem) },
            onAddFavorite = onAddFavoriteHandler,
            onDelete = { onDeleteHandler(overlayItem) },
            onOpenDetails = {
                detailsTargetItem = actionTargetItem ?: overlayItem
                actionTargetItem = null
            },
            onOpenDeleteConfirm = {
                deleteTargetItem = actionTargetItem ?: overlayItem
                actionTargetItem = null
            },
            onDismissActionSheet = { actionTargetItem = null },
            onDismissDetails = { detailsTargetItem = null },
            onDismissConfirm = { deleteTargetItem = null },
            onExportSubtitles = if (availableSubtitles.isNotEmpty()) {
                {
                    if (availableSubtitles.size == 1) {
                        val single = availableSubtitles.first()
                        if (single.isStyledAss) {
                            exportFormatTarget = overlayItem to single
                        } else {
                            launchSafSubtitleExport(overlayItem, single, preferAss = false)
                        }
                    } else {
                        exportTrackPickerTarget = overlayItem to availableSubtitles
                    }
                }
            } else {
                null
            },
        )
    }

    exportTrackPickerTarget?.let { (mediaItem, tracks) ->
        GyroOptionBottomSheet(
            title = stringResource(R.string.sub_export_pick_track_title),
            options = tracks.map { track ->
                val title = track.title?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.track_builtin_subtitle_fmt, track.ordinal + 1)
                val subtitle = listOfNotNull(
                    track.codec.uppercase(),
                    track.language?.uppercase(),
                ).joinToString(" · ")
                GyroOptionItem(
                    title = title,
                    subtitle = subtitle,
                    selected = false,
                )
            },
            onSelect = { index ->
                exportTrackPickerTarget = null
                tracks.getOrNull(index)?.let { chosen ->
                    if (chosen.isStyledAss) {
                        exportFormatTarget = mediaItem to chosen
                    } else {
                        launchSafSubtitleExport(mediaItem, chosen, preferAss = false)
                    }
                }
            },
            onDismiss = { exportTrackPickerTarget = null },
        )
    }

    exportFormatTarget?.let { (mediaItem, track) ->
        GyroOptionBottomSheet(
            title = stringResource(R.string.sub_export_format_title),
            options = listOf(
                GyroOptionItem(
                    title = stringResource(R.string.sub_export_format_ass),
                    subtitle = stringResource(R.string.sub_export_format_ass_desc),
                    selected = true,
                ),
                GyroOptionItem(
                    title = stringResource(R.string.sub_export_format_srt),
                    subtitle = stringResource(R.string.sub_export_format_srt_desc),
                    selected = false,
                ),
            ),
            onSelect = { index ->
                exportFormatTarget = null
                launchSafSubtitleExport(mediaItem, track, preferAss = (index == 0))
            },
            onDismiss = { exportFormatTarget = null },
        )
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = if (uiState.isSearching) GyroTopBarMode.Solid else GyroTopBarMode.Immersive,
        contentMaxWidth = if (viewMode == FolderViewMode.GRID) {
            GyroAdaptiveWidthDefaults.VideoGridMaxWidth
        } else {
            GyroAdaptiveWidthDefaults.MediaListMaxWidth
        },
        topBar = {
            FolderDetailTopBar(
                isSearching = uiState.isSearching,
                searchQuery = uiState.searchQuery,
                onSearchQueryChange = { viewModel.onSearchQueryChange(it) },
                onToggleSearch = { viewModel.toggleSearch(it) },
                displayTitle = displayTitle,
                totalCount = totalCount,
                onBack = onBack,
                sortOrder = uiState.sortOrder,
                onSetSortOrder = { viewModel.setSortOrder(it) },
                viewMode = viewMode,
                onSelectViewMode = { viewModel.setViewMode(it) },
                onOpenSearch = { onOpenSearch(folderId) },
            )
        },
    ) { contentPadding ->
        when (val feed = uiState.mediaFeed) {
            is MediaFeedState.Loading -> {
                GyroLoadingState(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(contentPadding),
                )
            }
            is MediaFeedState.Ready -> {
                if (feed.filteredVideos.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(contentPadding),
                        contentAlignment = Alignment.Center,
                    ) {
                        GyroEmptyState(
                            icon = if (uiState.isSearching) GyroIcons.Search else GyroIcons.Movie,
                            title = stringResource(
                                if (uiState.isSearching) R.string.home_empty_search_title
                                else R.string.home_empty_videos_title
                            ),
                        )
                    }
                } else {
                    val layoutDirection = LocalLayoutDirection.current
                    val viewModeMotion = rememberViewModeMotionSpecs()

                    @OptIn(ExperimentalSharedTransitionApi::class)
                    SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
                        AnimatedContent(
                            targetState = viewMode == FolderViewMode.GRID,
                            transitionSpec = { viewModeSharedContentTransform() },
                            label = "folder_detail_view_mode",
                        ) { targetIsGrid ->
                            val targetPadding = if (targetIsGrid) {
                                PaddingValues(
                                    start = contentPadding.calculateStartPadding(layoutDirection) + 16.dp,
                                    top = contentPadding.calculateTopPadding() + 7.dp,
                                    end = contentPadding.calculateEndPadding(layoutDirection) + 16.dp,
                                    bottom = contentPadding.calculateBottomPadding() + 7.dp,
                                )
                            } else {
                                contentPadding
                            }

                            LazyVerticalGrid(
                                columns = if (targetIsGrid) GridCells.Adaptive(minSize = 152.dp) else GridCells.Fixed(1),
                                state = if (targetIsGrid) gridState else listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = targetPadding,
                                horizontalArrangement = if (targetIsGrid) {
                                    Arrangement.spacedBy(12.dp)
                                } else {
                                    Arrangement.spacedBy(0.dp)
                                },
                                verticalArrangement = if (targetIsGrid) {
                                    Arrangement.spacedBy(14.dp)
                                } else {
                                    Arrangement.spacedBy(0.dp)
                                },
                            ) {
                                items(
                                    items = feed.filteredVideos,
                                    key = { item -> item.uriString },
                                    contentType = { if (targetIsGrid) "video_grid" else "video_list" },
                                ) { videoItem ->
                                    val progress = feed.playbackMap[videoItem.uriString]
                                    val onClick = remember(videoItem, onPlayVideoHandler) {
                                        { onPlayVideoHandler(videoItem) }
                                    }
                                    val onPlayFromStart = remember(videoItem, onPlayFromStartHandler) {
                                        { onPlayFromStartHandler(videoItem) }
                                    }
                                    val onMoreClick = remember(videoItem, onMoreClickHandler) {
                                        { onMoreClickHandler(videoItem) }
                                    }
                                    val sharedThumbModifier = Modifier.sharedElement(
                                        sharedContentState = rememberSharedContentState(
                                            key = "folder_video_thumb:${videoItem.uriString}",
                                        ),
                                        animatedVisibilityScope = this@AnimatedContent,
                                        boundsTransform = { _, _ -> viewModeMotion.boundsSpec },
                                    )
                                    VideoCard(
                                        item = videoItem,
                                        playbackProgress = progress,
                                        onClick = onClick,
                                        onPlayFromStart = onPlayFromStart,
                                        onMoreClick = onMoreClick,
                                        isGrid = targetIsGrid,
                                        showDivider = false,
                                        modifier = Modifier.fillMaxWidth(),
                                        thumbnailModifier = sharedThumbModifier,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
