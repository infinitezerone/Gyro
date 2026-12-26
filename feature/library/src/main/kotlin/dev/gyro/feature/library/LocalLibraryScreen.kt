package dev.gyro.feature.library

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroButtonStyle
import dev.gyro.core.designsystem.component.control.rememberViewModeMotionSpecs
import dev.gyro.core.designsystem.component.control.viewModeSharedContentTransform
import dev.gyro.core.designsystem.component.chrome.GyroEmptyState
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenuViewOption
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenuViewToggleRow
import dev.gyro.core.designsystem.component.chrome.GyroLargePageHeader
import dev.gyro.core.designsystem.component.chrome.GyroLoadingState
import dev.gyro.core.designsystem.component.chrome.GyroSortFieldOption
import dev.gyro.core.designsystem.component.chrome.GyroSortMenu
import dev.gyro.core.designsystem.component.chrome.GyroSortPill
import dev.gyro.core.designsystem.component.media.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.media.MediaActionItem
import dev.gyro.core.designsystem.component.media.MediaFolderRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.model.FolderId
import dev.gyro.core.ui.FolderGridCard
import dev.gyro.core.ui.FolderViewMode
import dev.gyro.core.ui.LocalFolderGridItem

/** 长按文件夹弹出的动作目标：身份用于写入设置，名字只用于展示。 */
private data class FolderActionTarget(
    val folderId: FolderId,
    val displayName: String,
    val subtitle: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalLibraryScreen(
    uiState: LocalLibraryUiState,
    onOpenFolder: (FolderId) -> Unit,
    onOpenAllVideos: () -> Unit,
    onRequestPermission: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    onAddCustomFolder: () -> Unit = {},
    onOpenFolderManagement: () -> Unit = {},
    onSelectPartialVideos: () -> Unit = onRequestPermission,
    onOpenAppSettings: () -> Unit = onRequestPermission,
    onHideFolder: (folderId: FolderId, displayName: String) -> Unit = { _, _ -> },
    onSelectViewMode: (FolderViewMode) -> Unit = {},
    onSelectSortOrder: (FolderSortOrder) -> Unit = {},
    onRefresh: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    isPermissionPermanentlyDenied: Boolean = false,
    gridState: LazyGridState = rememberLazyGridState(),
    listState: LazyGridState = rememberLazyGridState(),
    collapseProgressProvider: () -> Float = { 0f },
) {
    val folderViewMode = uiState.localFolderViewMode
    val folderSortOrder = uiState.localFolderSortOrder
    var folderActionTarget by remember { mutableStateOf<FolderActionTarget?>(null) }

    folderActionTarget?.let { target ->
        MediaActionBottomSheet(
            title = target.displayName,
            subtitle = target.subtitle,
            actions = listOf(
                MediaActionItem(
                    label = stringResource(R.string.folder_action_hide),
                    icon = GyroIcons.VisibilityOff,
                    onClick = {
                        folderActionTarget = null
                        onHideFolder(target.folderId, target.displayName)
                    },
                ),
            ),
            onDismiss = { folderActionTarget = null },
        )
    }

    val readyFeed = uiState.mediaFeed as? MediaFeedState.Ready
    val hasLocalAccess = uiState.hasPermission || uiState.hasCustomFolders

    val baseFolderSummaries = remember(readyFeed) {
        val summaries = readyFeed?.folderSummaries.orEmpty()
        val needsFallbackPreview = summaries.any { it.previewUriString.isNullOrBlank() }
        val previewMap = if (needsFallbackPreview) {
            buildMap {
                readyFeed?.rawVideos?.forEach { video ->
                    val id = video.typedFolderId
                    if (!containsKey(id)) put(id, video.uriString)
                }
            }
        } else {
            emptyMap()
        }
        summaries.map {
            LocalFolderSummary(
                folderId = it.folderId,
                folderName = it.folderName,
                videoCount = it.videoCount,
                totalSizeBytes = it.totalSizeBytes,
                latestModified = it.latestModified,
                previewUriString = it.previewUriString ?: previewMap[it.folderId],
            )
        }
    }

    val folderSummaries = remember(baseFolderSummaries, folderSortOrder) {
        sortLocalFolderSummaries(baseFolderSummaries, folderSortOrder).withFolderPathHints()
    }

    val allVideosTitle = stringResource(R.string.home_all_videos)
    val unknownFolderTitle = stringResource(R.string.home_folder_unknown)
    val allVideosSubtitle = readyFeed?.let {
        pluralStringResource(R.plurals.home_video_count, it.totalCount, it.totalCount)
    }.orEmpty()
    val allVideosPreview = readyFeed?.rawVideos?.firstOrNull()?.uriString

    val resources = LocalResources.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val offlineSummary = uiState.offlineDownloads
    val offlineTitle = stringResource(R.string.downloads_title)
    val offlineSubtitle = remember(offlineSummary, resources, context) {
        when {
            offlineSummary.activeCount > 0 && offlineSummary.completedCount > 0 ->
                resources.getString(
                    R.string.downloads_home_active_and_done_fmt,
                    offlineSummary.activeCount,
                    offlineSummary.completedCount,
                )
            offlineSummary.activeCount > 0 ->
                resources.getString(R.string.downloads_home_active_fmt, offlineSummary.activeCount)
            offlineSummary.completedCount > 0 -> {
                val countLabel = resources.getQuantityString(
                    R.plurals.home_video_count,
                    offlineSummary.completedCount,
                    offlineSummary.completedCount,
                )
                if (offlineSummary.totalBytes > 0L) {
                    "$countLabel · ${android.text.format.Formatter.formatShortFileSize(context, offlineSummary.totalBytes)}"
                } else {
                    countLabel
                }
            }
            else -> ""
        }
    }
    val offlinePreviewUri = remember(offlineSummary.previewLocalPath) {
        offlineSummary.previewLocalPath?.let { path ->
            android.net.Uri.fromFile(java.io.File(path)).toString()
        }
    }
    val gridItems = remember(
        readyFeed,
        folderSummaries,
        allVideosTitle,
        allVideosSubtitle,
        unknownFolderTitle,
        offlineSummary,
        offlineTitle,
        offlineSubtitle,
        offlinePreviewUri,
        resources,
    ) {
        if (readyFeed == null || readyFeed.rawVideos.isEmpty()) {
            emptyList()
        } else {
            buildList {
                add(
                    LocalFolderGridItem(
                        id = "all_videos",
                        name = allVideosTitle,
                        subtitle = allVideosSubtitle,
                        previewUriString = allVideosPreview,
                        countBadge = readyFeed.totalCount,
                        onClick = onOpenAllVideos,
                        folderId = null,
                    )
                )
                if (offlineSummary.hasAny) {
                    add(
                        LocalFolderGridItem(
                            id = "offline_downloads",
                            name = offlineTitle,
                            subtitle = offlineSubtitle,
                            previewUriString = offlinePreviewUri,
                            countBadge = offlineSummary.completedCount + offlineSummary.activeCount,
                            onClick = onOpenDownloads,
                            folderId = null,
                        )
                    )
                }
                folderSummaries.forEach { folder ->
                    val videoCountText = resources.getQuantityString(
                        R.plurals.home_video_count,
                        folder.videoCount,
                        folder.videoCount,
                    )
                    add(
                        LocalFolderGridItem(
                            id = "folder:${folder.folderId.value}",
                            name = folder.cardTitle(unknownFolderTitle),
                            subtitle = videoCountText,
                            previewUriString = folder.previewUriString,
                            countBadge = folder.videoCount,
                            folderId = folder.folderId,
                            onClick = { onOpenFolder(folder.folderId) },
                        )
                    )
                }
            }
        }
    }

    val layoutDirection = LocalLayoutDirection.current

    val pullToRefreshState = rememberPullToRefreshState()
    var pullRefreshing by remember { mutableStateOf(false) }
    var sawSyncDuringPull by remember { mutableStateOf(false) }

    LaunchedEffect(pullRefreshing, uiState.isRefreshing) {
        if (!pullRefreshing) {
            sawSyncDuringPull = false
        } else if (uiState.isRefreshing) {
            sawSyncDuringPull = true
        } else if (sawSyncDuringPull) {
            pullRefreshing = false
        } else {
            kotlinx.coroutines.delay(250)
            if (!uiState.isRefreshing) {
                pullRefreshing = false
            }
        }
    }

    PullToRefreshBox(
        isRefreshing = pullRefreshing,
        onRefresh = {
            if (hasLocalAccess) {
                pullRefreshing = true
                onRefresh()
            }
        },
        state = pullToRefreshState,
        modifier = modifier.fillMaxSize(),
        indicator = {
            if (hasLocalAccess) {
                PullToRefreshDefaults.Indicator(
                    state = pullToRefreshState,
                    isRefreshing = pullRefreshing,
                    containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else GyroColors.Surface,
                    color = GyroColors.Primary,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = contentPadding.calculateTopPadding()),
                )
            }
        },
    ) {
        val viewModeMotion = rememberViewModeMotionSpecs()

        @OptIn(ExperimentalSharedTransitionApi::class)
        SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = folderViewMode,
                transitionSpec = { viewModeSharedContentTransform() },
                label = "home_local_view_mode",
            ) { targetMode ->
                val targetIsGrid = hasLocalAccess &&
                    readyFeed != null &&
                    readyFeed.totalCount > 0 &&
                    targetMode == FolderViewMode.GRID
                val targetPadding = if (targetIsGrid) {
                    PaddingValues(
                        start = contentPadding.calculateStartPadding(layoutDirection) + 16.dp,
                        top = contentPadding.calculateTopPadding(),
                        end = contentPadding.calculateEndPadding(layoutDirection) + 16.dp,
                        bottom = contentPadding.calculateBottomPadding(),
                    )
                } else {
                    contentPadding
                }
                val headerInsetModifier = if (targetIsGrid) Modifier else Modifier.padding(horizontal = 16.dp)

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
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                ) {
                    item(
                        key = "local_large_title",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        GyroLargePageHeader(
                            title = stringResource(R.string.home_tab_local),
                            collapseProgressProvider = collapseProgressProvider,
                            horizontalPadding = 0.dp,
                            modifier = headerInsetModifier.sharedElement(
                                sharedContentState = rememberSharedContentState(key = "local_header"),
                                animatedVisibilityScope = this@AnimatedContent,
                            ),
                        )
                    }
                    item(
                        key = "local_toolbar",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        if (hasLocalAccess && folderSummaries.isNotEmpty()) {
                            LocalToolbar(
                                folderCount = folderSummaries.size,
                                viewMode = folderViewMode,
                                sortOrder = folderSortOrder,
                                onSelectViewMode = onSelectViewMode,
                                onSelectSortOrder = onSelectSortOrder,
                                horizontalPadding = 0.dp,
                                modifier = headerInsetModifier.sharedElement(
                                    sharedContentState = rememberSharedContentState(key = "local_toolbar"),
                                    animatedVisibilityScope = this@AnimatedContent,
                                ),
                            )
                        }
                    }

                    when {
                        !hasLocalAccess && !uiState.isLocalAccessResolved -> {
                            item(
                                key = "local_loading",
                                span = { GridItemSpan(maxLineSpan) },
                            ) {
                                GyroLoadingState(
                                    message = stringResource(R.string.home_local_rescanning),
                                )
                            }
                        }
                        !hasLocalAccess -> {
                            if (offlineSummary.hasAny) {
                                item(
                                    key = "offline_downloads_entry_no_perm",
                                    span = { GridItemSpan(maxLineSpan) },
                                ) {
                                    MediaFolderRow(
                                        name = offlineTitle,
                                        subtitle = offlineSubtitle,
                                        onClick = onOpenDownloads,
                                        showDivider = false,
                                    )
                                }
                            }
                            item(
                                key = "local_permission",
                                span = { GridItemSpan(maxLineSpan) },
                            ) {
                                PermissionRequiredView(
                                    onRequestPermission = onRequestPermission,
                                    isPermanentlyDenied = isPermissionPermanentlyDenied,
                                )
                            }
                        }
                        else -> when (val feed = uiState.mediaFeed) {
                            MediaFeedState.Loading -> {
                                item(
                                    key = "local_loading",
                                    span = { GridItemSpan(maxLineSpan) },
                                ) {
                                    GyroLoadingState(
                                        message = stringResource(R.string.home_local_rescanning),
                                    )
                                }
                            }
                            is MediaFeedState.Ready -> {
                                when {
                                    feed.totalCount == 0 && uiState.isRefreshing -> {
                                        item(
                                            key = "local_loading",
                                            span = { GridItemSpan(maxLineSpan) },
                                        ) {
                                            GyroLoadingState(
                                                message = stringResource(R.string.home_local_rescanning),
                                            )
                                        }
                                    }
                                    feed.totalCount == 0 -> {
                                        if (offlineSummary.hasAny) {
                                            item(
                                                key = "offline_downloads_entry_empty",
                                                span = { GridItemSpan(maxLineSpan) },
                                            ) {
                                                MediaFolderRow(
                                                    name = offlineTitle,
                                                    subtitle = offlineSubtitle,
                                                    onClick = onOpenDownloads,
                                                    showDivider = false,
                                                )
                                            }
                                        }
                                        item(
                                            key = "local_empty",
                                            span = { GridItemSpan(maxLineSpan) },
                                        ) {
                                            EmptyVideosView(
                                                isRefreshing = uiState.isRefreshing,
                                                hasPermission = uiState.hasPermission,
                                                isPartialPermission = uiState.isPartialPermission,
                                                isPermanentlyDenied = isPermissionPermanentlyDenied,
                                                onRefresh = onRefresh,
                                                onRequestPermission = onRequestPermission,
                                                onSelectPartialVideos = onSelectPartialVideos,
                                                onOpenAppSettings = onOpenAppSettings,
                                                onOpenFolderManagement = onOpenFolderManagement,
                                            )
                                        }
                                    }
                                    targetIsGrid -> {
                                        items(
                                            items = gridItems,
                                            key = { it.id },
                                        ) { item ->
                                            val sharedIconModifier = Modifier.sharedBounds(
                                                sharedContentState = rememberSharedContentState(
                                                    key = "local_folder_icon:${item.id}",
                                                ),
                                                animatedVisibilityScope = this@AnimatedContent,
                                                boundsTransform = { _, _ -> viewModeMotion.boundsSpec },
                                                resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(
                                                    contentScale = ContentScale.Fit,
                                                    alignment = Alignment.Center,
                                                ),
                                            )
                                            FolderGridCard(
                                                name = item.name,
                                                subtitle = item.subtitle,
                                                onClick = item.onClick,
                                                onLongClick = item.folderId?.let { folderId ->
                                                    { folderActionTarget = FolderActionTarget(folderId, item.name, item.subtitle) }
                                                },
                                                previewUriString = item.previewUriString,
                                                countBadge = item.countBadge,
                                                iconModifier = sharedIconModifier,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(top = 4.dp, bottom = 10.dp),
                                            )
                                        }
                                    }
                                    else -> {
                                        item(
                                            key = "all_videos",
                                            span = { GridItemSpan(maxLineSpan) },
                                        ) {
                                            val allVideosTitle = stringResource(R.string.home_all_videos)
                                            val allVideosSubtitle = pluralStringResource(
                                                R.plurals.home_video_count,
                                                feed.totalCount,
                                                feed.totalCount,
                                            )
                                            val sharedIconModifier = Modifier.sharedBounds(
                                                sharedContentState = rememberSharedContentState(
                                                    key = "local_folder_icon:all_videos",
                                                ),
                                                animatedVisibilityScope = this@AnimatedContent,
                                                boundsTransform = { _, _ -> viewModeMotion.boundsSpec },
                                                resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(
                                                    contentScale = ContentScale.Fit,
                                                    alignment = Alignment.Center,
                                                ),
                                            )
                                            MediaFolderRow(
                                                name = allVideosTitle,
                                                subtitle = allVideosSubtitle,
                                                onClick = onOpenAllVideos,
                                                showDivider = false,
                                                showChevron = false,
                                                iconModifier = sharedIconModifier,
                                            )
                                        }
                                        if (offlineSummary.hasAny) {
                                            item(
                                                key = "offline_downloads",
                                                span = { GridItemSpan(maxLineSpan) },
                                            ) {
                                                val sharedIconModifier = Modifier.sharedBounds(
                                                    sharedContentState = rememberSharedContentState(
                                                        key = "local_folder_icon:offline_downloads",
                                                    ),
                                                    animatedVisibilityScope = this@AnimatedContent,
                                                    boundsTransform = { _, _ -> viewModeMotion.boundsSpec },
                                                    resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(
                                                        contentScale = ContentScale.Fit,
                                                        alignment = Alignment.Center,
                                                    ),
                                                )
                                                MediaFolderRow(
                                                    name = offlineTitle,
                                                    subtitle = offlineSubtitle,
                                                    onClick = onOpenDownloads,
                                                    showDivider = false,
                                                    iconModifier = sharedIconModifier,
                                                )
                                            }
                                        }
                                        itemsIndexed(
                                            items = folderSummaries,
                                            // 同名文件夹必须有各自的 key，否则列表复用会串行甚至崩溃。
                                            key = { _, folder -> "folder:${folder.folderId.value}" },
                                            span = { _, _ -> GridItemSpan(maxLineSpan) },
                                        ) { _, folder ->
                                            val folderTitle = folder.cardTitle(stringResource(R.string.home_folder_unknown))
                                            val videoCountText = pluralStringResource(
                                                R.plurals.home_video_count,
                                                folder.videoCount,
                                                folder.videoCount,
                                            )
                                            val sharedIconModifier = Modifier.sharedBounds(
                                                sharedContentState = rememberSharedContentState(
                                                    key = "local_folder_icon:folder:${folder.folderId.value}",
                                                ),
                                                animatedVisibilityScope = this@AnimatedContent,
                                                boundsTransform = { _, _ -> viewModeMotion.boundsSpec },
                                                resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(
                                                    contentScale = ContentScale.Fit,
                                                    alignment = Alignment.Center,
                                                ),
                                            )
                                            MediaFolderRow(
                                                name = folderTitle,
                                                subtitle = videoCountText,
                                                onClick = { onOpenFolder(folder.folderId) },
                                                onLongClick = {
                                                    folderActionTarget = FolderActionTarget(folder.folderId, folderTitle, videoCountText)
                                                },
                                                showDivider = false,
                                                showChevron = false,
                                                iconModifier = sharedIconModifier,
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
    }
}

@Composable
private fun LocalToolbar(
    folderCount: Int,
    viewMode: FolderViewMode,
    sortOrder: FolderSortOrder,
    onSelectViewMode: (FolderViewMode) -> Unit,
    onSelectSortOrder: (FolderSortOrder) -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 16.dp,
) {
    var showSortMenu by remember { mutableStateOf(false) }
    val viewOptions = listOf(
        GyroFloatingMenuViewOption(
            value = FolderViewMode.GRID,
            label = stringResource(R.string.view_mode_grid),
            icon = GyroIcons.GridView,
        ),
        GyroFloatingMenuViewOption(
            value = FolderViewMode.LIST,
            label = stringResource(R.string.view_mode_list),
            icon = GyroIcons.ViewList,
        ),
    )
    val sortOptions = listOf(
        GyroSortFieldOption(FolderSortField.NAME, stringResource(R.string.sort_field_name)),
        GyroSortFieldOption(FolderSortField.LATEST_MODIFIED, stringResource(R.string.sort_field_modified)),
        GyroSortFieldOption(FolderSortField.VIDEO_COUNT, stringResource(R.string.sort_field_count)),
        GyroSortFieldOption(FolderSortField.TOTAL_SIZE, stringResource(R.string.sort_field_size)),
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = horizontalPadding, end = horizontalPadding, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.home_folder_count_fmt, folderCount),
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            color = GyroColors.TextSecondary,
        )

        Box {
            GyroSortPill(onClick = { showSortMenu = true })
            GyroSortMenu(
                expanded = showSortMenu,
                options = sortOptions,
                currentField = sortOrder.field,
                isAscending = sortOrder.isAscending,
                onSelectField = { field -> onSelectSortOrder(field.defaultOrder()) },
                onToggleDirection = { onSelectSortOrder(sortOrder.toggleDirection()) },
                onDismissRequest = { showSortMenu = false },
                header = {
                    GyroFloatingMenuViewToggleRow(
                        options = viewOptions,
                        selectedValue = viewMode,
                        onSelect = { mode ->
                            onSelectViewMode(mode)
                            showSortMenu = false
                        },
                    )
                },
            )
        }
    }
}

@Composable
private fun PermissionRequiredView(
    onRequestPermission: () -> Unit,
    modifier: Modifier = Modifier,
    isPermanentlyDenied: Boolean = false,
) {
    GyroEmptyState(
        icon = GyroIcons.FolderOpen,
        title = stringResource(R.string.home_permission_title),
        description = stringResource(
            if (isPermanentlyDenied) {
                R.string.home_permission_denied_note
            } else {
                R.string.home_permission_desc
            }
        ),
        iconTint = GyroColors.PrimaryLight,
        iconContainerColor = GyroColors.Primary.copy(alpha = 0.12f),
        modifier = modifier,
        actions = {
            GyroButton(
                text = stringResource(
                    if (isPermanentlyDenied) {
                        R.string.action_open_app_settings
                    } else {
                        R.string.action_grant_permission
                    }
                ),
                onClick = onRequestPermission,
                icon = GyroIcons.VideoLibrary,
                height = 48.dp,
            )
        },
    )
}

@Composable
private fun EmptyVideosView(
    modifier: Modifier = Modifier,
    isRefreshing: Boolean = false,
    hasPermission: Boolean = true,
    isPartialPermission: Boolean = false,
    isPermanentlyDenied: Boolean = false,
    onRefresh: () -> Unit = {},
    onRequestPermission: () -> Unit = {},
    onSelectPartialVideos: () -> Unit = {},
    onOpenAppSettings: () -> Unit = {},
    onOpenFolderManagement: () -> Unit = {},
) {
    GyroEmptyState(
        icon = when {
            !hasPermission -> GyroIcons.FolderOpen
            isPartialPermission -> GyroIcons.VideoLibrary
            else -> GyroIcons.Movie
        },
        title = stringResource(
            when {
                !hasPermission -> R.string.home_empty_videos_title
                isPartialPermission -> R.string.home_partial_empty_title
                else -> R.string.home_empty_videos_title
            }
        ),
        description = stringResource(
            when {
                !hasPermission && isPermanentlyDenied -> R.string.home_permission_denied_note
                !hasPermission -> R.string.home_permission_desc
                isPartialPermission -> R.string.home_partial_empty_desc
                else -> R.string.home_empty_videos_desc
            }
        ),
        iconTint = GyroColors.PrimaryLight,
        iconContainerColor = GyroColors.Primary.copy(alpha = 0.12f),
        modifier = modifier,
        actions = {
            when {
                !hasPermission -> {
                    GyroButton(
                        text = stringResource(
                            if (isPermanentlyDenied) {
                                R.string.action_open_app_settings
                            } else {
                                R.string.action_grant_permission
                            }
                        ),
                        onClick = onRequestPermission,
                        icon = GyroIcons.VideoLibrary,
                        height = 48.dp,
                    )
                }
                isPartialPermission -> {
                    GyroButton(
                        text = stringResource(R.string.home_partial_select_action),
                        onClick = onSelectPartialVideos,
                        icon = GyroIcons.VideoLibrary,
                        height = 48.dp,
                    )
                }
                else -> {
                    GyroButton(
                        text = stringResource(
                            if (isRefreshing) R.string.home_local_rescanning else R.string.home_local_rescan
                        ),
                        onClick = onRefresh,
                        icon = if (isRefreshing) null else GyroIcons.Refresh,
                        enabled = !isRefreshing,
                        height = 48.dp,
                    )
                }
            }
        },
        secondaryContent = {
            if (isPartialPermission) {
                TextButton(onClick = onOpenAppSettings) {
                    Text(
                        text = stringResource(R.string.permission_partial_open_settings),
                        style = GyroTypography.Subtitle,
                        color = GyroColors.PrimaryLight,
                    )
                }
            } else {
                TextButton(onClick = onOpenFolderManagement) {
                    Icon(
                        imageVector = GyroIcons.FolderOpen,
                        contentDescription = null,
                        tint = GyroColors.PrimaryLight,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.cd_manage_authorized_folders),
                        style = GyroTypography.Subtitle,
                        color = GyroColors.PrimaryLight,
                    )
                }
            }
        },
    )
}
