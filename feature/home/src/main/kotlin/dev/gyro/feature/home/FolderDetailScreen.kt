package dev.gyro.feature.home

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroEmptyState
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroLoadingState
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.GyroSnackbarHost
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.readMediaPermission
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.feature.home.component.FolderViewMode
import dev.gyro.feature.home.component.VideoCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 本地文件夹详情页（独立的二级路由 Screen）。
 * [FolderDetailViewModel.folderName] 为 null 时作为「全部视频」平铺浏览页。
 */
@Composable
fun FolderDetailScreen(
    onBack: () -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onOpenUri: (Uri) -> Unit,
    viewModel: FolderDetailViewModel,
    modifier: Modifier = Modifier,
    onOpenSearch: (String?) -> Unit = {},
) {
    val folderName = viewModel.folderName
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val favoriteFolders by viewModel.favoriteFolders.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.updateMediaPermission(readMediaPermission(context).granted)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    var favoriteTargetItem by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showFavoritePicker by remember { mutableStateOf(false) }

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
                is FolderDetailEvent.RequestDeleteConsent -> {
                    deleteConsentLauncher.launch(
                        IntentSenderRequest.Builder(event.intentSender).build()
                    )
                }
                is FolderDetailEvent.ShowMessage -> {
                    snackbarHostState.showSnackbar(event.message)
                }
            }
        }
    }

    BackHandler(enabled = uiState.isSearching) {
        viewModel.toggleSearch(false)
    }

    // 收藏弹窗
    if (showFavoritePicker && favoriteTargetItem != null) {
        val target = favoriteTargetItem!!
        val options = listOf(
            GyroOptionItem(
                title = stringResource(R.string.favorite_title),
                selected = false,
            )
        ) + favoriteFolders.map { folder ->
            GyroOptionItem(
                title = folder.title,
                selected = false,
            )
        }
        GyroOptionBottomSheet(
            title = stringResource(R.string.favorite_pick_target_title),
            options = options,
            onSelect = { index ->
                showFavoritePicker = false
                favoriteTargetItem = null
                val parentId = if (index == 0) null else favoriteFolders[index - 1].id
                viewModel.addFavorite(target.first, target.second, parentId)
            },
            onDismiss = {
                showFavoritePicker = false
                favoriteTargetItem = null
            },
        )
    }

    val displayTitle = folderName?.ifBlank { stringResource(R.string.home_folder_unknown) }
        ?: stringResource(R.string.home_all_videos)

    val readyFeed = uiState.mediaFeed as? MediaFeedState.Ready
    val totalCount = readyFeed?.totalCount ?: 0

    var viewMode by rememberSaveable { mutableStateOf(FolderViewMode.LIST) }
    val gridState = rememberLazyGridState()

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = if (uiState.isSearching) GyroTopBarMode.Solid else GyroTopBarMode.Immersive,
        contentMaxWidth = if (viewMode == FolderViewMode.GRID) {
            GyroAdaptiveWidthDefaults.VideoGridMaxWidth
        } else {
            GyroAdaptiveWidthDefaults.MediaListMaxWidth
        },
        snackbarHost = { GyroSnackbarHost(snackbarHostState) },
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
                onSelectViewMode = { viewMode = it },
                onOpenSearch = { onOpenSearch(folderName) },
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
                val layoutDirection = LocalLayoutDirection.current
                val isGridMode = viewMode == FolderViewMode.GRID && feed.filteredVideos.isNotEmpty()
                val gridContentPadding = if (isGridMode) {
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
                    columns = GridCells.Adaptive(minSize = 152.dp),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = gridContentPadding,
                    horizontalArrangement = if (isGridMode) {
                        Arrangement.spacedBy(12.dp)
                    } else {
                        Arrangement.spacedBy(0.dp)
                    },
                    verticalArrangement = if (isGridMode) {
                        Arrangement.spacedBy(14.dp)
                    } else {
                        Arrangement.spacedBy(0.dp)
                    },
                ) {
                    if (feed.filteredVideos.isEmpty()) {
                        item(
                            key = "folder_empty",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            GyroEmptyState(
                                icon = if (uiState.isSearching) GyroIcons.Search else GyroIcons.Movie,
                                title = stringResource(
                                    if (uiState.isSearching) R.string.home_empty_search_title
                                    else R.string.home_empty_videos_title
                                ),
                            )
                        }
                    } else if (viewMode == FolderViewMode.GRID) {
                        itemsIndexed(
                            items = feed.filteredVideos,
                            key = { _, item -> item.uriString },
                        ) { index, videoItem ->
                            if (feed.hasMore && index >= feed.filteredVideos.lastIndex - 4) {
                                LaunchedEffect(feed.filteredVideos.size) {
                                    viewModel.loadMore()
                                }
                            }
                            val progress = feed.playbackMap[videoItem.uriString]
                            VideoCard(
                                item = videoItem,
                                playbackProgress = progress,
                                onClick = {
                                    coroutineScope.launch {
                                        onPlayVideo(videoItem, viewModel.playbackQueue())
                                    }
                                },
                                onPlayFromStart = {
                                    coroutineScope.launch {
                                        onPlayVideo(videoItem, viewModel.playbackQueue())
                                    }
                                },
                                onDelete = { viewModel.deleteVideo(videoItem) },
                                onAddFavorite = { uri, title ->
                                    favoriteTargetItem = uri to title
                                    showFavoritePicker = true
                                },
                                showFolderInSubtitle = folderName == null,
                                isGrid = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    } else {
                        itemsIndexed(
                            items = feed.filteredVideos,
                            key = { _, item -> item.uriString },
                            span = { _, _ -> GridItemSpan(maxLineSpan) },
                        ) { index, videoItem ->
                            if (feed.hasMore && index >= feed.filteredVideos.lastIndex - 4) {
                                LaunchedEffect(feed.filteredVideos.size) {
                                    viewModel.loadMore()
                                }
                            }
                            val progress = feed.playbackMap[videoItem.uriString]
                            VideoCard(
                                item = videoItem,
                                playbackProgress = progress,
                                onClick = {
                                    coroutineScope.launch {
                                        onPlayVideo(videoItem, viewModel.playbackQueue())
                                    }
                                },
                                onPlayFromStart = {
                                    coroutineScope.launch {
                                        onPlayVideo(videoItem, viewModel.playbackQueue())
                                    }
                                },
                                onDelete = { viewModel.deleteVideo(videoItem) },
                                onAddFavorite = { uri, title ->
                                    favoriteTargetItem = uri to title
                                    showFavoritePicker = true
                                },
                                showFolderInSubtitle = folderName == null,
                                showDivider = false,
                            )
                        }
                    }
                }
            }
        }
    }
}
