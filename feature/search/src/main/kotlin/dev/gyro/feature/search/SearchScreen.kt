package dev.gyro.feature.search

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.R
import dev.gyro.core.ui.component.media.FavoriteFolderOption
import dev.gyro.core.ui.component.media.FavoriteTargetPickerSheet
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.settings.GyroChip
import dev.gyro.core.designsystem.component.chrome.GyroEmptyState
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingSearchTopBar
import dev.gyro.core.designsystem.component.chrome.GyroLoadingState
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.component.media.MediaFolderRow
import dev.gyro.core.designsystem.component.media.MediaItemCard
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.MediaFolderSummary
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.model.SearchScope
import dev.gyro.core.ui.FavoriteItemRow
import dev.gyro.core.ui.VideoCard
import dev.gyro.core.ui.VideoThumbnail
import dev.gyro.core.domain.usecase.MediaItemActionOutcome
import dev.gyro.core.ui.showFavoriteAddedFeedback
import dev.gyro.core.ui.showMediaDeleteFailedFeedback
import dev.gyro.core.ui.showMediaDeletedFeedback
import dev.gyro.core.ui.playFavoriteItem
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Unified search page.
 *
 * The search domain is decided by the entry point and locked to [SearchScope]; no in-page switching: home 'Local / Network / Playlists'
 * each enter their own domain, and entering from folder detail gives in-folder local search.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    onBack: () -> Unit,
    onOpenFolder: (FolderId) -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    viewModel: SearchViewModel,
    modifier: Modifier = Modifier,
    onPlayVideoFromStart: (VideoMediaItem, List<VideoMediaItem>) -> Unit = onPlayVideo,
    onOpenCollection: (folderId: String, title: String) -> Unit = { _, _ -> },
    onOpenRemoteBrowser: (sourceId: String, initialPath: String?) -> Unit = { _, _ -> },
    onOpenUri: (Uri) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val favoriteFolders by viewModel.favoriteFolders.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()
    val resources = LocalResources.current
    val snackbarHostState = LocalSnackbarHostState.current
    val keyboardController = LocalSoftwareKeyboardController.current

    var favoriteTargetItem by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showFavoritePicker by remember { mutableStateOf(false) }

    val deleteConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.refreshMedia()
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is SearchUiEvent.ActionFeedback -> {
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
                is SearchUiEvent.ShowMessage -> {
                    snackbarHostState.showTransient(event.message)
                }
            }
        }
    }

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

    val submitAndHideKeyboard: () -> Unit = {
        viewModel.submitSearch()
        keyboardController?.hide()
    }

    val localResultsState = uiState.results as? SearchResults.Local
    val searchPlaceholder = if (
        localResultsState != null &&
        localResultsState.selectedFolder != null &&
        !localResultsState.selectedFolderName.isNullOrBlank()
    ) {
        stringResource(R.string.search_hint_in_folder_fmt, localResultsState.selectedFolderName)
    } else {
        stringResource(uiState.scope.searchHintRes())
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.MediaListMaxWidth,
        topBar = {
            GyroFloatingSearchTopBar(
                state = viewModel.searchQueryState,
                placeholder = searchPlaceholder,
                onBack = onBack,
                backContentDescription = stringResource(R.string.action_back),
                onSubmit = submitAndHideKeyboard,
                searchAction = submitAndHideKeyboard,
            )
        },
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            // The history panel looks at 'committed', not the draft: typing without submitting leaves results full, so the page must not pretend to be searching.
            if (uiState.query.isBlank()) {
                if (localResultsState != null && localResultsState.selectedFolder != null) {
                    item(key = "search_folder_context") {
                        SearchFolderContextPill(
                            folderName = localResultsState.selectedFolderName.orEmpty()
                                .ifBlank { stringResource(R.string.home_folder_unknown) },
                            onClear = { viewModel.selectFolder(null) },
                        )
                    }
                }
                recentSearchesSection(
                    recentSearches = uiState.recentSearches,
                    scope = uiState.scope,
                    onPickKeyword = { keyword ->
                        viewModel.onQueryChange(keyword)
                        viewModel.submitSearch(keyword)
                        keyboardController?.hide()
                    },
                    onClear = viewModel::clearRecentSearches,
                )
            } else {
                when (val results = uiState.results) {
                    is SearchResults.Local -> localResults(
                        results = results,
                        viewModel = viewModel,
                        onSubmit = submitAndHideKeyboard,
                        onOpenFolder = onOpenFolder,
                        onPlayVideo = onPlayVideo,
                        onPlayVideoFromStart = onPlayVideoFromStart,
                        onAddFavorite = { uri, title ->
                            favoriteTargetItem = uri to title
                            showFavoritePicker = true
                        },
                        coroutineScope = coroutineScope,
                    )

                    is SearchResults.Playlist -> playlistResults(
                        results = results,
                        onOpenCollection = { node ->
                            submitAndHideKeyboard()
                            onOpenCollection(node.id, node.title)
                        },
                        onPlayNode = { node, siblings ->
                            submitAndHideKeyboard()
                            playFavoriteItem(
                                node = node,
                                onPlayVideo = onPlayVideo,
                                onOpenUri = onOpenUri,
                                onOpenRemoteBrowser = onOpenRemoteBrowser,
                                siblings = siblings,
                            )
                        },
                    )
                }
            }
        }
    }
}

private fun SearchScope.searchHintRes(): Int = when (this) {
    SearchScope.LOCAL -> R.string.search_hint_local
    SearchScope.PLAYLIST -> R.string.search_hint_playlist
}

@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.recentSearchesSection(
    recentSearches: List<String>,
    scope: SearchScope,
    onPickKeyword: (String) -> Unit,
    onClear: () -> Unit,
) {
    if (recentSearches.isEmpty()) {
        item(key = "search_prompt_empty") {
            when (scope) {
                SearchScope.LOCAL -> GyroEmptyState(
                    icon = GyroIcons.Search,
                    title = stringResource(R.string.search_empty_prompt_title),
                    description = stringResource(R.string.search_empty_prompt_desc),
                )
                SearchScope.PLAYLIST -> GyroEmptyState(
                    icon = GyroIcons.Search,
                    title = stringResource(R.string.search_prompt_playlist_title),
                    description = stringResource(R.string.search_prompt_playlist_desc),
                )
            }
        }
        return
    }

    item(key = "recent_header") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.search_recent_title),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = GyroColors.TextSecondary,
            )
            TextButton(onClick = onClear) {
                Text(
                    text = stringResource(R.string.action_clear),
                    color = GyroColors.PrimaryLight,
                    fontSize = 13.sp,
                )
            }
        }
    }
    item(key = "recent_chips") {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            recentSearches.forEach { keyword ->
                GyroChip(
                    label = keyword,
                    selected = false,
                    onClick = { onPickKeyword(keyword) },
                )
            }
        }
    }
}

private fun LazyListScope.localResults(
    results: SearchResults.Local,
    viewModel: SearchViewModel,
    onSubmit: () -> Unit,
    onOpenFolder: (FolderId) -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onPlayVideoFromStart: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onAddFavorite: (uri: String, title: String) -> Unit,
    coroutineScope: CoroutineScope,
) {
    val readyFeed = results.mediaFeed as? MediaFeedState.Ready

    searchScopeFilters(results, viewModel)

    if (readyFeed == null) {
        item(key = "search_loading") { GyroLoadingState() }
        return
    }

    val matchingFolders = results.matchingFolders
    val matchingDownloads = results.matchingDownloads
    val videos = readyFeed.filteredVideos
    if (matchingFolders.isEmpty() && matchingDownloads.isEmpty() && videos.isEmpty()) {
        item(key = "search_no_result") {
            GyroEmptyState(
                icon = GyroIcons.Search,
                title = stringResource(R.string.home_empty_search_title),
                actions = if (results.selectedFolder != null) {
                    {
                        FilledTonalButton(onClick = { viewModel.selectFolder(null) }) {
                            Text(stringResource(R.string.search_expand_all_videos))
                        }
                    }
                } else {
                    null
                },
            )
        }
        return
    }

    matchingFolderItems(matchingFolders, onSubmit, onOpenFolder)

    localVideoItems(
        results = results,
        readyFeed = readyFeed,
        videos = videos,
        viewModel = viewModel,
        onSubmit = onSubmit,
        onPlayVideo = onPlayVideo,
        onPlayVideoFromStart = onPlayVideoFromStart,
        onAddFavorite = onAddFavorite,
        coroutineScope = coroutineScope,
    )

    matchingDownloadItems(matchingDownloads, onSubmit, onPlayVideo)
}

private fun LazyListScope.searchScopeFilters(
    results: SearchResults.Local,
    viewModel: SearchViewModel,
) {
    if (results.resultFolderFacets.size > 1) {
        item(key = "search_scope_facets") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "scope_all") {
                    GyroChip(
                        label = "${stringResource(R.string.search_scope_all)} ${results.totalUnfilteredCount}",
                        selected = results.selectedFolder == null,
                        onClick = { viewModel.selectFolder(null) },
                    )
                }
                items(results.resultFolderFacets, key = { "scope:${it.folderId.value}" }) { facet ->
                    val folderLabel = facet.folderName.ifBlank { stringResource(R.string.home_folder_unknown) }
                    GyroChip(
                        label = "$folderLabel ${facet.matchCount}",
                        selected = results.selectedFolder == facet.folderId,
                        onClick = { viewModel.selectFolder(facet.folderId) },
                    )
                }
            }
        }
    } else if (results.selectedFolder != null) {
        item(key = "search_folder_context") {
            SearchFolderContextPill(
                folderName = results.selectedFolderName.orEmpty()
                    .ifBlank { stringResource(R.string.home_folder_unknown) },
                onClear = { viewModel.selectFolder(null) },
            )
        }
    }
}

private fun LazyListScope.matchingFolderItems(
    matchingFolders: List<MediaFolderSummary>,
    onSubmit: () -> Unit,
    onOpenFolder: (FolderId) -> Unit,
) {
    if (matchingFolders.isEmpty()) return
    item(key = "folders_header") {
        SearchSectionHeader(stringResource(R.string.search_section_folders))
    }
    itemsIndexed(
        items = matchingFolders,
        key = { _, folder -> "folder:${folder.folderId.value}" },
    ) { _, folder ->
        val folderTitle = folder.folderName.ifBlank {
            stringResource(R.string.home_folder_unknown)
        }
        val countText = pluralStringResource(
            R.plurals.home_video_count,
            folder.videoCount,
            folder.videoCount,
        )
        MediaFolderRow(
            name = folderTitle,
            subtitle = countText,
            onClick = {
                onSubmit()
                onOpenFolder(folder.folderId)
            },
            showDivider = false,
            showChevron = false,
        )
    }
}

private fun LazyListScope.matchingDownloadItems(
    matchingDownloads: List<DownloadTask>,
    onSubmit: () -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
) {
    if (matchingDownloads.isEmpty()) return
    item(key = "downloads_header") {
        SearchSectionHeader(stringResource(R.string.search_section_downloads))
    }
    val downloadItems = matchingDownloads.mapNotNull { task ->
        val path = task.localPath ?: return@mapNotNull null
        val file = File(path)
        if (!file.isFile) return@mapNotNull null
        task to VideoMediaItem(
            id = task.id.hashCode().toLong(),
            uriString = Uri.fromFile(file).toString(),
            displayName = task.fileName,
            durationMs = 0L,
            sizeBytes = task.totalBytes.takeIf { it > 0L } ?: file.length(),
            width = 0,
            height = 0,
            dateModified = task.completedAtMs ?: task.updatedAtMs,
            folderName = "Downloads",
        )
    }
    val downloadQueue = downloadItems.map { it.second }
    itemsIndexed(
        items = downloadItems,
        key = { _, (task, _) -> "download:${task.id}" },
    ) { _, (task, videoItem) ->
        MediaItemCard(
            title = task.fileName,
            subtitle = videoItem.formattedSize,
            accentBadge = stringResource(R.string.downloads_badge_offline),
            onClick = {
                onSubmit()
                onPlayVideo(videoItem, downloadQueue)
            },
            showDivider = false,
        ) {
            VideoThumbnail(
                uri = remember(videoItem.uriString) { videoItem.uriString.toUri() },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private fun LazyListScope.localVideoItems(
    results: SearchResults.Local,
    readyFeed: MediaFeedState.Ready,
    videos: List<VideoMediaItem>,
    viewModel: SearchViewModel,
    onSubmit: () -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onPlayVideoFromStart: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onAddFavorite: (uri: String, title: String) -> Unit,
    coroutineScope: CoroutineScope,
) {
    if (videos.isEmpty()) return

    item(key = "videos_header") {
        SearchSectionHeader(
            stringResource(R.string.search_section_videos_fmt, readyFeed.totalCount),
        )
    }
    itemsIndexed(
        items = videos,
        key = { _, item -> "video:${item.uriString}" },
    ) { index, videoItem ->
        if (readyFeed.hasMore && index >= videos.lastIndex - 4) {
            LaunchedEffect(videos.size) { viewModel.loadMore() }
        }
        val progress = readyFeed.playbackMap[videoItem.uriString]
        VideoCard(
            item = videoItem,
            playbackProgress = progress,
            onClick = {
                onSubmit()
                coroutineScope.launch {
                    onPlayVideo(videoItem, viewModel.playbackQueue())
                }
            },
            onPlayFromStart = {
                onSubmit()
                coroutineScope.launch {
                    onPlayVideoFromStart(videoItem, viewModel.playbackQueue())
                }
            },
            onDelete = { viewModel.deleteVideo(videoItem) },
            onAddFavorite = onAddFavorite,
            showDivider = false,
        )
    }
}

private fun LazyListScope.playlistResults(
    results: SearchResults.Playlist,
    onOpenCollection: (FavoriteNode) -> Unit,
    onPlayNode: (FavoriteNode, List<FavoriteNode>) -> Unit,
) {
    if (results.nodes.isEmpty()) {
        item(key = "playlist_no_result") {
            GyroEmptyState(
                icon = GyroIcons.Search,
                title = stringResource(R.string.home_empty_search_title),
            )
        }
        return
    }

    item(key = "playlist_header") {
        SearchSectionHeader(
            stringResource(R.string.search_section_playlist_fmt, results.nodes.size),
        )
    }
    itemsIndexed(
        items = results.nodes,
        key = { _, node -> "favorite:${node.id}" },
    ) { index, node ->
        if (node.isFolder) {
            val childCount = results.childCounts[node.id] ?: 0
            MediaFolderRow(
                name = node.title,
                subtitle = stringResource(R.string.playlist_item_count_fmt, childCount),
                onClick = { onOpenCollection(node) },
                showDivider = index < results.nodes.lastIndex,
                showChevron = false,
                leading = {
                    Icon(
                        imageVector = GyroIcons.PlaylistPlay,
                        contentDescription = null,
                        tint = GyroColors.Primary,
                        modifier = Modifier.size(30.dp),
                    )
                },
            )
        } else {
            FavoriteItemRow(
                node = node,
                onClick = {
                    onPlayNode(
                        node,
                        results.allNodes.filter { it.parentId == node.parentId },
                    )
                },
                showDivider = index < results.nodes.lastIndex,
            )
        }
    }
}

@Composable
private fun SearchFolderContextPill(
    folderName: String,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = GyroColors.SurfaceVariant,
            modifier = Modifier.clickable(onClick = onClear),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = GyroIcons.Folder,
                    contentDescription = null,
                    tint = GyroColors.TextSecondary,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = stringResource(R.string.search_scope_in_folder_fmt, folderName),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = GyroColors.TextPrimary,
                    maxLines = 1,
                )
                Icon(
                    imageVector = GyroIcons.Close,
                    contentDescription = stringResource(R.string.action_clear),
                    tint = GyroColors.TextSecondary,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@Composable
private fun SearchSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = title,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = GyroColors.TextSecondary,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
    )
}
