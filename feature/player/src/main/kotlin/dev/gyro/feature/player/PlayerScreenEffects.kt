package dev.gyro.feature.player

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.graphics.createBitmap
import coil3.request.ImageRequest
import dev.gyro.core.common.toUri
import dev.gyro.core.data.thumbnail.VideoThumbnailLoader
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.VerticalSwipeMode
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.ui.component.media.StreamThumbnailCache
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine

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

/**
 * Captures one thumbnail frame per played network stream via [PixelCopy] on a background
 * [HandlerThread] directly into a 480px-wide bitmap, avoiding mpv readback locks and 4K copies.
 */
@Composable
internal fun NetworkStreamThumbnailCaptureEffect(
    context: Context,
    activeUri: Uri?,
    surfaceView: SurfaceView?,
    isPlaying: Boolean,
    videoWidth: Int,
    videoHeight: Int,
) {
    val uriString = activeUri?.toString().orEmpty()
    val isNetworkStream = remember(uriString) {
        uriString.isNotEmpty() && PlaybackProgress.isNetworkStreamUri(uriString)
    }
    var attemptedForUri by remember(uriString) { mutableStateOf(false) }

    LaunchedEffect(uriString, isNetworkStream, surfaceView, isPlaying, videoWidth, videoHeight, attemptedForUri) {
        val targetSurface = surfaceView ?: return@LaunchedEffect
        val hasVideoFrame = videoWidth > 0 && videoHeight > 0
        if (!isNetworkStream || !isPlaying || attemptedForUri || !hasVideoFrame) {
            return@LaunchedEffect
        }
        if (StreamThumbnailCache.hasCached(context, uriString)) {
            attemptedForUri = true
            return@LaunchedEffect
        }
        // Wait past initial black/loading frames before capturing a single cover frame.
        delay(STREAM_THUMB_CAPTURE_DELAY_MS)
        if (StreamThumbnailCache.hasCached(context, uriString)) {
            attemptedForUri = true
            return@LaunchedEffect
        }
        attemptedForUri = true
        val frame = captureSurfaceThumbnail(targetSurface, videoWidth, videoHeight) ?: return@LaunchedEffect
        StreamThumbnailCache.saveAsync(context, uriString, frame)
    }
}

private suspend fun captureSurfaceThumbnail(
    surfaceView: SurfaceView,
    videoWidth: Int,
    videoHeight: Int,
): Bitmap? {
    val surface = surfaceView.holder.surface ?: return null
    if (!surface.isValid || surfaceView.width <= 0 || surfaceView.height <= 0) return null
    val aspect = videoWidth.toFloat() / videoHeight.toFloat()
    val targetW = STREAM_THUMB_MAX_WIDTH_PX
    val targetH = (targetW / aspect).toInt().coerceAtLeast(1)
    val bitmap = runCatching { createBitmap(targetW, targetH) }.getOrNull() ?: return null
    val thread = HandlerThread("gyro-pixelcopy-thumb").apply { start() }
    val handler = Handler(thread.looper)
    return try {
        val resultCode = suspendCancellableCoroutine<Int> { cont ->
            cont.invokeOnCancellation { thread.quitSafely() }
            runCatching {
                PixelCopy.request(
                    surfaceView,
                    bitmap,
                    { code ->
                        thread.quitSafely()
                        if (cont.isActive) cont.resume(code)
                    },
                    handler,
                )
            }.onFailure {
                thread.quitSafely()
                if (cont.isActive) cont.resume(PixelCopy.ERROR_UNKNOWN)
            }
        }
        if (resultCode == PixelCopy.SUCCESS) {
            bitmap
        } else {
            bitmap.recycle()
            null
        }
    } catch (_: Throwable) {
        thread.quitSafely()
        if (!bitmap.isRecycled) bitmap.recycle()
        null
    }
}

private const val STREAM_THUMB_CAPTURE_DELAY_MS = 3_000L
private const val STREAM_THUMB_MAX_WIDTH_PX = 480
