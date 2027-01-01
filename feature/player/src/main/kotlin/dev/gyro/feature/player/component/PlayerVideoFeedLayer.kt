package dev.gyro.feature.player.component

import android.graphics.Rect
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.net.toUri
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import dev.gyro.core.data.thumbnail.VideoThumbnailLoader
import dev.gyro.core.model.PlayerGestureConfig
import dev.gyro.core.model.VerticalSwipeMode
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.engine.api.controller.RenderController
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.trace.SwitchTrace
import dev.gyro.feature.player.PlayerPlaybackUiState
import dev.gyro.feature.player.PlayerState
import dev.gyro.feature.player.PlayerViewportState
import dev.gyro.feature.player.computeRestingVideoBounds
import dev.gyro.feature.player.computeSheetAvailableHeightPx
import dev.gyro.feature.player.computeSheetSyncedCenterY
import dev.gyro.feature.player.gesture.PlayerZoomState
import dev.gyro.feature.player.rememberPlayerShutterState
import dev.gyro.feature.player.surface.GyroPlayerSurface
import dev.gyro.feature.player.surface.GyroSurfaceView
import dev.gyro.feature.player.videoSurfacePageOffset
import kotlin.math.roundToInt
import android.annotation.SuppressLint

/**
 * Renders the primary video canvas and Douyin-style vertical swipe feed:
 * - Persistent [GyroPlayerSurface] translating in lockstep with pager drag
 * - Aspect ratio, cover size, and bottom-sheet upward shift calculation
 * - [VerticalPager] with cached video poster thumbnails
 * - Playback error card presentation
 */
// gestureModifier is spliced into the page chain rather than applied to this composable's root,
// so it keeps a name that says which chain it belongs to instead of being called modifier.
@SuppressLint("ModifierParameter", "ComposeModifierWithoutDefault")
@Composable
internal fun BoxScope.PlayerVideoFeedLayer(
    renderController: RenderController,
    playbackUiState: PlayerPlaybackUiState,
    playlist: List<VideoMediaItem>,
    currentPlaylistIndex: Int,
    activeUri: Uri?,
    playerState: PlayerState,
    viewport: PlayerViewportState,
    zoomState: PlayerZoomState,
    pagerState: PagerState,
    gestureConfig: PlayerGestureConfig,
    gestureModifier: Modifier,
    isPipLayout: Boolean,
    isLandscape: Boolean,
    ambientMode: Boolean = false,
    freezeViewportFullscreen: Boolean = false,
    onSurfaceViewAvailable: (GyroSurfaceView?) -> Unit,
) {
    val videoAspect = playbackUiState.snapshot.videoAspect

    // In PiP mode, always fit to the native video aspect ratio to perfectly fill the PiP floating window
    val effectiveResizeMode = if (isPipLayout) ResizeMode.FIT else playbackUiState.snapshot.resizeMode

    // Portrait bottom sheet: the picture is fitted into the space the sheet leaves instead of
    // being nudged by a fixed offset. Reading sheetState.visibleHeightPx inside graphicsLayer
    // keeps the video frame-locked with the sheet's AnchoredDraggableState without recomposition.
    val screenW = viewport.containerSize.width.toFloat()
    val screenH = viewport.containerSize.height.toFloat()

    // How far the persistent surface is dragged away from the page it belongs to, in pages.
    // Negative = scrolled up = the surface follows the finger off the top of the screen.
    // The owner comes from the pager, not from currentPlaylistIndex: that index round-trips
    // through the ViewModel, and while it lags the surface parks a full page off-screen (black
    // video while the engine keeps presenting frames).
    val pageOffset by remember {
        derivedStateOf {
            videoSurfacePageOffset(
                currentPage = pagerState.currentPage,
                pageOffsetFraction = pagerState.currentPageOffsetFraction,
                settledPage = pagerState.settledPage,
            )
        }
    }

    val transformSync = remember(renderController) { GlContentTransformSync() }
    val vpSize = viewport.containerSize.toSize()
    val (fullscreenContentSize, fullscreenContentCenter) = remember(
        viewport.containerSize,
        videoAspect,
        effectiveResizeMode,
    ) {
        computeBlitContentGeometry(screenW, screenH, videoAspect, effectiveResizeMode)
    }

    val effectiveAmbientMode = ambientMode && !isPipLayout
    LaunchedEffect(renderController, effectiveAmbientMode) {
        renderController.setAmbientMode(effectiveAmbientMode)
    }

    DisposableEffect(renderController) {
        onDispose {
            renderController.setContentTransform(PlayerZoomState.IDENTITY_MATRIX, isIdentity = true)
            renderController.setAmbientMode(false)
        }
    }

    val fs = viewport.fullscreenContainerSize
    val pipFullscreenFitBounds = remember(fs, videoAspect) {
        computeRestingVideoBounds(fs, videoAspect, ResizeMode.FIT)
    }
    val surfaceLayoutModifier = if (isPipLayout && fs.width > 0 && fs.height > 0) {
        Modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(Constraints.fixed(fs.width, fs.height))
            layout(constraints.maxWidth, constraints.maxHeight) {
                placeable.place(
                    (constraints.maxWidth - fs.width) / 2,
                    (constraints.maxHeight - fs.height) / 2,
                )
            }
        }
    } else {
        Modifier.fillMaxSize()
    }

    // A1. Persistent full-screen GyroPlayerSurface:
    // Keeping SurfaceView permanently at fullscreen pixel dimensions eliminates BufferQueue resize
    // flashes on aspect switches, sheet drag, pinch-zoom, rotation, and PiP enter/resize/exit.
    // In PiP, keep SurfaceView fixed at fs while uniformly scaling in graphicsLayer so the active
    // video fills the PiP window and top/bottom black bars are cropped by the PiP bounds.
    GyroPlayerSurface(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                val windowBounds = coords.boundsInWindow()
                val windowRect = if (
                    !freezeViewportFullscreen &&
                    windowBounds.width > 0 &&
                    windowBounds.height > 0 &&
                    kotlin.math.abs(windowBounds.left) < 1f
                ) {
                    Rect(
                        windowBounds.left.roundToInt(),
                        windowBounds.top.roundToInt(),
                        windowBounds.right.roundToInt(),
                        windowBounds.bottom.roundToInt()
                    )
                } else null
                val sizeChanged = viewport.onVideoContainerPlaced(
                    coords.positionInParent(),
                    coords.size,
                    windowRect
                )
                if (sizeChanged) {
                    SwitchTrace.log(
                        "CONTAINER_LAYOUT_CHANGED",
                        "${coords.size.width}x${coords.size.height} aspect=${if (coords.size.height > 0) coords.size.width.toFloat() / coords.size.height else 0f}"
                    )
                }
            }
            // Outer graphicsLayer: pager vertical scroll (fullscreen) or PiP uniform zoom-to-fit.
            .graphicsLayer {
                if (isPipLayout) {
                    val b = pipFullscreenFitBounds
                    val pipW = if (size.width > 0f) size.width else screenW
                    val pipH = if (size.height > 0f) size.height else screenH
                    val pipScale = if (b != null) {
                        computePipFitScale(b.width, b.height, pipW, pipH)
                    } else {
                        1f
                    }
                    scaleX = pipScale
                    scaleY = pipScale
                    // Compensate for integer truncation in `.layout`'s `(maxSize - fs) / 2` so
                    // odd PiP window dimensions (e.g. 653px) center with sub-pixel accuracy.
                    val placedX = (pipW.toInt() - fs.width) / 2
                    val placedY = (pipH.toInt() - fs.height) / 2
                    translationX = if (fs.width > 0 && pipW > 0f) (pipW - fs.width) / 2f - placedX else 0f
                    translationY = if (fs.height > 0 && pipH > 0f) (pipH - fs.height) / 2f - placedY else 0f
                } else {
                    scaleX = 1f
                    scaleY = 1f
                    translationX = 0f
                    val containerH = viewport.containerSize.height.toFloat()
                    translationY = if (containerH > 0f) pageOffset * containerH else 0f
                }
            }
            // Inner graphicsLayer: zero-copy FBO 0 at resting 0°, or unified full-screen GLES
            // viewport projection whenever transformed or fitted above the portrait sheet.
            .graphicsLayer {
                val curHFlip = playbackUiState.snapshot.videoHFlip
                val sheetMetrics = if (!isLandscape && !isPipLayout) {
                    playerState.currentPortraitSheetMetrics()
                } else {
                    dev.gyro.feature.player.PortraitSheetMetrics.Empty
                }
                val sheetActive = sheetMetrics.visibleHeightPx > 0f
                // Mirroring must go through the matrix, otherwise the surface layer does not flip -- see shouldUseContentTransformPath.
                val useContentTransform = shouldUseContentTransformPath(
                    isPipLayout = isPipLayout,
                    isTransformed = zoomState.isTransformed,
                    sheetActive = sheetActive,
                    resizeMode = effectiveResizeMode,
                    hFlip = curHFlip,
                )
                transformOrigin = zoomState.transformOrigin

                if (!useContentTransform) {
                    scaleX = if (curHFlip) -1f else 1f
                    scaleY = 1f
                    translationX = 0f
                    translationY = 0f
                    if (transformSync.isActive) {
                        transformSync.isActive = false
                        transformSync.lastMatrix = null
                        renderController.setContentTransform(PlayerZoomState.IDENTITY_MATRIX, isIdentity = true)
                    }
                } else {
                    scaleX = 1f
                    scaleY = 1f
                    translationX = 0f
                    translationY = 0f
                    val targetW = if (screenW > 0f) screenW else size.width
                    val targetH = if (screenH > 0f) screenH else size.height
                    val targetRect = ComposeRect(0f, 0f, targetW, targetH)
                    val (blitContentSize, blitContentCenter) = if (sheetActive) {
                        val currentAvailableH = computeSheetAvailableHeightPx(
                            screenHeightPx = targetH.roundToInt(),
                            sheetHeightPx = sheetMetrics.visibleHeightPx,
                            active = true,
                        ).toFloat()
                        val openAvailableH = computeSheetAvailableHeightPx(
                            screenHeightPx = targetH.roundToInt(),
                            sheetHeightPx = sheetMetrics.fullHeightPx,
                            active = true,
                        ).toFloat()
                        val (fittedSize, _) = computeBlitContentGeometry(
                            areaW = targetW,
                            areaH = currentAvailableH,
                            videoAspect = videoAspect,
                            resizeMode = effectiveResizeMode,
                        )
                        val (openFittedSize, _) = computeBlitContentGeometry(
                            areaW = targetW,
                            areaH = openAvailableH,
                            videoAspect = videoAspect,
                            resizeMode = effectiveResizeMode,
                        )
                        val syncedCenterY = computeSheetSyncedCenterY(
                            currentAvailableHeightPx = currentAvailableH,
                            openAvailableHeightPx = openAvailableH,
                            currentContentHeightPx = fittedSize.height,
                            openContentHeightPx = openFittedSize.height,
                            restingCenterY = fullscreenContentCenter.y,
                            openProgress = sheetMetrics.openProgress,
                        )
                        fittedSize to Offset(fullscreenContentCenter.x, syncedCenterY)
                    } else {
                        fullscreenContentSize to fullscreenContentCenter
                    }
                    val matrix = zoomState.buildViewportTransformMatrix(
                        contentSize = blitContentSize,
                        contentCenter = blitContentCenter,
                        targetRect = targetRect,
                        hFlip = curHFlip,
                    )
                    val prevMatrix = transformSync.lastMatrix
                    if (!transformSync.isActive || prevMatrix == null || !prevMatrix.contentEquals(matrix)) {
                        transformSync.isActive = true
                        transformSync.lastMatrix = matrix.copyOf()
                        renderController.setContentTransform(matrix, isIdentity = false)
                    }
                }
            }
            .then(surfaceLayoutModifier),
        renderController = renderController,
        isHdr = playbackUiState.snapshot.isHdr,
        videoDimensions = playbackUiState.snapshot.videoDimensions,
        videoFrameRate = playbackUiState.snapshot.videoFrameRate,
        isPlaying = playbackUiState.snapshot.isPlaying,
        firstFrameRendered = playbackUiState.snapshot.firstFrameRendered,
        yieldFrameRateToUi = playerState.isSheetMotionActive,
        onSurfaceViewAvailable = onSurfaceViewAvailable,
        onAppliedBufferSizeChanged = { viewport.onAppliedBufferSizeChanged(it) }
    )

    val activePlaylistItem = playlist.getOrNull(currentPlaylistIndex)
    val activeUriString = activeUri?.toString()
    val activeIsInPlaylist = activeUriString != null && playlist.any { it.uriString == activeUriString }
    val shutterState = rememberPlayerShutterState(
        activeUri = activeUri,
        isSwitching = playbackUiState.snapshot.session.isSwitching,
        firstFrameRendered = playbackUiState.snapshot.firstFrameRendered,
        geometryReady = playbackUiState.snapshot.geometryReady,
        videoAspect = videoAspect,
        videoWidth = playbackUiState.snapshot.videoDimensions.width,
        videoHeight = playbackUiState.snapshot.videoDimensions.height,
        resizeMode = effectiveResizeMode,
        containerSize = viewport.videoContainerSize,
        bufferSize = viewport.appliedBufferSize,
    )
    val shutterCovers = shutterState.covers(
        activeUri = activeUri,
        playbackState = playbackUiState.snapshot.playbackState,
        isPipLayout = isPipLayout,
        firstFrameRendered = playbackUiState.snapshot.firstFrameRendered,
        isSwitching = playbackUiState.snapshot.session.isSwitching,
    )
    val isCurrentVideoReady = !shutterCovers &&
        (!activeIsInPlaylist || activePlaylistItem?.uriString == activeUriString)

    // A2. VerticalPager for Douyin-style feed
    VerticalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
        // A vertical drag must belong to exactly one handler. With the sheet open its content is
        // what the user is scrolling, so the feed stops claiming vertical drags - otherwise
        // dragging the sheet down also drags the pager, and releasing leaves it parked part-way
        // between two pages with nothing to snap it back.
        userScrollEnabled = !playerState.isAnySheetOpen &&
            !playerState.isLocked &&
            !isPipLayout &&
            gestureConfig.verticalSwipeMode == VerticalSwipeMode.SWITCH_VIDEO &&
            !zoomState.isTransformed,
        key = { page -> playlist.getOrNull(page)?.uriString ?: page }
    ) { page ->
        val item = playlist.getOrNull(page)
        val isActive = when {
            currentPlaylistIndex in playlist.indices -> page == currentPlaylistIndex
            playlist.isEmpty() -> page == pagerState.currentPage
            else -> playlist.getOrNull(page)?.uriString == activeUriString
        }
        val showPoster = !isActive || !isCurrentVideoReady

        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (isActive) gestureModifier else Modifier),
            contentAlignment = Alignment.Center
        ) {
            AnimatedVisibility(
                visible = showPoster,
                enter = fadeIn(tween(100)),
                exit = fadeOut(tween(150))
            ) {
                VideoPagePoster(
                    item = item,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
private fun VideoPagePoster(
    item: VideoMediaItem?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val uri = remember(item?.uriString) {
        item?.uriString?.takeIf { it.isNotBlank() }?.let { runCatching { it.toUri() }.getOrNull() }
    }
    val imageLoader = remember(context) { VideoThumbnailLoader.get(context) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        if (uri != null) {
            val request = remember(context, uri) {
                ImageRequest.Builder(context)
                    .data(uri)
                    .size(720, 1280)
                    .build()
            }
            AsyncImage(
                model = request,
                imageLoader = imageLoader,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        }
    }
}

private fun computeBlitContentGeometry(
    areaW: Float,
    areaH: Float,
    videoAspect: Float,
    resizeMode: ResizeMode,
): Pair<Size, Offset> {
    val safeW = areaW.coerceAtLeast(0f)
    val safeH = areaH.coerceAtLeast(0f)
    val bounds = computeRestingVideoBounds(
        containerSize = IntSize(safeW.roundToInt(), safeH.roundToInt()),
        videoAspect = videoAspect,
        resizeMode = resizeMode,
    ) ?: ComposeRect(0f, 0f, safeW, safeH)
    val contentSize = if (resizeMode == ResizeMode.CROP && videoAspect > 0f && safeW > 0f && safeH > 0f) {
        if (safeW / safeH > videoAspect) {
            Size(safeW, safeW / videoAspect)
        } else {
            Size(safeH * videoAspect, safeH)
        }
    } else {
        bounds.size
    }
    return contentSize to bounds.center
}

private class GlContentTransformSync {
    var isActive: Boolean = false
    var lastMatrix: FloatArray? = null
}

/**
 * Whether the content matrix must be handed to the renderer (non-identity transform).
 *
 * Video is composited as its own SurfaceView layer, so the parent graphicsLayer scaleX does not affect surface
 * content; only the matrix dispatched by [RenderController.setContentTransform] (applied by libmpv via
 * MPV_RENDER_PARAM_OUTPUT_TRANSFORM) really mirrors sampling. So beyond scale/rotation, sheet occlusion and
 * non-FIT, enabling mirroring must also use the matrix, otherwise mirroring silently has no effect.
 */
internal fun shouldUseContentTransformPath(
    isPipLayout: Boolean,
    isTransformed: Boolean,
    sheetActive: Boolean,
    resizeMode: ResizeMode,
    hFlip: Boolean,
): Boolean = !isPipLayout && (
    isTransformed ||
        sheetActive ||
        resizeMode != ResizeMode.FIT ||
        hFlip
    )

private fun computePipFitScale(
    boundsWidth: Float,
    boundsHeight: Float,
    pipWidth: Float,
    pipHeight: Float,
): Float {
    if (boundsWidth <= 0f || boundsHeight <= 0f || pipWidth <= 0f || pipHeight <= 0f) return 1f
    val scaleW = pipWidth / boundsWidth
    val scaleH = pipHeight / boundsHeight
    val maxScale = maxOf(scaleW, scaleH)
    return if (kotlin.math.abs(scaleW - scaleH) / maxScale <= 0.02f) {
        maxScale
    } else {
        minOf(scaleW, scaleH)
    }
}
