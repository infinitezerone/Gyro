package dev.gyro.feature.home

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.component.GyroEmptyState
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.GyroLoadingState
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.GyroSearchBar
import dev.gyro.core.designsystem.component.GyroSnackbarHost
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.MediaFolderRow
import dev.gyro.core.designsystem.component.readMediaPermission
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.feature.home.component.VideoCard
import kotlinx.coroutines.launch

/**
 * 本地独立搜索页：悬浮胶囊搜索框 + 最近搜索历史 + 目录范围过滤 + 文件夹/视频双分区结果。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    onBack: () -> Unit,
    onOpenFolder: (String) -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    viewModel: SearchViewModel,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val favoriteFolders by viewModel.favoriteFolders.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val keyboardController = LocalSoftwareKeyboardController.current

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
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.refreshMedia()
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is SearchUiEvent.RequestDeleteConsent -> {
                    deleteConsentLauncher.launch(
                        IntentSenderRequest.Builder(event.intentSender).build(),
                    )
                }
                is SearchUiEvent.ShowMessage -> {
                    snackbarHostState.showSnackbar(event.message)
                }
            }
        }
    }

    if (showFavoritePicker && favoriteTargetItem != null) {
        val target = favoriteTargetItem!!
        val options = listOf(
            GyroOptionItem(
                title = stringResource(R.string.favorite_title),
                selected = false,
            ),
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

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.MediaListMaxWidth,
        snackbarHost = { GyroSnackbarHost(snackbarHostState) },
        topBar = {
            SearchTopBar(
                query = uiState.query,
                onQueryChange = viewModel::onQueryChange,
                onSubmit = {
                    viewModel.submitSearch()
                    keyboardController?.hide()
                },
                onBack = onBack,
            )
        },
    ) { contentPadding ->
        val readyFeed = uiState.mediaFeed as? MediaFeedState.Ready
        val folders = readyFeed?.folders.orEmpty()

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            if (folders.size > 1) {
                item(key = "search_scope_chips") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(key = "scope_all") {
                            GyroChip(
                                label = stringResource(R.string.search_scope_all),
                                selected = uiState.selectedFolder == null,
                                onClick = { viewModel.selectFolder(null) },
                            )
                        }
                        items(folders, key = { "scope:$it" }) { folder ->
                            GyroChip(
                                label = folder.ifBlank { stringResource(R.string.home_folder_unknown) },
                                selected = uiState.selectedFolder == folder,
                                onClick = { viewModel.selectFolder(folder) },
                            )
                        }
                    }
                }
            }

            if (uiState.query.isBlank()) {
                if (uiState.recentSearches.isNotEmpty()) {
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
                            TextButton(onClick = viewModel::clearRecentSearches) {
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
                            uiState.recentSearches.forEach { keyword ->
                                GyroChip(
                                    label = keyword,
                                    selected = false,
                                    onClick = {
                                        viewModel.onQueryChange(keyword)
                                        viewModel.submitSearch(keyword)
                                        keyboardController?.hide()
                                    },
                                )
                            }
                        }
                    }
                } else {
                    item(key = "search_prompt_empty") {
                        GyroEmptyState(
                            icon = GyroIcons.Search,
                            title = stringResource(R.string.search_empty_prompt_title),
                            description = stringResource(R.string.search_empty_prompt_desc),
                        )
                    }
                }
            } else {
                when (readyFeed) {
                    null -> {
                        item(key = "search_loading") {
                            GyroLoadingState()
                        }
                    }
                    else -> {
                        val matchingFolders = uiState.matchingFolders
                        val videos = readyFeed.filteredVideos
                        if (matchingFolders.isEmpty() && videos.isEmpty()) {
                            item(key = "search_no_result") {
                                GyroEmptyState(
                                    icon = GyroIcons.Search,
                                    title = stringResource(R.string.home_empty_search_title),
                                )
                            }
                        } else {
                            if (matchingFolders.isNotEmpty()) {
                                item(key = "folders_header") {
                                    SearchSectionHeader(
                                        title = stringResource(R.string.search_section_folders),
                                    )
                                }
                                itemsIndexed(
                                    items = matchingFolders,
                                    key = { _, folder -> "folder:${folder.folderName}" },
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
                                            viewModel.submitSearch()
                                            keyboardController?.hide()
                                            onOpenFolder(folder.folderName)
                                        },
                                        showDivider = false,
                                        showChevron = false,
                                    )
                                }
                            }
                            if (videos.isNotEmpty()) {
                                item(key = "videos_header") {
                                    SearchSectionHeader(
                                        title = stringResource(
                                            R.string.search_section_videos_fmt,
                                            readyFeed.totalCount,
                                        ),
                                    )
                                }
                                itemsIndexed(
                                    items = videos,
                                    key = { _, item -> "video:${item.uriString}" },
                                ) { index, videoItem ->
                                    if (readyFeed.hasMore && index >= videos.lastIndex - 4) {
                                        LaunchedEffect(videos.size) {
                                            viewModel.loadMore()
                                        }
                                    }
                                    val progress = readyFeed.playbackMap[videoItem.uriString]
                                    VideoCard(
                                        item = videoItem,
                                        playbackProgress = progress,
                                        onClick = {
                                            viewModel.submitSearch()
                                            keyboardController?.hide()
                                            coroutineScope.launch {
                                                onPlayVideo(videoItem, viewModel.playbackQueue())
                                            }
                                        },
                                        onPlayFromStart = {
                                            viewModel.submitSearch()
                                            keyboardController?.hide()
                                            coroutineScope.launch {
                                                onPlayVideo(videoItem, viewModel.playbackQueue())
                                            }
                                        },
                                        onDelete = { viewModel.deleteVideo(videoItem) },
                                        onAddFavorite = { uri, title ->
                                            favoriteTargetItem = uri to title
                                            showFavoritePicker = true
                                        },
                                        showFolderInSubtitle = uiState.selectedFolder == null,
                                        showDivider = false,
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

@Composable
private fun SearchTopBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GyroFloatingTopBarActionButton(
            onClick = onBack,
            icon = GyroIcons.Back,
            contentDescription = stringResource(R.string.action_back),
        )
        GyroSearchBar(
            query = query,
            onQueryChange = onQueryChange,
            placeholder = stringResource(R.string.home_search_hint),
            onSubmit = onSubmit,
            focusRequester = focusRequester,
            modifier = Modifier.weight(1f),
        )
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
