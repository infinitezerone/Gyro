package dev.gyro.feature.player

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import coil3.request.ImageRequest
import dev.gyro.core.common.toUri
import dev.gyro.core.data.thumbnail.VideoThumbnailLoader
import dev.gyro.core.model.VerticalSwipeMode
import dev.gyro.core.model.VideoMediaItem
import kotlinx.coroutines.delay

/**
 * Keeps the vertical pager and the session's current index in sync in both directions.
 *
 * Extracted from the player screen body so the two-way sync (session drives the pager, user swipes
 * drive the session) is one unit instead of eight free variables mixed into the screen.
 */
@Composable
internal fun PlayerPagerSync(
    pagerState: PagerState,
    playlist: List<VideoMediaItem>,
    currentPlaylistIndex: Int,
    pageCount: Int,
    playerState: PlayerState,
    scrubState: PlayerScrubState,
    activeUri: Uri?,
    onSettledPageChange: (Int) -> Unit,
) {
    var isProgrammaticScroll by remember { mutableStateOf(false) }
    var userInitiatedScroll by remember { mutableStateOf(false) }
    val latestPlaylist = rememberUpdatedState(playlist)
    val latestCurrentPlaylistIndex = rememberUpdatedState(currentPlaylistIndex)
    val latestOnSettledPageChange = rememberUpdatedState(onSettledPageChange)

    LaunchedEffect(currentPlaylistIndex, pageCount) {
        if (currentPlaylistIndex in 0 until pageCount &&
            pagerState.currentPage != currentPlaylistIndex &&
            !pagerState.isScrollInProgress
        ) {
            isProgrammaticScroll = true
            userInitiatedScroll = false
            try {
                pagerState.scrollToPage(currentPlaylistIndex)
            } finally {
                isProgrammaticScroll = false
            }
        }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow {
            Triple(pagerState.isScrollInProgress, pagerState.settledPage, pagerState.currentPage)
        }.collect { (isScrollInProgress, settledPage, _) ->
            if (isScrollInProgress && !isProgrammaticScroll) {
                userInitiatedScroll = true
            } else if (!isScrollInProgress && userInitiatedScroll) {
                userInitiatedScroll = false
                val activeIndex = latestCurrentPlaylistIndex.value
                if (settledPage in latestPlaylist.value.indices && settledPage != activeIndex) {
                    latestOnSettledPageChange.value(settledPage)
                }
            }
        }
    }
    LaunchedEffect(pagerState.isScrollInProgress) {
        if (pagerState.isScrollInProgress && !isProgrammaticScroll) {
            userInitiatedScroll = true
            playerState.showControls = false
            scrubState.exitPreciseSeeking()
        }
    }
    LaunchedEffect(currentPlaylistIndex, activeUri) {
        scrubState.exitPreciseSeeking()
    }
}

/** Warms the neighbouring pages' posters so a vertical swipe does not open on a blank frame. */
@Composable
internal fun PlayerNeighborPosterPrefetch(
    context: Context,
    playlist: List<VideoMediaItem>,
    currentPlaylistIndex: Int,
    verticalSwipeMode: VerticalSwipeMode,
) {
    LaunchedEffect(playlist, currentPlaylistIndex, verticalSwipeMode) {
        if (verticalSwipeMode != VerticalSwipeMode.SWITCH_VIDEO || playlist.size <= 1) {
            return@LaunchedEffect
        }
        delay(350L)
        val imageLoader = VideoThumbnailLoader.get(context)
        val center = currentPlaylistIndex.coerceIn(0, playlist.lastIndex)
        for (offset in intArrayOf(1, -1)) {
            val idx = center + offset
            if (idx in playlist.indices) {
                val neighborUri =
                    runCatching { playlist[idx].uriString.toUri() }.getOrNull() ?: continue
                imageLoader.enqueue(
                    ImageRequest.Builder(context)
                        .data(neighborUri)
                        .size(720, 1280)
                        .build()
                )
            }
        }
    }
}
