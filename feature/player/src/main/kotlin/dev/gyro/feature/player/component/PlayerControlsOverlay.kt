package dev.gyro.feature.player.component

import dev.gyro.feature.player.PlayerScrubState
import dev.gyro.feature.player.PlayerWindowLayout
import dev.gyro.feature.player.rememberPlayerWindowLayout

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import dev.gyro.core.designsystem.R
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.component.control.GyroCircleActionButton
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import dev.gyro.core.model.ChapterInfo
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.SkipRange
import dev.gyro.engine.model.EditionInfo
import dev.gyro.engine.model.ResizeMode
import dev.gyro.core.designsystem.icon.GyroIcons

// Landscape margin baseline: symmetrically avoid both rounded corners and display cutouts, and align the top bar, side keys and bottom bar to one visual column.
internal val LandscapeMinSideInset = 28.dp
internal val LandscapeBarHorizontalExtra = 8.dp
internal val LandscapeTopBarTopPadding = 12.dp
internal val LandscapeBottomBarBottomPadding = 16.dp
internal val LandscapeActionButtonSize = 44.dp

internal fun computeLandscapeHorizontalInsetDp(
    cutoutLeftPx: Int,
    cutoutRightPx: Int,
    navLeftPx: Int,
    navRightPx: Int,
    density: Float
): Float {
    val safeDensity = density.coerceAtLeast(1f)
    val maxInsetDp = maxOf(cutoutLeftPx, cutoutRightPx, navLeftPx, navRightPx) / safeDensity
    return maxOf(maxInsetDp, LandscapeMinSideInset.value)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberLandscapeHorizontalInset(): Dp {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val cutout = WindowInsets.displayCutout
    val nav = WindowInsets.navigationBars
    val cutoutLeft = cutout.getLeft(density, layoutDirection)
    val cutoutRight = cutout.getRight(density, layoutDirection)
    val navLeft = nav.getLeft(density, layoutDirection)
    val navRight = nav.getRight(density, layoutDirection)
    return computeLandscapeHorizontalInsetDp(
        cutoutLeftPx = cutoutLeft,
        cutoutRightPx = cutoutRight,
        navLeftPx = navLeft,
        navRightPx = navRight,
        density = density.density
    ).dp
}

/**
 * Modern player controls overlay skeleton (PlayerControlsOverlay)
 * - Immersive corner-dimming gradients (smooth non-linear top/bottom transitions keeping borderless pure white icons readable);
 * - Portrait pulls lock/screenshot down into the lower half (only the locked state keeps a white unlock button at bottom-left); landscape keeps borderless white icons on both sides;
 * - Top bar: minimal back, title, Dolby/HDR tags; portrait shows only a vertical three-dot, landscape keeps system status + PiP + horizontal three-dot;
 * - Bottom bar: progress bar with time on the same row, plus the core action row.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BoxScope.PlayerControlsOverlay(
    isVisible: Boolean,
    isLocked: Boolean,
    title: String,
    isPlaying: Boolean,
    timePosMs: () -> Long,
    durationMs: () -> Long,
    bufferedPosMs: () -> Long,
    resizeMode: ResizeMode,
    speed: Float,
    scrubState: PlayerScrubState,
    actions: PlayerOverlayActions,
    modifier: Modifier = Modifier,
    doubleTapPreviewMs: Long? = null,
    doubleTapDeltaSeconds: Int? = null,
    doubleTapToken: Long = 0L,
    fastForwardSpeed: Float? = null,
    showFastForwardProgressBar: Boolean = false,
    isEnded: Boolean = false,
    subtitleEnabled: Boolean = true,
    showDanmakuButton: Boolean = false,
    danmakuEnabled: Boolean = false,
    abLoopASeconds: Double = -1.0,
    abLoopBSeconds: Double = -1.0,
    chapters: List<ChapterInfo> = emptyList(),
    videoBottomDp: Dp? = null,
    hdrFormat: String = "",
    activeUri: android.net.Uri? = null,
    posterBitmap: android.graphics.Bitmap? = null,
    peekFilmstripThumbnail: ((Long) -> android.graphics.Bitmap?)? = null,
    loadFilmstripThumbnail: (suspend (Long) -> android.graphics.Bitmap?)? = null,
    framePreviewAvailable: Boolean = true,
    videoAspectRatio: Float = 16f / 9f,
    hwdecMode: HwdecMode = HwdecMode.HARDWARE_DIRECT,
    showDecoderBadge: Boolean = true,
    skipIntroRange: SkipRange? = null,
    skipOutroRange: SkipRange? = null,
    skipIntroCalibrated: Boolean = false,
    skipOutroCalibrated: Boolean = false,
    skipCalibrationAvailable: Boolean = false,
    isScreenTransformed: Boolean = false,
    onResetScreenTransform: () -> Unit = {},
    isCasting: Boolean = false,
    showPlaylistButton: Boolean = true,
    showNextButton: Boolean = false,
    editions: List<EditionInfo> = emptyList(),
    windowLayout: PlayerWindowLayout = rememberPlayerWindowLayout(),
) {
    // Local aliases keep the forwarding bodies below unchanged while the lambda dump moves
    // into [PlayerOverlayActions].
    val onTogglePlayPause = actions.onTogglePlayPause
    val onToggleLock = actions.onToggleLock
    val onSeekToFraction = actions.onSeekToFraction
    val onScreenshot = actions.onScreenshot
    val onEnterPiP = actions.onEnterPiP
    val onOpenSheetTab = actions.onOpenSheetTab
    val onToggleOrientation = actions.onToggleOrientation
    val onBack = actions.onBack
    val onToggleSubtitle = actions.onToggleSubtitle
    val onToggleDanmaku = actions.onToggleDanmaku
    val onSetAbLoopA = actions.onSetAbLoopA
    val onSetAbLoopB = actions.onSetAbLoopB
    val onClearAbLoop = actions.onClearAbLoop
    val onPausePlayback = actions.onPausePlayback
    val onResumePlayback = actions.onResumePlayback

    val isLandscape = windowLayout.isLandscape
    val landscapeHorizontalInset = windowLayout.landscapeHorizontalInset
    val showOrientationToggle = windowLayout.showOrientationToggle
    val isScrubbing = scrubState.isActive
    val isDoubleTapSeeking = doubleTapPreviewMs != null
    val isTransientSeeking = isScrubbing || isDoubleTapSeeking || showFastForwardProgressBar
    val isPreciseSeeking = scrubState.isPreciseSeeking
    val showOtherControls = isVisible && !isTransientSeeking && !isPreciseSeeking
    val showBottomBar = isVisible || isTransientSeeking

    Box(modifier = modifier.fillMaxSize()) {
        // 1. Immersive non-linear dimming gradients at top and bottom (no animation, shown instantly with the controls)
        if (!isLocked) {
            val topScrimHeight = if (isLandscape) 108.dp else 104.dp
            val bottomScrimHeight = if (isLandscape) 132.dp else 260.dp

            if (showOtherControls) {
                // Top fade-out scrim
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .height(topScrimHeight)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.70f),
                                    Color.Black.copy(alpha = 0.35f),
                                    Color.Transparent
                                )
                            )
                        )
                )
            }

            val showBottomScrim = isVisible && !isPreciseSeeking
            if (showBottomScrim) {
                // Bottom fade-out scrim
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .height(bottomScrimHeight)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color.Black.copy(alpha = 0.40f),
                                    Color.Black.copy(alpha = 0.80f)
                                )
                            )
                        )
                )
            }
        }

        // 2. Floating lock / screenshot buttons:
        // - Landscape keeps them at the left/right vertical center (borderless white icons)
        // - Portrait unlocked state pulls them into the lower half (see PlayerBottomBar); only the locked state keeps the white unlock entry at bottom-left.
        if (isLandscape) {
            if (showOtherControls) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = landscapeHorizontalInset + LandscapeBarHorizontalExtra)
                ) {
                    GyroCircleActionButton(
                        onClick = onToggleLock,
                        icon = if (isLocked) GyroIcons.Lock else GyroIcons.LockOpen,
                        contentDescription = if (isLocked) stringResource(R.string.cd_unlock) else stringResource(R.string.cd_lock),
                        containerColor = if (isLocked) Color.Black.copy(alpha = 0.42f) else Color.Transparent,
                        contentColor = Color.White,
                        border = if (isLocked) BorderStroke(0.5.dp, Color.White.copy(alpha = 0.22f)) else null,
                        hasDiffuseShadow = false,
                        size = LandscapeActionButtonSize,
                        iconSize = 25.dp
                    )
                }
            }

            if (showOtherControls && !isLocked) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = landscapeHorizontalInset + LandscapeBarHorizontalExtra)
                ) {
                    GyroCircleActionButton(
                        onClick = onScreenshot,
                        icon = GyroIcons.Screenshot,
                        contentDescription = stringResource(R.string.cd_screenshot),
                        containerColor = Color.Transparent,
                        contentColor = Color.White,
                        border = null,
                        hasDiffuseShadow = false,
                        size = LandscapeActionButtonSize,
                        iconSize = 26.dp
                    )
                }
            }
        } else if (isLocked && showOtherControls) {
            val portraitBottomPadding = rememberPlayerBottomPadding(isLandscape = false)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .windowInsetsPadding(
                        WindowInsets.displayCutout
                            .union(WindowInsets.navigationBars)
                            .only(WindowInsetsSides.Horizontal)
                    )
                    .padding(
                        start = PortraitSideRowHorizontalPadding,
                        bottom = portraitBottomPadding +
                            PortraitControlRowHeight +
                            PortraitScrubRowHeight +
                            BottomTimeChapterRowHeight +
                            PortraitSideRowBottomPadding,
                    )
                    .height(PortraitSideRowHeight),
                contentAlignment = Alignment.CenterStart,
            ) {
                GyroCircleActionButton(
                    onClick = onToggleLock,
                    icon = GyroIcons.Lock,
                    contentDescription = stringResource(R.string.cd_unlock),
                    containerColor = Color.Black.copy(alpha = 0.42f),
                    contentColor = Color.White,
                    border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.22f)),
                    hasDiffuseShadow = false,
                    size = PortraitActionButtonSize,
                    iconSize = 25.dp
                )
            }
        }

        // While locked, directly intercept and hide all other controls
        if (isLocked) return@Box

        // 3. Top action bar (no animation, instant response; hidden while dragging progress or frame-stepping)
        if (showOtherControls) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .testTag("player_top_bar")
            ) {
                PlayerTopBar(
                    title = title,
                    isLandscape = isLandscape,
                    landscapeHorizontalInset = landscapeHorizontalInset,
                    onBack = onBack,
                    onEnterPiP = onEnterPiP,
                    onOpenSheetTab = onOpenSheetTab,
                    hdrFormat = hdrFormat,
                    hwdecMode = hwdecMode,
                    showDecoderBadge = showDecoderBadge,
                    onSelectHwdec = actions.onSelectHwdec,
                    onDecoderMenuExpandedChange = actions.onTopBarMenuExpandedChange,
                    onCast = actions.onCast,
                    isCasting = isCasting,
                )
            }
        }

        // 4. Bottom control bar (unified lower half: lock left / screenshot right, full-width progress bar, time at both ends, core action row)
        var wasFastForwardOnlyBar by remember { mutableStateOf(false) }
        if (showBottomBar && !scrubState.isPreciseSeeking) {
            wasFastForwardOnlyBar = showFastForwardProgressBar && !isVisible && !isScrubbing && !isDoubleTapSeeking
        }
        AnimatedVisibility(
            visible = showBottomBar && !scrubState.isPreciseSeeking,
            enter = if (showFastForwardProgressBar && !isVisible) {
                fadeIn(animationSpec = tween(durationMillis = 150))
            } else {
                EnterTransition.None
            },
            exit = if (wasFastForwardOnlyBar) {
                fadeOut(animationSpec = tween(durationMillis = 300))
            } else {
                ExitTransition.None
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .testTag("player_bottom_bar"),
        ) {
            PlayerBottomBar(
                    // Scrubbing collapses the bar's lock/screenshot and transport rows, exactly as if
                    // the controls had been hidden. Keying this off the overlay alone meant a bar drag
                    // kept every button on screen while a screen swipe (same scrub state, controls
                    // already hidden) showed the progress row on its own.
                    isVisible = isVisible && !isTransientSeeking,
                    previewPosMs = doubleTapPreviewMs,
                    seekDeltaSeconds = doubleTapDeltaSeconds,
                    seekDeltaToken = doubleTapToken,
                    fastForwardSpeed = fastForwardSpeed,
                    isLandscape = isLandscape,
                    landscapeHorizontalInset = landscapeHorizontalInset,
                    isPlaying = isPlaying,
                    isEnded = isEnded,
                    timePosMs = timePosMs,
                    durationMs = durationMs,
                    bufferedPosMs = bufferedPosMs,
                    speed = speed,
                    resizeMode = resizeMode,
                    scrubState = scrubState,
                    onTogglePlayPause = onTogglePlayPause,
                    onPlayNext = actions.onPlayNext,
                    onToggleLock = onToggleLock,
                    onScreenshot = onScreenshot,
                    onSeekToFraction = onSeekToFraction,
                    subtitleEnabled = subtitleEnabled,
                    onToggleSubtitle = onToggleSubtitle,
                    showDanmakuButton = showDanmakuButton,
                    danmakuEnabled = danmakuEnabled,
                    onToggleDanmaku = onToggleDanmaku,
                    abLoopASeconds = abLoopASeconds,
                    abLoopBSeconds = abLoopBSeconds,
                    onClearAbLoop = onClearAbLoop,
                    onOpenSheetTab = onOpenSheetTab,
                    onToggleOrientation = onToggleOrientation,
                    chapters = chapters,
                    skipIntroRange = skipIntroRange,
                    skipOutroRange = skipOutroRange,
                    isScreenTransformed = isScreenTransformed,
                    onResetScreenTransform = onResetScreenTransform,
                    showOrientationToggle = showOrientationToggle,
                    showPlaylistButton = showPlaylistButton,
                    showNextButton = showNextButton,
                    editions = editions,
                    onEnterPreciseSeeking = { originMs ->
                        scrubState.enterPreciseSeeking(originMs, isPlaying)
                        onPausePlayback()
                    }
                )
        }

        // 5. YouTube-style frame-step filmstrip panel (a continuous horizontally scrollable strip of thumbnails that stays after swiping up)
        PreciseSeekingPanel(
            scrubState = scrubState,
            timePosMsProvider = timePosMs,
            durationMsProvider = durationMs,
            bufferedPosMsProvider = bufferedPosMs,
            chapters = chapters,
            fallbackBitmap = posterBitmap,
            rangeState = GalleryRangeState(
                abLoopASeconds = abLoopASeconds,
                abLoopBSeconds = abLoopBSeconds,
                skipIntroRange = skipIntroRange,
                skipOutroRange = skipOutroRange,
                skipIntroCalibrated = skipIntroCalibrated,
                skipOutroCalibrated = skipOutroCalibrated,
                skipCalibrationAvailable = skipCalibrationAvailable,
            ),
            actions = GalleryPanelActions(
                onPreciseSeek = actions.onPreciseSeek,
                onDismiss = {
                    scrubState.exitPreciseSeeking()
                    if (scrubState.wasPlayingBeforePreciseSeek && !isPlaying) {
                        onResumePlayback()
                    }
                },
                onSetAbLoopA = onSetAbLoopA,
                onSetAbLoopB = onSetAbLoopB,
                onClearAbLoop = onClearAbLoop,
                onSaveSkipCalibration = actions.onSaveSkipCalibration,
                onScreenshot = onScreenshot,
                onTogglePlayPause = onTogglePlayPause,
                onPausePlayback = onPausePlayback,
                onFrameStep = actions.onFrameStep,
            ),
            peekThumbnail = peekFilmstripThumbnail,
            loadThumbnail = loadFilmstripThumbnail,
            framePreviewAvailable = framePreviewAvailable,
            videoAspectRatio = videoAspectRatio,
            isPlaying = isPlaying,
            playbackSpeed = speed,
            windowLayout = windowLayout,
            modifier = Modifier.fillMaxSize()
        )
    }
}
