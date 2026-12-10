package dev.gyro.feature.library

import android.net.Uri
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.a2ui.poster.MediaPosterWall
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroEmptyState
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroLoadingState
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.ui.VideoThumbnail
import kotlinx.coroutines.launch

/**
 * 独立海报墙页：把本地片库铺成一整面封面墙来浏览。
 *
 * 这里的布局不是写死的 Compose 树：[MediaPosterWall] 扮演 agent 的角色生成
 * `createSurface` / `updateDataModel` / `updateComponents`，渲染交给官方的 `A2uiSurface`。
 * 也就是说换成一个远程 agent 只需要替换消息来源，渲染侧一行都不用改。
 */
@Composable
fun PosterWallScreen(
    viewModel: FolderDetailViewModel,
    onBack: () -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()

    val readyFeed = uiState.mediaFeed as? MediaFeedState.Ready
    val totalCount = readyFeed?.totalCount ?: 0

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.VideoGridMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.poster_wall_title),
                onBack = onBack,
                subtitle = if (totalCount > 0) {
                    pluralStringResource(R.plurals.home_video_count, totalCount, totalCount)
                } else {
                    null
                },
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
                    GyroEmptyState(
                        icon = GyroIcons.Movie,
                        title = stringResource(R.string.poster_wall_empty_title),
                        description = stringResource(R.string.poster_wall_empty_desc),
                        modifier = Modifier.padding(contentPadding),
                    )
                } else {
                    val layoutDirection = LocalLayoutDirection.current
                    val wallPadding = PaddingValues(
                        start = contentPadding.calculateStartPadding(layoutDirection) + 16.dp,
                        top = contentPadding.calculateTopPadding() + 7.dp,
                        end = contentPadding.calculateEndPadding(layoutDirection) + 16.dp,
                        bottom = contentPadding.calculateBottomPadding() + 7.dp,
                    )
                    MediaPosterWall(
                        items = feed.filteredVideos,
                        onOpen = { videoItem ->
                            coroutineScope.launch {
                                onPlayVideo(videoItem, viewModel.playbackQueue())
                            }
                        },
                        onLoadMore = { if (feed.hasMore) viewModel.loadMore() },
                        artwork = { url, artworkModifier ->
                            VideoThumbnail(
                                uri = Uri.parse(url),
                                modifier = artworkModifier,
                            )
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(wallPadding),
                    )
                }
            }
        }
    }
}
