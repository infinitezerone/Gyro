package dev.gyro.feature.home

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroCard
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.readMediaPermission
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.feature.home.component.VideoCard
import dev.gyro.feature.home.component.sortOptionLabelRes
import dev.gyro.feature.home.component.sortShortLabelRes
import kotlinx.coroutines.launch

/**
 * 本地文件夹详情页（独立的二级路由 Screen）。
 * [folderName] 为 null 时作为「全部视频」平铺浏览页。
 */
@Composable
fun FolderDetailScreen(
    folderName: String?,
    onBack: () -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onOpenUri: (Uri) -> Unit,
    viewModel: FolderDetailViewModel,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val subtitleCoverage by viewModel.subtitleFolderCoverage.collectAsStateWithLifecycle()
    val favoriteFolders by viewModel.favoriteFolders.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val grantedMsg = stringResource(R.string.subtitle_auto_match_granted_empty)
    var dismissSubtitleBanner by rememberSaveable(folderName) { mutableStateOf(false) }

    val subtitleFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.authorizeSubtitleFolder(treeUri, grantedMsg)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, folderName, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.initFolder(folderName, readMediaPermission(context).granted)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(folderName) {
        viewModel.initFolder(folderName, readMediaPermission(context).granted)
    }

    var favoriteTargetItem by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showFavoritePicker by remember { mutableStateOf(false) }

    val deleteConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.initFolder(folderName, readMediaPermission(context).granted)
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
    val needsSubtitleFolderGrant = folderName != null && !subtitleCoverage.isCovered
    val requestSubtitleGrant = {
        subtitleFolderLauncher.launch(subtitleCoverage.initialDocumentUri)
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = if (uiState.isSearching) GyroTopBarMode.Solid else GyroTopBarMode.Immersive,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            FolderDetailTopBar(
                isSearching = uiState.isSearching,
                searchQuery = uiState.searchQuery,
                onSearchQueryChange = { viewModel.onSearchQueryChange(it) },
                onToggleSearch = { viewModel.toggleSearch(it) },
                displayTitle = displayTitle,
                totalCount = totalCount,
                onBack = onBack,
                showSubtitleGrantAction = needsSubtitleFolderGrant,
                onRequestSubtitleGrant = requestSubtitleGrant,
            )
        },
    ) {
        val topClearance = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() +
            GyroFloatingPageScaffoldDefaults.TopBarHeight
        val bottomClearance = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp

        when (val feed = uiState.mediaFeed) {
            is MediaFeedState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = topClearance),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = GyroColors.Primary,
                        modifier = Modifier.size(36.dp),
                    )
                }
            }
            is MediaFeedState.Ready -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        top = topClearance + 4.dp,
                        bottom = bottomClearance,
                    ),
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                ) {
                    item(key = "folder_detail_toolbar") {
                        FolderDetailToolbar(
                            isSearching = uiState.isSearching,
                            videoCount = feed.filteredVideos.size,
                            sortOrder = uiState.sortOrder,
                            onSetSortOrder = { viewModel.setSortOrder(it) },
                        )
                    }

                    if (needsSubtitleFolderGrant && !dismissSubtitleBanner && !uiState.isSearching) {
                        item(key = "subtitle_auto_match_banner") {
                            SubtitleAutoMatchBanner(
                                onAuthorizeClick = requestSubtitleGrant,
                                onDismiss = { dismissSubtitleBanner = true },
                            )
                        }
                    }

                    if (feed.filteredVideos.isEmpty()) {
                        item(key = "folder_empty") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = if (uiState.isSearching) GyroIcons.Search else GyroIcons.Movie,
                                        contentDescription = null,
                                        tint = GyroColors.TextSecondary.copy(alpha = 0.45f),
                                        modifier = Modifier.size(48.dp),
                                    )
                                    Text(
                                        text = stringResource(
                                            if (uiState.isSearching) R.string.home_empty_search_title
                                            else R.string.home_empty_videos_title
                                        ),
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = GyroColors.TextSecondary,
                                    )
                                }
                            }
                        }
                    } else {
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
                                showDivider = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SubtitleAutoMatchBanner(
    onAuthorizeClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GyroCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        onClick = onAuthorizeClick,
        shape = GyroShapes.Group,
        containerColor = GyroColors.SurfaceVariant,
        contentPadding = PaddingValues(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = GyroIcons.SubtitlesOutline,
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.subtitle_auto_match_grant_title),
                    style = GyroTypography.RowTitle,
                    color = GyroColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.subtitle_auto_match_grant_desc),
                    style = GyroTypography.Caption,
                    color = GyroColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = onAuthorizeClick,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(30.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GyroColors.Primary,
                    contentColor = GyroColors.OnPrimary,
                ),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.subtitle_auto_match_grant_action),
                    style = GyroTypography.Badge,
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = GyroIcons.Close,
                    contentDescription = stringResource(R.string.action_close),
                    tint = GyroColors.TextSecondary.copy(alpha = 0.6f),
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@Composable
private fun FolderDetailToolbar(
    isSearching: Boolean,
    videoCount: Int,
    sortOrder: VideoSortOrder,
    onSetSortOrder: (VideoSortOrder) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showSortMenu by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = pluralStringResource(R.plurals.home_video_count, videoCount, videoCount),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = GyroColors.TextSecondary,
        )

        Box {
            TextButton(
                onClick = { showSortMenu = true },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Icon(
                    imageVector = GyroIcons.Sort,
                    contentDescription = stringResource(R.string.action_sort),
                    tint = GyroColors.TextSecondary,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(sortShortLabelRes(sortOrder)),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = GyroColors.TextSecondary,
                )
            }
            DropdownMenu(
                expanded = showSortMenu,
                onDismissRequest = { showSortMenu = false },
            ) {
                VideoSortOrder.entries.forEach { order ->
                    DropdownMenuItem(
                        text = { Text(stringResource(sortOptionLabelRes(order))) },
                        trailingIcon = {
                            if (sortOrder == order) {
                                Icon(
                                    GyroIcons.Check,
                                    contentDescription = null,
                                    tint = GyroColors.Primary,
                                )
                            }
                        },
                        onClick = {
                            onSetSortOrder(order)
                            showSortMenu = false
                        },
                    )
                }
            }
        }
    }
}
