package dev.gyro.feature.player.component

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroPlayer
import dev.gyro.core.designsystem.theme.GyroPlayerTokens
import dev.gyro.core.model.ChapterInfo
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipSegmentKind
import dev.gyro.core.model.SkipTimeline
import dev.gyro.core.model.time.formatDuration
import dev.gyro.feature.player.GalleryRangeMode
import dev.gyro.feature.player.PlayerScrubState
import dev.gyro.feature.player.PlayerWindowLayout
import dev.gyro.feature.player.R as PlayerR
import dev.gyro.feature.player.component.common.RangeEndpoint
import dev.gyro.feature.player.component.common.SkipRangeResolver
import dev.gyro.feature.player.rememberPlayerWindowLayout
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal fun filmstripStepMs(durationMs: Long): Long = when {
    durationMs <= 15_000L -> 1_000L
    durationMs <= 300_000L -> 3_000L
    durationMs <= 1_800_000L -> 5_000L
    else -> 10_000L
}

internal fun filmstripStepCount(durationMs: Long, stepMs: Long): Int {
    if (durationMs <= 0L || stepMs <= 0L) return 1
    return ((durationMs + stepMs - 1L) / stepMs).toInt().coerceAtLeast(1)
}

internal fun filmstripSlotFraction(index: Int, durationMs: Long, stepMs: Long): Float {
    if (durationMs <= 0L || stepMs <= 0L) return 1f
    val startMs = index.toLong() * stepMs
    val endMs = ((index + 1).toLong() * stepMs).coerceAtMost(durationMs)
    return ((endMs - startMs).coerceAtLeast(0L).toFloat() / stepMs.toFloat()).coerceIn(0f, 1f)
}

/**
 * Maps a playback timestamp [timeMs] onto the filmstrip's `(itemIndex, offsetInItemPx)` so
 * `0ms` sits at the left edge of item 0 and `durationMs` sits at the right edge of the last item.
 */
internal fun filmstripScrollTarget(
    timeMs: Long,
    durationMs: Long,
    stepMs: Long,
    slotWidthPx: Float,
): Pair<Int, Int> {
    if (durationMs <= 0L || stepMs <= 0L || slotWidthPx <= 0f) return 0 to 0
    val totalSteps = filmstripStepCount(durationMs, stepMs)
    val clampedMs = timeMs.coerceIn(0L, durationMs)
    if (clampedMs >= durationMs) {
        val lastIdx = totalSteps - 1
        val lastSlotDurationMs = (durationMs - lastIdx.toLong() * stepMs).coerceIn(0L, stepMs)
        val lastSlotWidthPx = (lastSlotDurationMs.toFloat() / stepMs.toFloat()) * slotWidthPx
        return lastIdx to lastSlotWidthPx.roundToInt()
    }
    val targetIdx = (clampedMs / stepMs).toInt().coerceIn(0, totalSteps - 1)
    val offsetInside = (((clampedMs % stepMs).toFloat() / stepMs.toFloat()) * slotWidthPx).roundToInt()
    return targetIdx to offsetInside
}

/**
 * Inverse mapping from `LazyListLayoutInfo.visibleItemsInfo.first()` to timeline milliseconds
 * under the center cursor. Using the viewport center coordinate avoids contentPadding / clamp drift.
 */
internal fun filmstripTimeFromVisibleItem(
    firstVisibleIndex: Int,
    firstVisibleOffsetPx: Int,
    viewportStartOffsetPx: Int,
    viewportEndOffsetPx: Int,
    slotWidthPx: Float,
    stepMs: Long,
    durationMs: Long,
): Long {
    if (durationMs <= 0L || stepMs <= 0L || slotWidthPx <= 0f) return 0L
    val centerInLayout = (viewportStartOffsetPx + viewportEndOffsetPx) / 2f
    val totalScrollPx = firstVisibleIndex * slotWidthPx + (centerInLayout - firstVisibleOffsetPx)
    return ((totalScrollPx / slotWidthPx) * stepMs.toFloat()).roundToLong().coerceIn(0L, durationMs)
}

/**
 * Computes the horizontal pixel span `[startX, endX]` of a time range `[startMs, endMs]` within
 * the filmstrip viewport when [centerTimeMs] sits at the viewport center. Returns `null` when
 * inputs are invalid or the range lies completely outside `[0f, viewportWidthPx]`.
 */
internal fun filmstripRangeOverlayBoundsPx(
    startMs: Long,
    endMs: Long,
    centerTimeMs: Long,
    stepMs: Long,
    slotWidthPx: Float,
    viewportWidthPx: Float,
): Pair<Float, Float>? {
    if (stepMs <= 0L || slotWidthPx <= 0f || viewportWidthPx <= 0f || endMs <= startMs) return null
    val centerX = viewportWidthPx / 2f
    val startX = centerX + ((startMs - centerTimeMs).toFloat() / stepMs.toFloat()) * slotWidthPx
    val endX = centerX + ((endMs - centerTimeMs).toFloat() / stepMs.toFloat()) * slotWidthPx
    if (endX < 0f || startX > viewportWidthPx) return null
    return startX to endX
}

/**
 * Switches into an already-calibrated Intro/Outro tool while far away from that segment:
 * returns the edge most commonly fine-tuned (`intro.endMs` or `outro.startMs`), or `null` when
 * the playhead is already near the segment or the segment has not been calibrated yet.
 */
internal fun galleryModeAutoScrollTargetMs(
    mode: GalleryRangeMode?,
    currentTimeMs: Long,
    introRange: SkipRange?,
    outroRange: SkipRange?,
    nearbyMarginMs: Long = 15_000L,
): Long? = when (mode) {
    GalleryRangeMode.SKIP_INTRO -> introRange?.let { range ->
        if (currentTimeMs !in (range.startMs - nearbyMarginMs)..(range.endMs + nearbyMarginMs)) {
            range.endMs
        } else {
            null
        }
    }

    GalleryRangeMode.SKIP_OUTRO -> outroRange?.let { range ->
        if (currentTimeMs !in (range.startMs - nearbyMarginMs)..(range.endMs + nearbyMarginMs)) {
            range.startMs
        } else {
            null
        }
    }

    GalleryRangeMode.AB_LOOP, null -> null
}

/**
 * Advances the interpolated gallery playback timestamp on each vsync frame and re-anchors to
 * [engineTimeMs] whenever drift exceeds [driftThresholdMs] (e.g. A-B loop wrap or seek).
 */
internal fun advanceInterpolatedPlaybackMs(
    currentInterpolatedMs: Long,
    engineTimeMs: Long,
    deltaNanos: Long,
    playbackSpeed: Float,
    durationMs: Long,
    driftThresholdMs: Long = 250L,
): Long {
    if (durationMs <= 0L) return 0L
    val clampedEngine = engineTimeMs.coerceIn(0L, durationMs)
    val deltaMs = if (deltaNanos > 0L) {
        ((deltaNanos / 1_000_000.0) * playbackSpeed.coerceAtLeast(0.1f)).roundToLong()
    } else {
        0L
    }
    val stepped = (currentInterpolatedMs + deltaMs).coerceIn(0L, durationMs)
    return if (abs(stepped - clampedEngine) > driftThresholdMs) clampedEngine else stepped
}

/**
 * YouTube 风格精准选帧胶片微调面板 (PreciseSeekingPanel)
 *
 * 纯声明式 Compose UI 组件：
 * - 绝不在此处执行 I/O、解码、节流计时或句柄创建，纯粹只响应状态并派发用户事件；
 * - 拖动进度条或滑动缩略图胶卷时，派发 [onPreciseSeek] 事件给业务层（ViewModel）调度；
 * - 缩略图由业务层通过 [loadThumbnail] 提供。
 */
@Composable
fun PreciseSeekingPanel(
    scrubState: PlayerScrubState,
    timePosMsProvider: () -> Long,
    durationMsProvider: () -> Long,
    bufferedPosMsProvider: () -> Long,
    chapters: List<ChapterInfo>,
    fallbackBitmap: Bitmap?,
    onPreciseSeek: (targetMs: Long, isScrubbing: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    loadThumbnail: (suspend (timeMs: Long) -> Bitmap?)? = null,
    framePreviewAvailable: Boolean = true,
    onDismiss: () -> Unit = {},
    videoAspectRatio: Float = 16f / 9f,
    abLoopASeconds: Double = -1.0,
    abLoopBSeconds: Double = -1.0,
    onSetAbLoopA: (Long) -> Unit = {},
    onSetAbLoopB: (Long) -> Unit = {},
    onClearAbLoop: () -> Unit = {},
    skipIntroRange: SkipRange? = null,
    skipOutroRange: SkipRange? = null,
    skipIntroCalibrated: Boolean = false,
    skipOutroCalibrated: Boolean = false,
    skipCalibrationAvailable: Boolean = false,
    onSaveSkipCalibration: (intro: SkipRange?, outro: SkipRange?) -> Unit = { _, _ -> },
    onScreenshot: () -> Unit = {},
    isPlaying: Boolean = false,
    playbackSpeed: Float = 1.0f,
    onTogglePlayPause: () -> Unit = {},
    onPausePlayback: () -> Unit = {},
    windowLayout: PlayerWindowLayout = rememberPlayerWindowLayout(),
) {
    // The panel has no close button: a pull-down on the scrub bar closes it, and back should do the
    // same instead of leaving the player.
    BackHandler(enabled = scrubState.isPreciseSeeking) { onDismiss() }

    AnimatedVisibility(
        visible = scrubState.isPreciseSeeking,
        enter = fadeIn(animationSpec = tween(180)),
        exit = fadeOut(animationSpec = tween(140, easing = FastOutLinearInEasing)),
        modifier = modifier
    ) {
        val durationMs = durationMsProvider()
        val coroutineScope = rememberCoroutineScope()
        val currentOnDismiss by rememberUpdatedState(onDismiss)
        val pullDownThresholdPx = with(LocalDensity.current) { 36.dp.toPx() }
        val effectiveIsLandscape = windowLayout.isLandscape
        val landscapeHorizontalInset = windowLayout.landscapeHorizontalInset

        // 关键帧自适应分档：契合常规视频 3~5s 关键帧间隔，大幅减少相同重复帧并实现极速渲染
        val stepMs = remember(durationMs) { filmstripStepMs(durationMs) }
        val totalSteps = remember(durationMs, stepMs) { filmstripStepCount(durationMs, stepMs) }

        val itemHeightDp = if (effectiveIsLandscape) 78.dp else 88.dp
        val effectiveAspect = if (videoAspectRatio > 0f) videoAspectRatio.coerceIn(0.5f, 2.5f) else (16f / 9f)
        val itemWidthDp = (itemHeightDp.value * effectiveAspect).dp
        val slotWidthPx = with(LocalDensity.current) { itemWidthDp.toPx() }

        val (initialIndex, initialOffset) = remember(durationMs, stepMs, slotWidthPx) {
            val startMs = if (scrubState.isActive && durationMs > 0L) {
                (scrubState.fraction * durationMs).toLong()
            } else {
                timePosMsProvider()
            }
            filmstripScrollTarget(startMs, durationMs, stepMs, slotWidthPx)
        }
        val listState = rememberLazyListState(
            initialFirstVisibleItemIndex = initialIndex,
            initialFirstVisibleItemScrollOffset = initialOffset
        )

        // 首次进入精准微调时，滚动对齐至当前播放位置
        LaunchedEffect(scrubState.isPreciseSeeking, durationMs) {
            if (scrubState.isPreciseSeeking && durationMs > 0L) {
                val targetMs = if (scrubState.isActive) {
                    (scrubState.fraction * durationMs).toLong()
                } else {
                    timePosMsProvider()
                }
                val (targetIndex, offsetInsideStep) = filmstripScrollTarget(targetMs, durationMs, stepMs, slotWidthPx)
                listState.scrollToItem(targetIndex, offsetInsideStep)
            }
        }

        // 1. 拖动上方进度条时，联动水平滚动缩略图胶卷条
        LaunchedEffect(scrubState.fraction, scrubState.isActive) {
            if (scrubState.isActive && !listState.isScrollInProgress && durationMs > 0L) {
                val targetMs = (scrubState.fraction * durationMs).toLong()
                val (targetIndex, offsetInsideStep) = filmstripScrollTarget(targetMs, durationMs, stepMs, slotWidthPx)
                listState.scrollToItem(targetIndex, offsetInsideStep)
            }
        }

        val hasLaidOutItems by remember {
            derivedStateOf { listState.layoutInfo.visibleItemsInfo.isNotEmpty() }
        }

        // 2. 缩略图胶卷条当前指示的时间（以 LazyRow 视口正中心线对齐为准，起点=首帧左沿，终点=末帧右沿）
        val currentScrollTimeMs by remember(durationMs, stepMs, slotWidthPx) {
            derivedStateOf {
                val layoutInfo = listState.layoutInfo
                val firstItem = layoutInfo.visibleItemsInfo.firstOrNull()
                if (firstItem == null) {
                    timePosMsProvider().coerceIn(0L, durationMs.coerceAtLeast(0L))
                } else {
                    filmstripTimeFromVisibleItem(
                        firstVisibleIndex = firstItem.index,
                        firstVisibleOffsetPx = firstItem.offset,
                        viewportStartOffsetPx = layoutInfo.viewportStartOffset,
                        viewportEndOffsetPx = layoutInfo.viewportEndOffset,
                        slotWidthPx = slotWidthPx,
                        stepMs = stepMs,
                        durationMs = durationMs,
                    )
                }
            }
        }

        // 60/120fps vsync 插值播放位置：仅在播放态的 frame 循环写入，外层不直接读取，避免每帧重组面板
        val interpolatedTimeMs = remember { mutableLongStateOf(0L) }
        val latestTimePosProvider by rememberUpdatedState(timePosMsProvider)

        LaunchedEffect(isPlaying, playbackSpeed, durationMs, stepMs, slotWidthPx) {
            if (!isPlaying || durationMs <= 0L) return@LaunchedEffect
            var currentMs = latestTimePosProvider().coerceIn(0L, durationMs)
            interpolatedTimeMs.longValue = currentMs
            var lastFrameNanos = 0L
            while (isActive) {
                withFrameNanos { frameNanos ->
                    val deltaNanos = if (lastFrameNanos == 0L) 0L else frameNanos - lastFrameNanos
                    lastFrameNanos = frameNanos
                    if (!listState.isScrollInProgress && !scrubState.isActive) {
                        currentMs = advanceInterpolatedPlaybackMs(
                            currentInterpolatedMs = currentMs,
                            engineTimeMs = latestTimePosProvider(),
                            deltaNanos = deltaNanos,
                            playbackSpeed = playbackSpeed,
                            durationMs = durationMs,
                        )
                        interpolatedTimeMs.longValue = currentMs
                        val (targetIndex, offsetInsideStep) = filmstripScrollTarget(
                            currentMs, durationMs, stepMs, slotWidthPx,
                        )
                        listState.requestScrollToItem(targetIndex, offsetInsideStep)
                    }
                }
            }
        }

        LaunchedEffect(listState.isScrollInProgress, scrubState.isActive) {
            if (isPlaying && (listState.isScrollInProgress || scrubState.isActive)) {
                onPausePlayback()
            }
        }

        val effectiveTimeMsProvider: () -> Long = {
            when {
                scrubState.isActive && durationMs > 0L -> (scrubState.fraction * durationMs).toLong()
                isPlaying -> interpolatedTimeMs.longValue
                else -> currentScrollTimeMs
            }
        }

        val padHours = durationMs >= 3_600_000L
        // 片头/片尾标定既要求视频能定位到所在文件夹（设定按剧集保存），也要求时长足够长。
        val skipToolsAvailable = skipCalibrationAvailable && SkipTimeline.supportsCalibration(durationMs)

        val loopAccent = GyroPlayer.Tokens.timelineLoopAccent
        val skipAccent = GyroPlayer.Tokens.timelineSkipAccent

        val abLoopRange = if (abLoopASeconds >= 0 && abLoopBSeconds >= 0) {
            SkipRange((abLoopASeconds * 1000).toLong(), (abLoopBSeconds * 1000).toLong())
        } else {
            null
        }
        val displayedAb = abLoopRange
        val displayedIntro = skipIntroRange
        val displayedOutro = skipOutroRange

        // A/B 胶囊分别显示各自已设定的时间，只设了一端也能立刻看到读数。
        val abStartMs = displayedAb?.startMs
            ?: (abLoopASeconds * 1000).toLong().takeIf { abLoopASeconds >= 0 }
        val abEndMs = displayedAb?.endMs
            ?: (abLoopBSeconds * 1000).toLong().takeIf { abLoopBSeconds >= 0 }

        val timelineRanges = buildList {
            when (scrubState.rangeMode) {
                GalleryRangeMode.AB_LOOP -> {
                    displayedAb?.let {
                        add(GalleryTimelineRange(GalleryRangeIds.AB, it.startMs, it.endMs, loopAccent))
                    }
                }

                GalleryRangeMode.SKIP_INTRO -> {
                    displayedIntro?.let {
                        add(GalleryTimelineRange(GalleryRangeIds.INTRO, it.startMs, it.endMs, skipAccent))
                    }
                    skipOutroRange?.let {
                        add(
                            GalleryTimelineRange(
                                GalleryRangeIds.OUTRO, it.startMs, it.endMs, skipAccent,
                                highlighted = false,
                            ),
                        )
                    }
                }

                GalleryRangeMode.SKIP_OUTRO -> {
                    skipIntroRange?.let {
                        add(
                            GalleryTimelineRange(
                                GalleryRangeIds.INTRO, it.startMs, it.endMs, skipAccent,
                                highlighted = false,
                            ),
                        )
                    }
                    displayedOutro?.let {
                        add(GalleryTimelineRange(GalleryRangeIds.OUTRO, it.startMs, it.endMs, skipAccent))
                    }
                }

                null -> {
                    displayedAb?.let {
                        add(
                            GalleryTimelineRange(
                                GalleryRangeIds.AB, it.startMs, it.endMs, loopAccent,
                                highlighted = false,
                            ),
                        )
                    }
                    skipIntroRange?.let {
                        add(
                            GalleryTimelineRange(
                                GalleryRangeIds.INTRO, it.startMs, it.endMs, skipAccent,
                                highlighted = false,
                            ),
                        )
                    }
                    skipOutroRange?.let {
                        add(
                            GalleryTimelineRange(
                                GalleryRangeIds.OUTRO, it.startMs, it.endMs, skipAccent,
                                highlighted = false,
                            ),
                        )
                    }
                }
            }
        }

        val timelineMarkers = buildList {
            if ((scrubState.rangeMode == GalleryRangeMode.AB_LOOP || scrubState.rangeMode == null) &&
                displayedAb == null
            ) {
                abStartMs?.let { add(GalleryTimelineMarker(it, loopAccent)) }
                    ?: abEndMs?.let { add(GalleryTimelineMarker(it, loopAccent)) }
            }
        }

        LaunchedEffect(scrubState.rangeMode) {
            if (scrubState.isPreciseSeeking && durationMs > 0L) {
                val target = galleryModeAutoScrollTargetMs(
                    mode = scrubState.rangeMode,
                    currentTimeMs = effectiveTimeMsProvider(),
                    introRange = skipIntroRange,
                    outroRange = skipOutroRange,
                )
                if (target != null) {
                    val (targetIndex, offsetInsideStep) = filmstripScrollTarget(target, durationMs, stepMs, slotWidthPx)
                    listState.scrollToItem(targetIndex, offsetInsideStep)
                    scrubState.update((target.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f))
                    onPreciseSeek(target, false)
                }
            }
        }

        fun commitSkipEndpoint(kind: SkipSegmentKind, handle: RangeEndpoint, targetMs: Long) {
            val existing = if (kind == SkipSegmentKind.INTRO) skipIntroRange else skipOutroRange
            val sibling = if (kind == SkipSegmentKind.INTRO) skipOutroRange else skipIntroRange
            val (candStartMs, candEndMs) = SkipRangeResolver.resolveCandidateBounds(
                kind = kind,
                handle = handle,
                targetMs = targetMs,
                existing = existing,
                durationMs = durationMs,
            )
            // 领域约束（不许重叠、必须留出正片）仍由 SkipTimeline 兜底，画廊只负责「另一端粘在哪」。
            val clamped = SkipTimeline.clampRangeForBar(
                kind = kind,
                candidateStartMs = candStartMs,
                candidateEndMs = candEndMs,
                adjustStart = handle == RangeEndpoint.START,
                durationMs = durationMs,
                siblingRange = sibling,
            ) ?: return
            when (kind) {
                SkipSegmentKind.INTRO -> onSaveSkipCalibration(clamped, skipOutroRange)
                SkipSegmentKind.OUTRO -> onSaveSkipCalibration(skipIntroRange, clamped)
            }
        }

        // 滑动胶卷条时派发精准 Seek 事件给业务层统一调度（速度自适应抑制 + 停稳精准 Seek）。
        // 时间轴抬手也走这条路径，因此同一个位置只会真正 seek 一次（ViewModel 内按帧去重）。
        LaunchedEffect(currentScrollTimeMs, listState.isScrollInProgress, hasLaidOutItems, isPlaying) {
            if (!isPlaying && !scrubState.isActive && hasLaidOutItems && durationMs > 0L) {
                val frac = (currentScrollTimeMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                scrubState.update(frac)
                onPreciseSeek(currentScrollTimeMs, listState.isScrollInProgress)
            }
        }

        val activeFilmstripRange = timelineRanges.firstOrNull { it.highlighted }
        val activeFilmstripMarker = timelineMarkers.firstOrNull()

        Box(modifier = Modifier.fillMaxSize()) {
            GalleryTopBar(
                mode = scrubState.rangeMode,
                onSelectMode = { scrubState.selectRangeMode(it) },
                skipEnabled = skipToolsAvailable,
                abConfigured = abLoopASeconds >= 0 || abLoopBSeconds >= 0,
                skipIntroCalibrated = skipIntroCalibrated,
                skipOutroCalibrated = skipOutroCalibrated,
                onScreenshot = onScreenshot,
                onDismiss = currentOnDismiss,
                windowLayout = windowLayout,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .animateEnterExit(
                        enter = slideInVertically(animationSpec = tween(200)) { -it },
                        exit = slideOutVertically(animationSpec = tween(140, easing = FastOutLinearInEasing)) { -it },
                    ),
            )

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .animateEnterExit(
                        enter = slideInVertically(animationSpec = tween(220)) { it },
                        exit = slideOutVertically(animationSpec = tween(140, easing = FastOutLinearInEasing)) { it },
                    )
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.50f),
                                Color.Black.copy(alpha = 0.85f)
                            )
                        )
                    )
                    .pointerInput(Unit) {
                        var totalDragY = 0f
                        detectVerticalDragGestures(
                            onDragStart = { totalDragY = 0f },
                            onVerticalDrag = { change, dragAmount ->
                                totalDragY += dragAmount
                                // 在胶卷面板上向下滑动超过阈值时收起微调面板
                                if (totalDragY >= pullDownThresholdPx) {
                                    change.consume()
                                    totalDragY = 0f
                                    currentOnDismiss()
                                }
                            }
                        )
                    }
                    .then(
                        if (effectiveIsLandscape) {
                            Modifier
                                .navigationBarsPadding()
                                .padding(bottom = 20.dp)
                        } else {
                            Modifier
                                .displayCutoutPadding()
                                .navigationBarsPadding()
                                .padding(bottom = 32.dp)
                        }
                    )
            ) {
                val tokens = GyroPlayer.Tokens
                val barHorizontalPadding = if (effectiveIsLandscape) landscapeHorizontalInset + 14.dp else 14.dp

                // 1. 信息行（固定稳定）：左播放试听（左对齐 barHorizontalPadding）+ 时间码，右章节名
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 32.dp)
                        .padding(horizontal = barHorizontalPadding, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 26.dp, height = 32.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = onTogglePlayPause,
                            ),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Icon(
                            imageVector = if (isPlaying) GyroIcons.Pause else GyroIcons.Play,
                            contentDescription = stringResource(
                                if (isPlaying) R.string.cd_pause else R.string.cd_play
                            ),
                            tint = tokens.ink,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    GalleryTimecodeText(
                        effectiveTimeMsProvider = effectiveTimeMsProvider,
                        durationMs = durationMs,
                        padHours = padHours,
                        tokens = tokens,
                    )

                    GalleryChapterText(
                        chapters = chapters,
                        effectiveTimeMsProvider = effectiveTimeMsProvider,
                        isScrubbingProvider = { listState.isScrollInProgress || scrubState.isActive },
                        tokens = tokens,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp),
                    )
                }

                // 2. 区间操作行（仅在选中 A-B / 片头尾 时展开，不与时间码挤在同一行）
                val activeRangeMode = scrubState.rangeMode
                AnimatedVisibility(
                    visible = activeRangeMode != null,
                    enter = fadeIn(animationSpec = tween(150)) + expandVertically(animationSpec = tween(180)),
                    exit = fadeOut(animationSpec = tween(110)) + shrinkVertically(animationSpec = tween(160)),
                ) {
                    val mode = activeRangeMode ?: return@AnimatedVisibility
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = barHorizontalPadding)
                            .padding(top = 4.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (mode == GalleryRangeMode.SKIP_INTRO || mode == GalleryRangeMode.SKIP_OUTRO) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = tokens.hudFill,
                                border = BorderStroke(0.5.dp, tokens.hudBorder),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    GallerySegmentTab(
                                        label = stringResource(PlayerR.string.gallery_tool_intro),
                                        selected = mode == GalleryRangeMode.SKIP_INTRO,
                                        configured = skipIntroCalibrated,
                                        accent = skipAccent,
                                        onClick = { scrubState.selectRangeMode(GalleryRangeMode.SKIP_INTRO) },
                                    )
                                    GallerySegmentTab(
                                        label = stringResource(PlayerR.string.gallery_tool_outro),
                                        selected = mode == GalleryRangeMode.SKIP_OUTRO,
                                        configured = skipOutroCalibrated,
                                        accent = skipAccent,
                                        onClick = { scrubState.selectRangeMode(GalleryRangeMode.SKIP_OUTRO) },
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        when (mode) {
                            GalleryRangeMode.AB_LOOP -> GalleryRangeActionRow(
                                startText = abStartMs?.let { "A " + formatDuration(it, padHours = padHours) }
                                    ?: stringResource(R.string.ab_loop_set_a),
                                startActive = abLoopASeconds >= 0,
                                onSetStart = { onSetAbLoopA(effectiveTimeMsProvider()) },
                                endText = abEndMs?.let { "B " + formatDuration(it, padHours = padHours) }
                                    ?: stringResource(R.string.ab_loop_set_b),
                                endActive = abLoopBSeconds >= 0,
                                onSetEnd = { onSetAbLoopB(effectiveTimeMsProvider()) },
                                accent = loopAccent,
                                clearLabel = if (abLoopASeconds >= 0 || abLoopBSeconds >= 0) {
                                    stringResource(R.string.ab_loop_clear)
                                } else {
                                    null
                                },
                                onClear = onClearAbLoop.takeIf { abLoopASeconds >= 0 || abLoopBSeconds >= 0 },
                            )

                            GalleryRangeMode.SKIP_INTRO -> GalleryRangeActionRow(
                                startText = displayedIntro?.startMs?.let { formatDuration(it, padHours = padHours) }
                                    ?: stringResource(PlayerR.string.skip_point_start),
                                startActive = displayedIntro != null,
                                onSetStart = {
                                    commitSkipEndpoint(SkipSegmentKind.INTRO, RangeEndpoint.START, effectiveTimeMsProvider())
                                },
                                endText = displayedIntro?.endMs?.let { formatDuration(it, padHours = padHours) }
                                    ?: stringResource(PlayerR.string.skip_point_end),
                                endActive = displayedIntro != null,
                                onSetEnd = {
                                    commitSkipEndpoint(SkipSegmentKind.INTRO, RangeEndpoint.END, effectiveTimeMsProvider())
                                },
                                accent = skipAccent,
                                clearLabel = if (skipIntroCalibrated) {
                                    stringResource(PlayerR.string.sheet_action_clear)
                                } else {
                                    null
                                },
                                onClear = ({ onSaveSkipCalibration(null, skipOutroRange) })
                                    .takeIf { skipIntroCalibrated },
                            )

                            GalleryRangeMode.SKIP_OUTRO -> GalleryRangeActionRow(
                                startText = displayedOutro?.startMs?.let { formatDuration(it, padHours = padHours) }
                                    ?: stringResource(PlayerR.string.skip_point_start),
                                startActive = displayedOutro != null,
                                onSetStart = {
                                    commitSkipEndpoint(SkipSegmentKind.OUTRO, RangeEndpoint.START, effectiveTimeMsProvider())
                                },
                                endText = displayedOutro?.endMs?.let { formatDuration(it, padHours = padHours) }
                                    ?: stringResource(PlayerR.string.skip_point_end),
                                endActive = displayedOutro != null,
                                onSetEnd = {
                                    commitSkipEndpoint(SkipSegmentKind.OUTRO, RangeEndpoint.END, effectiveTimeMsProvider())
                                },
                                accent = skipAccent,
                                clearLabel = if (skipOutroCalibrated) {
                                    stringResource(PlayerR.string.sheet_action_clear)
                                } else {
                                    null
                                },
                                onClear = ({ onSaveSkipCalibration(skipIntroRange, null) })
                                    .takeIf { skipOutroCalibrated },
                            )
                        }
                    }
                }

                // 3. 区间时间轴（与上方行统一边距，高频状态仅在绘制阶段读取）
                GalleryRangeTimeline(
                    durationMs = durationMs,
                    playheadMsProvider = effectiveTimeMsProvider,
                    bufferedMsProvider = bufferedPosMsProvider,
                    ranges = timelineRanges,
                    scrubState = scrubState,
                    markers = timelineMarkers,
                    chapters = chapters,
                    enabled = durationMs > 0L,
                    onSeekFraction = { frac ->
                        if (durationMs > 0L) {
                            onPreciseSeek((frac * durationMs).toLong(), false)
                        }
                        if (durationMs > 0L) {
                            val targetMs = (frac * durationMs).toLong()
                            val (targetIndex, offsetInsideStep) = filmstripScrollTarget(targetMs, durationMs, stepMs, slotWidthPx)
                            coroutineScope.launch {
                                listState.scrollToItem(targetIndex, offsetInsideStep)
                            }
                        }
                    },
                    modifier = Modifier.padding(horizontal = barHorizontalPadding),
                )

                // 3. 连续无缝缩略图胶卷带：全宽平铺到屏幕边缘 + 区间聚光指示 + 中心细针游标
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(itemHeightDp),
                    contentAlignment = Alignment.Center
                ) {
                    val contentPaddingHorizontal = (maxWidth / 2f).coerceAtLeast(0.dp)
                    LazyRow(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = contentPaddingHorizontal),
                        horizontalArrangement = Arrangement.spacedBy(0.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        items(count = totalSteps, key = { it }) { idx ->
                            val itemTimeMs = (idx.toLong() * stepMs).coerceIn(0L, durationMs.coerceAtLeast(0L))
                            val slotFraction = filmstripSlotFraction(idx, durationMs, stepMs)
                            val slotActualWidthDp = (itemWidthDp * slotFraction).coerceAtLeast(1.dp)

                            if (framePreviewAvailable) {
                                FilmstripThumbnailCard(
                                    timeMs = itemTimeMs,
                                    fallbackBitmap = fallbackBitmap,
                                    slotWidth = slotActualWidthDp,
                                    fullImageWidth = itemWidthDp,
                                    cardHeight = itemHeightDp,
                                    loadThumbnail = loadThumbnail,
                                )
                            } else {
                                TimeRulerCard(
                                    timeMs = itemTimeMs,
                                    durationMs = durationMs,
                                    cardWidth = slotActualWidthDp,
                                    cardHeight = itemHeightDp,
                                )
                            }
                        }
                    }

                    GalleryFilmstripTrimOverlay(
                        range = activeFilmstripRange,
                        marker = activeFilmstripMarker,
                        centerTimeMsProvider = effectiveTimeMsProvider,
                        stepMs = stepMs,
                        slotWidthPx = slotWidthPx,
                    )

                    // 中心高亮标尺指针线：圆润纯白细针 + 柔和阴影，高对比同时不显生硬
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color.White,
                        border = BorderStroke(0.5.dp, Color.Black.copy(alpha = 0.18f)),
                        shadowElevation = 4.dp,
                        modifier = Modifier
                            .width(3.dp)
                            .height(itemHeightDp + 8.dp),
                    ) {}
                }
            }
        }
    }
}

/**
 * Degraded stand-in for the filmstrip: ticks sit on each slot's left boundary so time matches
 * the center cursor line pixel-for-pixel.
 */
@Composable
private fun TimeRulerCard(
    timeMs: Long,
    durationMs: Long,
    cardWidth: Dp,
    cardHeight: Dp,
) {
    Box(
        modifier = Modifier.size(width = cardWidth, height = cardHeight)
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .align(Alignment.CenterStart),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(14.dp)
                    .background(Color.White.copy(alpha = 0.50f))
            )
            if (cardWidth >= 34.dp) {
                Spacer(modifier = Modifier.width(3.dp))
                Text(
                    text = formatDuration(timeMs, padHours = durationMs >= 3600_000L),
                    fontSize = 9.sp,
                    color = Color.White.copy(alpha = 0.78f),
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * 胶卷单张缩略图展示卡片：尾段不足完整步长时按比例裁切右侧，避免最后一帧横向挤压失真。
 */
@Composable
private fun FilmstripThumbnailCard(
    timeMs: Long,
    fallbackBitmap: Bitmap?,
    slotWidth: Dp,
    fullImageWidth: Dp,
    cardHeight: Dp = 70.dp,
    loadThumbnail: (suspend (timeMs: Long) -> Bitmap?)?,
) {
    val frameBitmap by produceState<Bitmap?>(initialValue = fallbackBitmap, key1 = timeMs, key2 = loadThumbnail) {
        if (loadThumbnail != null) {
            value = loadThumbnail(timeMs) ?: fallbackBitmap
        }
    }

    Box(
        modifier = Modifier
            .size(width = slotWidth, height = cardHeight)
            .clipToBounds()
            .background(Color.Black),
        contentAlignment = Alignment.CenterStart,
    ) {
        val bitmap = frameBitmap
        if (bitmap != null) {
            val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
            Image(
                bitmap = imageBitmap,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .requiredWidth(fullImageWidth)
                    .height(cardHeight)
            )
        } else {
            Box(
                modifier = Modifier
                    .requiredWidth(fullImageWidth)
                    .height(cardHeight)
                    .background(Color(0xFF1A1A1D)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = GyroIcons.Movie,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.35f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/**
 * 叶子级时间码展示：按整秒派生，避免 60/120fps 播放插值或拖动时每帧重组外层面板。
 */
@Composable
private fun GalleryTimecodeText(
    effectiveTimeMsProvider: () -> Long,
    durationMs: Long,
    padHours: Boolean,
    tokens: GyroPlayerTokens,
) {
    val currentSecond by remember(effectiveTimeMsProvider) {
        derivedStateOf { (effectiveTimeMsProvider() / 1_000L).coerceAtLeast(0L) }
    }
    val formattedDuration = remember(durationMs, padHours) {
        " / " + formatDuration(durationMs, padHours = padHours)
    }

    Text(
        text = formatDuration(currentSecond * 1_000L, padHours = padHours),
        style = TextStyle(
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = tokens.ink,
            fontFeatureSettings = "tnum",
            shadow = Shadow(color = Color.Black, blurRadius = 6f),
        ),
        maxLines = 1,
        softWrap = false,
    )
    Text(
        text = formattedDuration,
        style = TextStyle(
            fontSize = 13.sp,
            fontWeight = FontWeight.Normal,
            color = tokens.inkSecondary,
            fontFeatureSettings = "tnum",
            shadow = Shadow(color = Color.Black, blurRadius = 6f),
        ),
        maxLines = 1,
        softWrap = false,
    )
}

/**
 * 叶子级章节标题与触觉反馈：仅在跨章节时重组自身并触发一次轻震动。
 */
@Composable
private fun GalleryChapterText(
    chapters: List<ChapterInfo>,
    effectiveTimeMsProvider: () -> Long,
    isScrubbingProvider: () -> Boolean,
    tokens: GyroPlayerTokens,
    modifier: Modifier = Modifier,
) {
    val activeChapter by remember(chapters, effectiveTimeMsProvider) {
        derivedStateOf {
            val timeMs = effectiveTimeMsProvider()
            chapters.lastOrNull { it.timeMs <= timeMs }
        }
    }
    val chapterHaptics = rememberChapterHaptics()
    var lastChapterTimeMs by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(activeChapter?.timeMs) {
        val nextChapterTime = activeChapter?.timeMs
        if (lastChapterTimeMs != null && nextChapterTime != lastChapterTimeMs && isScrubbingProvider()) {
            chapterHaptics.tick()
        }
        lastChapterTimeMs = nextChapterTime
    }

    val chapter = activeChapter
    if (chapter != null) {
        Text(
            text = chapter.title,
            style = TextStyle(
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = tokens.inkSecondary,
                shadow = Shadow(color = Color.Black, blurRadius = 4f),
            ),
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier,
        )
    } else {
        Spacer(modifier = modifier)
    }
}

/** 时间轴区段标识。 */
private object GalleryRangeIds {
    const val AB = "ab"
    const val INTRO = "intro"
    const val OUTRO = "outro"
}
