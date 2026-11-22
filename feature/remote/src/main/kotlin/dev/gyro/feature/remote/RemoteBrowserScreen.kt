package dev.gyro.feature.remote

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroCard
import dev.gyro.core.designsystem.component.GyroCircleActionButton
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.MediaFolderRow
import dev.gyro.core.designsystem.component.MediaItemCard
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.VideoMediaItem
import java.util.Locale

/**
 * 远程来源目录浏览页：与首页同一套骨架（[GyroFloatingPageScaffold] + [MediaFolderRow] /
 * [MediaItemCard]），顶栏与首页文件夹详情一致（返回=上一级、当前目录名 + 数量徽标）。
 * 目录行走 [MediaFolderRow]，视频行走 [MediaItemCard]；点视频即以「同目录全部视频」为
 * 播放列表进入播放页。下拉重列当前目录。
 */
@Composable
fun RemoteBrowserScreen(
    sourceId: String,
    onBack: () -> Unit,
    onPlayVideo: (item: VideoMediaItem, currentList: List<VideoMediaItem>) -> Unit,
    modifier: Modifier = Modifier,
    initialPath: String? = null,
    viewModel: RemoteBrowserViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(sourceId) { viewModel.load(sourceId, initialPath) }

    // 目录栈非空时拦截系统返回：先回到上一级目录。
    BackHandler(enabled = state.pathStack.isNotEmpty()) { viewModel.goUp() }

    // 顶栏返回与系统返回一致：目录内先回上一级，到根才退出页面。
    val onHeaderBack: () -> Unit = {
        if (state.pathStack.isNotEmpty()) viewModel.goUp() else onBack()
    }
    val headerTitle = state.source?.let { source ->
        state.currentFolderName.ifEmpty { source.name }
    } ?: stringResource(R.string.remote_browser_title)
    val videoCount = state.entries.count { it.isPlayableVideo }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GyroCircleActionButton(
                    onClick = onHeaderBack,
                    icon = GyroIcons.Back,
                    contentDescription = stringResource(R.string.action_back),
                    size = 40.dp,
                    iconSize = 20.dp,
                    containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else Color.White,
                    contentColor = GyroColors.TextPrimary,
                    border = null,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = headerTitle,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = GyroColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (videoCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "$videoCount",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = GyroColors.Primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(GyroColors.Primary.copy(alpha = 0.15f))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
        },
        content = {
            // 远端目录不会自己推更新，下拉即重列当前目录（远端有新文件时立即可见）。
            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = viewModel::refreshFromUser,
                modifier = Modifier.fillMaxSize(),
            ) {
                when {
                    state.isLoading -> Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(color = GyroColors.Primary, modifier = Modifier.size(32.dp))
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.remote_loading),
                            fontSize = 13.sp,
                            color = GyroColors.TextSecondary,
                        )
                    }

                    state.errorMessage != null -> GyroCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        contentPadding = PaddingValues(20.dp),
                    ) {
                        Column {
                            Text(
                                text = stringResource(R.string.remote_error_prefix) + state.errorMessage,
                                fontSize = 13.sp,
                                color = GyroColors.Error,
                            )
                            Spacer(Modifier.height(8.dp))
                            TextButton(onClick = { viewModel.refresh() }) {
                                Text(stringResource(R.string.remote_retry), color = GyroColors.Primary)
                            }
                        }
                    }

                    state.entries.isEmpty() -> Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            imageVector = GyroIcons.FolderOpen,
                            contentDescription = null,
                            tint = GyroColors.TextMuted,
                            modifier = Modifier.size(36.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.remote_empty_dir),
                            fontSize = 13.sp,
                            color = GyroColors.TextSecondary,
                        )
                    }

                    else -> LazyColumn(contentPadding = PaddingValues(vertical = 6.dp)) {
                        // 控制行：视频计数 + 排序入口（与首页列表模式的排序菜单同款）
                        item(key = "browser_control") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = pluralStringResource(
                                        R.plurals.home_video_count,
                                        videoCount,
                                        videoCount,
                                    ),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = GyroColors.TextSecondary,
                                )
                                Box {
                                    var showSortMenu by remember { mutableStateOf(false) }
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
                                            text = stringResource(sortShortLabelRes(state.sortOrder)),
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = GyroColors.TextSecondary,
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = showSortMenu,
                                        onDismissRequest = { showSortMenu = false },
                                    ) {
                                        RemoteSortOrder.entries.forEach { order ->
                                            DropdownMenuItem(
                                                text = { Text(stringResource(sortOptionLabelRes(order))) },
                                                trailingIcon = {
                                                    if (state.sortOrder == order) {
                                                        Icon(
                                                            GyroIcons.Check,
                                                            contentDescription = null,
                                                            tint = GyroColors.Primary,
                                                        )
                                                    }
                                                },
                                                onClick = {
                                                    viewModel.setSortOrder(order)
                                                    showSortMenu = false
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        itemsIndexed(state.entries, key = { _, entry -> entry.path }) { index, entry ->
                            when {
                                entry.isDirectory -> MediaFolderRow(
                                    name = entry.name,
                                    subtitle = "",
                                    onClick = { viewModel.navigateTo(entry.path) },
                                    showDivider = index < state.entries.lastIndex,
                                )

                                entry.isPlayableVideo -> MediaItemCard(
                                    title = entry.displayTitle,
                                    subtitle = formattedSize(entry.sizeBytes),
                                    onClick = {
                                        // 播放 URI 的 scheme 必须来自已加载的来源；source 未就绪时忽略点击，
                                        // 绝不回退成 SMB——那会把 WebDAV 源路由进本地中继。
                                        state.source?.let { source ->
                                            val videos = state.entries
                                                .filter { it.isPlayableVideo }
                                                .map { it.toMediaItem(source.id, source.type) }
                                            onPlayVideo(entry.toMediaItem(source.id, source.type), videos)
                                        }
                                    },
                                    accentBadge = entry.name.substringAfterLast('.', "").uppercase(Locale.US),
                                    showDivider = index < state.entries.lastIndex,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(GyroColors.Primary.copy(alpha = 0.12f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = GyroIcons.Play,
                                            contentDescription = null,
                                            tint = GyroColors.Primary,
                                            modifier = Modifier.size(28.dp),
                                        )
                                    }
                                }

                                else -> MediaFolderRow(
                                    name = entry.name,
                                    subtitle = formattedSize(entry.sizeBytes),
                                    // 非视频文件不可播放：置灰、不可点。
                                    onClick = {},
                                    enabled = false,
                                    showDivider = index < state.entries.lastIndex,
                                )
                            }
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun sortOptionLabelRes(order: RemoteSortOrder): Int = when (order) {
    RemoteSortOrder.NAME_ASC -> R.string.folder_sort_name_asc
    RemoteSortOrder.NAME_DESC -> R.string.folder_sort_name_desc
    RemoteSortOrder.LATEST_DESC -> R.string.folder_sort_latest_desc
}

@Composable
private fun sortShortLabelRes(order: RemoteSortOrder): Int = when (order) {
    RemoteSortOrder.NAME_ASC -> R.string.folder_sort_short_name_asc
    RemoteSortOrder.NAME_DESC -> R.string.folder_sort_short_name_desc
    RemoteSortOrder.LATEST_DESC -> R.string.folder_sort_short_latest_desc
}

private fun RemoteFileEntry.toMediaItem(sourceId: String, type: dev.gyro.core.model.RemoteSourceType): VideoMediaItem =
    VideoMediaItem(
        id = path.hashCode().toLong(),
        uriString = dev.gyro.core.model.RemoteUri.build(
            type,
            sourceId,
            path,
        ),
        displayName = displayTitle,
        durationMs = 0,
        sizeBytes = sizeBytes,
        width = 0,
        height = 0,
        dateModified = lastModifiedMs,
        folderName = "",
    )

private fun formattedSize(sizeBytes: Long): String = when {
    sizeBytes >= 1L shl 30 -> "%.1f GB".format(sizeBytes / 1073741824.0)
    sizeBytes >= 1L shl 20 -> "%.1f MB".format(sizeBytes / 1048576.0)
    else -> "%d KB".format(sizeBytes / 1024)
}
