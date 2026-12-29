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
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.LocalM3uFile
import dev.gyro.core.model.localM3uFolderId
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
    localM3uFiles: List<LocalM3uFile> = emptyList(),
    onOpenLocalM3u: (folderId: String, title: String) -> Unit = { _, _ -> },
    onPlayLocalM3u: (LocalM3uFile) -> Unit = {},
    onImportLocalM3u: (LocalM3uFile) -> Unit = {},
    onDeleteLocalM3u: (LocalM3uFile) -> Unit = {},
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
    var m3uActionTarget by remember { mutableStateOf<LocalM3uFile?>(null) }
    var m3uDeleteTarget by remember { mutableStateOf<LocalM3uFile?>(null) }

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

    m3uActionTarget?.let { file ->
        MediaActionBottomSheet(
            title = file.title,
            subtitle = "${file.folderName} · ${file.displayName}",
            actions = listOf(
                MediaActionItem(
                    label = stringResource(R.string.action_play),
                    icon = GyroIcons.Play,
                    onClick = {
                        m3uActionTarget = null
                        onPlayLocalM3u(file)
                    },
                ),
                MediaActionItem(
                    label = stringResource(R.string.playlist_save_to_collection),
                    icon = GyroIcons.Add,
                    onClick = {
                        m3uActionTarget = null
                        onImportLocalM3u(file)
                    },
                ),
                MediaActionItem(
                    label = stringResource(R.string.playlist_local_m3u_delete_action),
                    icon = GyroIcons.Delete,
                    onClick = {
                        m3uActionTarget = null
                        m3uDeleteTarget = file
                    },
                    isDestructive = true,
                ),
            ),
            onDismiss = { m3uActionTarget = null },
        )
    }

    m3uDeleteTarget?.let { file ->
        GyroConfirmDialog(
            title = stringResource(R.string.playlist_local_m3u_delete_title),
            message = stringResource(R.string.playlist_local_m3u_delete_confirm_fmt, file.displayName),
            confirmText = stringResource(R.string.action_confirm),
            onConfirm = {
                m3uDeleteTarget = null
                onDeleteLocalM3u(file)
            },
            onDismiss = { m3uDeleteTarget = null },
            isDestructive = true,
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
    val offlineSummary = uiState.offlineDownloads
    val offlineTitle = stringResource(R.string.downloads_title)
    val offlineSubtitle = remember(offlineSummary, resources) {
        when {
            offlineSummary.activeCount > 0 && offlineSummary.completedCount > 0 ->
                resources.getString(
                    R.string.downloads_home_active_and_done_fmt,
                    offlineSummary.activeCount,
                    offlineSummary.completedCount,
                )
            offlineSummary.activeCount > 0 ->
                resources.getString(R.string.downloads_home_active_fmt, offlineSummary.activeCount)
            offlineSummary.completedCount > 0 ->
                resources.getQuantityString(
                    R.plurals.home_video_count,
                    offlineSummary.completedCount,
                    offlineSummary.completedCount,
                )
            else -> ""
        }
    }
    val offlinePreviewUri = remember(offlineSummary.previewLocalPath) {
        offlineSummary.previewLocalPath?.let { path ->
            android.net.Uri.fromFile(java.io.File(path)).toString()
        }
    }
    val hasMediaVideos = readyFeed != null && readyFeed.totalCount > 0
    val localM3uById = remember(localM3uFiles) {
        localM3uFiles.associateBy { localM3uFolderId(it.uriString) }
    }
    val folderEntries = remember(
        readyFeed,
        hasMediaVideos,
        folderSummaries,
        allVideosTitle,
        allVideosSubtitle,
        unknownFolderTitle,
        offlineSummary,
        offlineTitle,
        offlineSubtitle,
        offlinePreviewUri,
        localM3uFiles,
        resources,
    ) {
        buildList {
            if (hasMediaVideos) {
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
            }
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
            if (hasMediaVideos) {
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
            localM3uFiles.forEach { file ->
                val itemCountText = resources.getString(R.string.playlist_item_count_fmt, file.itemCount)
                val folderKey = localM3uFolderId(file.uriString)
                add(
                    LocalFolderGridItem(
                        id = folderKey,
                        name = file.title,
                        subtitle = "$itemCountText · M3U",
                        previewUriString = null,
                        countBadge = file.itemCount,
                        folderId = null,
                        onClick = { onOpenLocalM3u(folderKey, file.title) },
                    )
                )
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
                val targetIsGrid = folderEntries.isNotEmpty() &&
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
                    val isFeedLoading = (!hasLocalAccess && !uiState.isLocalAccessResolved) ||
                        (hasLocalAccess && (uiState.mediaFeed is MediaFeedState.Loading || (!hasMediaVideos && uiState.isRefreshing)))
                    val showNoPermBanner = folderEntries.isNotEmpty() &&
                        !uiState.hasPermission &&
                        !hasMediaVideos
                    val showPartialBanner = folderEntries.isNotEmpty() &&
                        uiState.isPartialPermission

                    if (showNoPermBanner) {
                        item(
                            key = "local_access_banner",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            LocalAccessBanner(
                                icon = GyroIcons.FolderOpen,
                                text = stringResource(R.string.home_no_perm_banner_title),
                                primaryActionText = stringResource(
                                    if (isPermissionPermanentlyDenied) {
                                        R.string.action_open_app_settings
                                    } else {
                                        R.string.action_grant_permission
                                    }
                                ),
                                onPrimaryAction = onRequestPermission,
                                secondaryActionText = stringResource(R.string.cd_manage_authorized_folders),
                                onSecondaryAction = onOpenFolderManagement,
                                modifier = headerInsetModifier.padding(top = 2.dp, bottom = 8.dp),
                            )
                        }
                    } else if (showPartialBanner) {
                        item(
                            key = "local_access_banner",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            LocalAccessBanner(
                                icon = GyroIcons.VideoLibrary,
                                text = stringResource(R.string.home_partial_banner_title),
                                primaryActionText = stringResource(R.string.home_partial_banner_action),
                                onPrimaryAction = onSelectPartialVideos,
                                modifier = headerInsetModifier.padding(top = 2.dp, bottom = 8.dp),
                            )
                        }
                    }

                    if (folderEntries.isNotEmpty()) {
                        item(
                            key = "local_toolbar",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            val toolbarFolderCount = (folderSummaries.size + localM3uFiles.size).takeIf { it > 0 }
                                ?: if (offlineSummary.hasAny) 1 else 0
                            LocalToolbar(
                                folderCount = toolbarFolderCount,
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
                        items(
                            items = folderEntries,
                            key = { it.id },
                            span = if (targetIsGrid) null else { _ -> GridItemSpan(maxLineSpan) },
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
                            val localM3uFile = localM3uById[item.id]
                            val folderId = item.folderId
                            val onLongClick: (() -> Unit)? = when {
                                localM3uFile != null -> {
                                    { m3uActionTarget = localM3uFile }
                                }
                                folderId != null -> {
                                    { folderActionTarget = FolderActionTarget(folderId, item.name, item.subtitle) }
                                }
                                else -> null
                            }
                            if (targetIsGrid) {
                                FolderGridCard(
                                    name = item.name,
                                    subtitle = item.subtitle,
                                    onClick = item.onClick,
                                    onLongClick = onLongClick,
                                    previewUriString = item.previewUriString,
                                    countBadge = item.countBadge,
                                    iconModifier = sharedIconModifier,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp, bottom = 10.dp),
                                )
                            } else {
                                MediaFolderRow(
                                    name = item.name,
                                    subtitle = item.subtitle,
                                    onClick = item.onClick,
                                    onLongClick = onLongClick,
                                    showDivider = false,
                                    showChevron = false,
                                    iconModifier = sharedIconModifier,
                                )
                            }
                        }
                    } else if (isFeedLoading) {
                        item(
                            key = "local_loading",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            GyroLoadingState(
                                message = stringResource(R.string.home_local_rescanning),
                            )
                        }
                    } else if (!hasLocalAccess) {
                        item(
                            key = "local_permission",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            PermissionRequiredView(
                                onRequestPermission = onRequestPermission,
                                onOpenFolderManagement = onOpenFolderManagement,
                                isPermanentlyDenied = isPermissionPermanentlyDenied,
                            )
                        }
                    } else {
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
private fun LocalAccessBanner(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    primaryActionText: String,
    onPrimaryAction: () -> Unit,
    modifier: Modifier = Modifier,
    secondaryActionText: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = GyroColors.PanelCard,
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = text,
                style = GyroTypography.Subtitle,
                color = GyroColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (secondaryActionText != null && onSecondaryAction != null) {
                TextButton(
                    onClick = onSecondaryAction,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = secondaryActionText,
                        style = GyroTypography.Subtitle,
                        color = GyroColors.TextSecondary,
                    )
                }
            }
            TextButton(
                onClick = onPrimaryAction,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = primaryActionText,
                    style = GyroTypography.Subtitle,
                    fontWeight = FontWeight.Medium,
                    color = GyroColors.PrimaryLight,
                )
            }
        }
    }
}

@Composable
private fun PermissionRequiredView(
    onRequestPermission: () -> Unit,
    onOpenFolderManagement: () -> Unit,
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
        secondaryContent = {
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
