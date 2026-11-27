package dev.gyro.feature.home

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.DefaultMediaFolderIcon
import dev.gyro.core.designsystem.component.FolderLaunchOrigin
import dev.gyro.core.designsystem.component.GyroCircleActionButton
import dev.gyro.core.designsystem.component.LocalLaunchingFolderKey
import dev.gyro.core.designsystem.component.LocalOnFolderLaunchOrigin
import dev.gyro.core.designsystem.component.MediaFolderRow
import dev.gyro.core.designsystem.component.rememberLaunchOriginHolder
import dev.gyro.core.designsystem.component.trackGloballyBounds
import dev.gyro.core.designsystem.component.trackLaunchOrigin
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.feature.home.component.FolderCardFrontFlap
import dev.gyro.feature.home.component.FolderGridCard
import dev.gyro.feature.home.component.FolderSortOrder
import dev.gyro.feature.home.component.FolderViewMode
import dev.gyro.feature.home.component.LocalFolderGridItem
import dev.gyro.feature.home.component.LocalFolderSummary
import dev.gyro.feature.home.component.sortLocalFolderSummaries

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeLocalTab(
    uiState: HomeUiState,
    onOpenFolder: (String) -> Unit,
    onOpenAllVideos: () -> Unit,
    onRequestPermission: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    onAddCustomFolder: () -> Unit = {},
    onOpenFolderManagement: () -> Unit = {},
    onRefresh: () -> Unit = {},
    isPermissionPermanentlyDenied: Boolean = false,
) {
    var folderViewMode by rememberSaveable { mutableStateOf(FolderViewMode.GRID) }
    var folderSortOrder by rememberSaveable { mutableStateOf(FolderSortOrder.NAME_ASC) }

    val readyFeed = uiState.mediaFeed as? MediaFeedState.Ready
    val hasLocalAccess = uiState.hasPermission || uiState.hasCustomFolders

    val baseFolderSummaries = remember(readyFeed) {
        val summaries = readyFeed?.folderSummaries.orEmpty()
        val needsFallbackPreview = summaries.any { it.previewUriString.isNullOrBlank() }
        val previewMap = if (needsFallbackPreview) {
            buildMap {
                readyFeed?.rawVideos?.forEach { video ->
                    if (!containsKey(video.folderName)) {
                        put(video.folderName, video.uriString)
                    }
                }
            }
        } else {
            emptyMap()
        }
        summaries.map {
            LocalFolderSummary(
                folderName = it.folderName,
                videoCount = it.videoCount,
                totalSizeBytes = it.totalSizeBytes,
                latestModified = it.latestModified,
                previewUriString = it.previewUriString ?: previewMap[it.folderName],
            )
        }
    }

    val folderSummaries = remember(baseFolderSummaries, folderSortOrder) {
        sortLocalFolderSummaries(baseFolderSummaries, folderSortOrder)
    }

    val configuration = LocalConfiguration.current
    val reportLaunchOrigin = LocalOnFolderLaunchOrigin.current
    val activeLaunchingKey = LocalLaunchingFolderKey.current
    val columnCount = if (configuration.screenWidthDp >= 600) 3 else 2
    val allVideosTitle = stringResource(R.string.home_all_videos)
    val unknownFolderTitle = stringResource(R.string.home_folder_unknown)
    val allVideosSubtitle = readyFeed?.let {
        pluralStringResource(R.plurals.home_video_count, it.totalCount, it.totalCount)
    }.orEmpty()
    val allVideosPreview = readyFeed?.rawVideos?.firstOrNull()?.uriString

    val context = LocalContext.current
    val gridItems = remember(readyFeed, folderSummaries, allVideosTitle, allVideosSubtitle, unknownFolderTitle, context) {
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
                        folderName = null,
                    )
                )
                folderSummaries.forEach { folder ->
                    val videoCountText = context.resources.getQuantityString(
                        R.plurals.home_video_count,
                        folder.videoCount,
                        folder.videoCount,
                    )
                    add(
                        LocalFolderGridItem(
                            id = "folder:${folder.folderName}",
                            name = folder.folderName.ifBlank { unknownFolderTitle },
                            subtitle = videoCountText,
                            previewUriString = folder.previewUriString,
                            countBadge = folder.videoCount,
                            onClick = { onOpenFolder(folder.folderName) },
                            folderName = folder.folderName,
                        )
                    )
                }
            }
        }
    }

    val chunkedGridRows = remember(gridItems, columnCount) {
        gridItems.chunked(columnCount)
    }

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
            kotlinx.coroutines.delay(650)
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
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            item(key = "local_toolbar") {
                if (folderSummaries.isNotEmpty()) {
                    LocalToolbar(
                        folderCount = folderSummaries.size,
                        viewMode = folderViewMode,
                        sortOrder = folderSortOrder,
                        onToggleViewMode = {
                            folderViewMode = if (folderViewMode == FolderViewMode.GRID) {
                                FolderViewMode.LIST
                            } else {
                                FolderViewMode.GRID
                            }
                        },
                        onSelectSortOrder = { folderSortOrder = it },
                    )
                }
            }

            when {
                !hasLocalAccess -> {
                    item(key = "local_permission") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            PermissionRequiredView(
                                onRequestPermission = onRequestPermission,
                                onAddCustomFolder = onAddCustomFolder,
                                isPermanentlyDenied = isPermissionPermanentlyDenied,
                            )
                        }
                    }
                }
                else -> when (val feed = uiState.mediaFeed) {
                    MediaFeedState.Loading -> {
                        item(key = "local_loading") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator(
                                    color = GyroColors.Primary,
                                    modifier = Modifier.size(32.dp),
                                )
                                Text(
                                    text = stringResource(R.string.home_local_rescanning),
                                    style = GyroTypography.Subtitle,
                                    color = GyroColors.TextSecondary,
                                )
                            }
                        }
                    }
                    is MediaFeedState.Ready -> {
                        when {
                            feed.totalCount == 0 -> {
                                item(key = "local_empty") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 32.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        EmptyVideosView(
                                            isRefreshing = uiState.isRefreshing,
                                            isPartialPermission = uiState.isPartialPermission,
                                            onRefresh = onRefresh,
                                            onRequestPermission = onRequestPermission,
                                            onOpenFolderManagement = onOpenFolderManagement,
                                        )
                                    }
                                }
                            }
                        folderViewMode == FolderViewMode.GRID -> {
                            itemsIndexed(
                                items = chunkedGridRows,
                                key = { _, row -> "grid_row_${row.first().id}" },
                            ) { _, rowItems ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 5.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    rowItems.forEach { item ->
                                        val originHolder = rememberLaunchOriginHolder()
                                        val itemKey = "grid:${item.name}"
                                        val isLaunching = activeLaunchingKey == itemKey
                                        FolderGridCard(
                                            name = item.name,
                                            subtitle = item.subtitle,
                                            onClick = {
                                                reportLaunchOrigin?.invoke(
                                                    FolderLaunchOrigin(
                                                        transformOrigin = originHolder.origin,
                                                        boundsInRoot = originHolder.boundsInRoot,
                                                        coverBoundsInRoot = originHolder.coverBoundsInRoot,
                                                        frontFlapBoundsInRoot = originHolder.frontFlapBoundsInRoot,
                                                        isGrid = true,
                                                        itemKey = itemKey,
                                                        title = item.name,
                                                        subtitle = item.subtitle,
                                                        previewUriString = item.previewUriString,
                                                        previewBitmap = originHolder.previewBitmap,
                                                        countBadge = item.countBadge,
                                                    )
                                                )
                                                item.onClick()
                                            },
                                            previewUriString = item.previewUriString,
                                            countBadge = item.countBadge,
                                            modifier = Modifier.weight(1f),
                                            iconModifier = Modifier.trackLaunchOrigin(originHolder),
                                            coverModifier = Modifier
                                                .alpha(if (isLaunching) 0f else 1f)
                                                .trackGloballyBounds { originHolder.coverBoundsInRoot = it },
                                            frontFlapModifier = Modifier
                                                .alpha(if (isLaunching) 0f else 1f)
                                                .trackGloballyBounds { originHolder.frontFlapBoundsInRoot = it },
                                            onPreviewBitmapReady = { originHolder.previewBitmap = it },
                                        )
                                    }
                                    repeat(columnCount - rowItems.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                        else -> {
                            item(key = "all_videos_entry") {
                                val originHolder = rememberLaunchOriginHolder()
                                val itemKey = "all_videos"
                                val allVideosTitle = stringResource(R.string.home_all_videos)
                                val allVideosSubtitle = pluralStringResource(
                                    R.plurals.home_video_count,
                                    feed.totalCount,
                                    feed.totalCount,
                                )
                                MediaFolderRow(
                                    name = allVideosTitle,
                                    subtitle = allVideosSubtitle,
                                    onClick = {
                                        reportLaunchOrigin?.invoke(
                                            FolderLaunchOrigin(
                                                transformOrigin = originHolder.origin,
                                                boundsInRoot = originHolder.boundsInRoot,
                                                isGrid = false,
                                                itemKey = itemKey,
                                                title = allVideosTitle,
                                                subtitle = allVideosSubtitle,
                                                isAllVideos = true,
                                            )
                                        )
                                        onOpenAllVideos()
                                    },
                                    iconModifier = Modifier
                                        .alpha(if (activeLaunchingKey == itemKey) 0f else 1f)
                                        .trackLaunchOrigin(originHolder),
                                    showDivider = false,
                                    showChevron = false,
                                    leading = {
                                        AllVideosFolderIcon()
                                    },
                                )
                            }
                            itemsIndexed(
                                items = folderSummaries,
                                key = { _, folder -> "folder:${folder.folderName}" },
                            ) { _, folder ->
                                val originHolder = rememberLaunchOriginHolder()
                                val itemKey = "folder:${folder.folderName}"
                                val folderTitle = folder.folderName.ifBlank { stringResource(R.string.home_folder_unknown) }
                                val videoCountText = pluralStringResource(
                                    R.plurals.home_video_count,
                                    folder.videoCount,
                                    folder.videoCount,
                                )
                                MediaFolderRow(
                                    name = folderTitle,
                                    subtitle = videoCountText,
                                    onClick = {
                                        reportLaunchOrigin?.invoke(
                                            FolderLaunchOrigin(
                                                transformOrigin = originHolder.origin,
                                                boundsInRoot = originHolder.boundsInRoot,
                                                isGrid = false,
                                                itemKey = itemKey,
                                                title = folderTitle,
                                                subtitle = videoCountText,
                                            )
                                        )
                                        onOpenFolder(folder.folderName)
                                    },
                                    iconModifier = Modifier
                                        .alpha(if (activeLaunchingKey == itemKey) 0f else 1f)
                                        .trackLaunchOrigin(originHolder),
                                    showDivider = false,
                                    showChevron = false,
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
private fun LocalToolbar(
    folderCount: Int,
    viewMode: FolderViewMode,
    sortOrder: FolderSortOrder,
    onToggleViewMode: () -> Unit,
    onSelectSortOrder: (FolderSortOrder) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showSortMenu by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.home_folder_count_fmt, folderCount),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = GyroColors.TextSecondary,
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            GyroCircleActionButton(
                onClick = onToggleViewMode,
                icon = if (viewMode == FolderViewMode.GRID) GyroIcons.ViewList else GyroIcons.GridView,
                contentDescription = stringResource(
                    if (viewMode == FolderViewMode.GRID) {
                        R.string.action_switch_to_list
                    } else {
                        R.string.action_switch_to_grid
                    }
                ),
                size = 32.dp,
                iconSize = 16.dp,
                containerColor = Color.Transparent,
                contentColor = GyroColors.TextSecondary,
                border = null,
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
                        text = stringResource(folderSortShortLabelRes(sortOrder)),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = GyroColors.TextSecondary,
                    )
                }
                DropdownMenu(
                    expanded = showSortMenu,
                    onDismissRequest = { showSortMenu = false },
                ) {
                    FolderSortOrder.entries.forEach { order ->
                        DropdownMenuItem(
                            text = { Text(stringResource(folderSortOptionLabelRes(order))) },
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
                                onSelectSortOrder(order)
                                showSortMenu = false
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionRequiredView(
    onRequestPermission: () -> Unit,
    onAddCustomFolder: () -> Unit = {},
    isPermanentlyDenied: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(GyroShapes.Card)
                .background(GyroColors.Primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = GyroIcons.FolderOpen,
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(28.dp),
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.home_permission_title),
            style = GyroTypography.SheetTitle,
            color = GyroColors.TextPrimary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(
                if (isPermanentlyDenied) {
                    R.string.home_permission_denied_note
                } else {
                    R.string.home_permission_desc
                }
            ),
            style = GyroTypography.Body,
            color = GyroColors.TextSecondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(22.dp))
        Button(
            onClick = onRequestPermission,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = GyroColors.Primary,
                contentColor = GyroColors.OnPrimary,
            ),
            shape = GyroShapes.Group,
            contentPadding = PaddingValues(horizontal = 20.dp),
        ) {
            Icon(
                imageVector = GyroIcons.VideoLibrary,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(
                    if (isPermanentlyDenied) {
                        R.string.action_open_app_settings
                    } else {
                        R.string.action_grant_permission
                    }
                ),
                style = GyroTypography.RowTitle,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        TextButton(onClick = onAddCustomFolder) {
            Icon(
                imageVector = GyroIcons.CreateNewFolder,
                contentDescription = null,
                tint = GyroColors.TextSecondary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.home_permission_saf_link),
                style = GyroTypography.Subtitle,
                color = GyroColors.TextSecondary,
            )
        }
    }
}

@Composable
private fun EmptyVideosView(
    isRefreshing: Boolean = false,
    isPartialPermission: Boolean = false,
    onRefresh: () -> Unit = {},
    onRequestPermission: () -> Unit = {},
    onOpenFolderManagement: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(GyroShapes.Card)
                .background(GyroColors.Primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = GyroIcons.Movie,
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(28.dp),
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.home_empty_videos_title),
            style = GyroTypography.SheetTitle,
            color = GyroColors.TextPrimary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.home_empty_videos_desc),
            style = GyroTypography.Body,
            color = GyroColors.TextSecondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(20.dp))
        Button(
            onClick = onRefresh,
            enabled = !isRefreshing,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = GyroColors.Primary,
                contentColor = GyroColors.OnPrimary,
            ),
            shape = GyroShapes.Group,
            contentPadding = PaddingValues(horizontal = 20.dp),
        ) {
            if (isRefreshing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = GyroColors.OnPrimary,
                )
            } else {
                Icon(
                    imageVector = GyroIcons.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(
                    if (isRefreshing) R.string.home_local_rescanning else R.string.home_local_rescan
                ),
                style = GyroTypography.RowTitle,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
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
        if (isPartialPermission) {
            TextButton(onClick = onRequestPermission) {
                Text(
                    text = stringResource(R.string.permission_partial_select_more),
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun AllVideosFolderIcon() {
    Icon(
        imageVector = GyroIcons.Movie,
        contentDescription = null,
        tint = GyroColors.Primary,
        modifier = Modifier.size(28.dp),
    )
}

/**
 * Non-interactive mirror of the tapped folder icon used as the following/zooming foreground layer
 * while the carrier card behind it expands into [FolderDetailScreen].
 */
@Composable
fun FolderLaunchGhostCard(
    origin: FolderLaunchOrigin,
    modifier: Modifier = Modifier,
) {
    if (origin.isGrid) {
        FolderCardFrontFlap(
            modifier = modifier,
        )
    } else {
        Box(
            modifier = modifier,
            contentAlignment = Alignment.Center,
        ) {
            if (origin.isAllVideos) {
                AllVideosFolderIcon()
            } else {
                DefaultMediaFolderIcon()
            }
        }
    }
}

@StringRes
private fun folderSortOptionLabelRes(order: FolderSortOrder): Int = when (order) {
    FolderSortOrder.NAME_ASC -> R.string.folder_sort_name_asc
    FolderSortOrder.NAME_DESC -> R.string.folder_sort_name_desc
    FolderSortOrder.LATEST_MODIFIED_DESC -> R.string.folder_sort_latest_desc
    FolderSortOrder.VIDEO_COUNT_DESC -> R.string.folder_sort_count_desc
    FolderSortOrder.TOTAL_SIZE_DESC -> R.string.folder_sort_size_desc
}

@StringRes
private fun folderSortShortLabelRes(order: FolderSortOrder): Int = when (order) {
    FolderSortOrder.NAME_ASC -> R.string.folder_sort_short_name_asc
    FolderSortOrder.NAME_DESC -> R.string.folder_sort_short_name_desc
    FolderSortOrder.LATEST_MODIFIED_DESC -> R.string.folder_sort_short_latest_desc
    FolderSortOrder.VIDEO_COUNT_DESC -> R.string.folder_sort_short_count_desc
    FolderSortOrder.TOTAL_SIZE_DESC -> R.string.folder_sort_short_size_desc
}
