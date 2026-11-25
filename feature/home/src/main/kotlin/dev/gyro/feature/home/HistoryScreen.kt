package dev.gyro.feature.home

import android.net.Uri
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.VideoMediaItem

/**
 * 播放历史独立浏览页。
 *
 * 全量展示最近播放记录（本地、网络源、流媒体），支持过滤、从头播放与移除。
 */
@Composable
fun HistoryScreen(
    onBack: () -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onOpenUri: (Uri) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel,
) {
    val history by viewModel.recentHistory.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val readyFeed = uiState.mediaFeed as? dev.gyro.core.domain.model.MediaFeedState.Ready

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.home_history_title),
                onBack = onBack,
            )
        },
        content = {
            val topClearance = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() +
                GyroFloatingPageScaffoldDefaults.ContentTopClearance + 4.dp

            RecentTab(
                history = history,
                onPlayItem = { record ->
                    if (record.isRemotePlayback) {
                        onOpenUri(record.uriString.toUri())
                    } else {
                        val localMatch = readyFeed?.rawVideos?.firstOrNull { it.uriString == record.uriString }
                        val item = localMatch ?: record.toContinueItem()
                        onPlayVideo(item, listOf(item))
                    }
                },
                onPlayFromStart = { record ->
                    viewModel.resetProgressAndPlay(
                        uri = record.uriString.toUri(),
                        isNetworkStream = record.isRemotePlayback,
                        title = record.title,
                        durationMs = record.durationMs,
                    ) {
                        onOpenUri(record.uriString.toUri())
                    }
                },
                onDeleteItem = { record ->
                    viewModel.deletePlaybackRecord(record.uriString.toUri())
                },
                contentPadding = PaddingValues(
                    top = topClearance,
                    bottom = 32.dp,
                ),
            )
        }
    )
}
