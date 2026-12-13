package dev.gyro.feature.player.component

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroPlayer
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
import kotlinx.coroutines.launch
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
        // Read the high-frequency clocks here, inside the panel's own composition scope: while the
        // panel is hidden its content is not composed, so stable playback no longer invalidates
        // PlayerControlsOverlay every time the position/buffer flows tick.
        val durationMs = durationMsProvider()
        val bufferedPosMs = bufferedPosMsProvider()
        val currentTimeMs = if (scrubState.isActive && durationMs > 0L) {
            (scrubState.fraction * durationMs).toLong()
        } else {
            timePosMsProvider()
        }
        val coroutineScope = rememberCoroutineScope()
        val currentOnDismiss by rememberUpdatedState(onDismiss)
        val pullDownThresholdPx = with(LocalDensity.current) { 36.dp.toPx() }
        val effectiveIsLandscape = windowLayout.isLandscape
        val landscapeHorizontalInset = windowLayout.landscapeHorizontalInset

        // 关键帧自适应分档：契合常规视频 3~5s 关键帧间隔，大幅减少相同重复帧并实现极速渲染
        val stepMs = remember(durationMs) { filmstripStepMs(durationMs) }
        val totalSteps = remember(durationMs, stepMs) { filmstripStepCount(durationMs, stepMs) }

        val itemHeightDp = 70.dp
        val effectiveAspect = if (videoAspectRatio > 0f) videoAspectRatio.coerceIn(0.5f, 2.5f) else (16f / 9f)
        val itemWidthDp = (itemHeightDp.value * effectiveAspect).dp
        val slotWidthPx = with(LocalDensity.current) { itemWidthDp.toPx() }

        val (initialIndex, initialOffset) = remember(durationMs, stepMs, slotWidthPx) {
            filmstripScrollTarget(currentTimeMs, durationMs, stepMs, slotWidthPx)
        }
        val listState = rememberLazyListState(
            initialFirstVisibleItemIndex = initialIndex,
            initialFirstVisibleItemScrollOffset = initialOffset
        )

        // 首次进入精准微调时，滚动对齐至当前播放位置
        LaunchedEffect(scrubState.isPreciseSeeking, durationMs) {
            if (scrubState.isPreciseSeeking && durationMs > 0L) {
                val (targetIndex, offsetInsideStep) = filmstripScrollTarget(currentTimeMs, durationMs, stepMs, slotWidthPx)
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
                    currentTimeMs.coerceIn(0L, durationMs.coerceAtLeast(0L))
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

        // 拖动手柄时的本地预览：只在松手时提交，避免每帧都写状态或落库。
        var dragPreview by remember { mutableStateOf<GalleryRangePreview?>(null) }

        // 面板当前生效的展示时间：
        // - 拖动手柄时优先显示手柄所在时间（主画面与胶卷同步跟随）
        // - 拖动上方进度条时由 scrubState.fraction 驱动
        // - 滑动或静止在胶卷时由胶卷当前对齐的中心时间 currentScrollTimeMs 驱动
        val effectiveTimeMs = when {
            dragPreview != null -> dragPreview!!.activeHandleMs
            scrubState.isActive && durationMs > 0L -> (scrubState.fraction * durationMs).toLong()
            else -> currentScrollTimeMs
        }

        val activeChapter = remember(chapters, effectiveTimeMs) {
            chapters.lastOrNull { it.timeMs <= effectiveTimeMs }
        }
        val chapterHaptics = rememberChapterHaptics()
        var lastChapterTimeMs by remember { mutableStateOf<Long?>(null) }
        LaunchedEffect(activeChapter?.timeMs) {
            val nextChapterTime = activeChapter?.timeMs
            if (lastChapterTimeMs != null && nextChapterTime != lastChapterTimeMs &&
                (listState.isScrollInProgress || scrubState.isActive)
            ) {
                chapterHaptics.tick()
            }
            lastChapterTimeMs = nextChapterTime
        }

        val padHours = durationMs >= 3_600_000L
        // 片头/片尾标定既要求视频能定位到所在文件夹（设定按剧集保存），也要求时长足够长。
        val skipToolsAvailable = skipCalibrationAvailable && SkipTimeline.supportsCalibration(durationMs)

        val loopAccent = GyroPlayer.Tokens.timelineLoopAccent
        val skipAccent = GyroPlayer.Tokens.timelineSkipAccent

        fun previewed(id: String, range: SkipRange?): SkipRange? =
            dragPreview?.takeIf { it.id == id }?.let { SkipRange(it.startMs, it.endMs) } ?: range

        val abLoopRange = if (abLoopASeconds >= 0 && abLoopBSeconds >= 0) {
            SkipRange((abLoopASeconds * 1000).toLong(), (abLoopBSeconds * 1000).toLong())
        } else {
            null
        }
        val displayedAb = previewed(GalleryRangeIds.AB, abLoopRange)
        val displayedIntro = previewed(GalleryRangeIds.INTRO, skipIntroRange)
        val displayedOutro = previewed(GalleryRangeIds.OUTRO, skipOutroRange)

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
                                editable = false,
                            ),
                        )
                    }
                }

                GalleryRangeMode.SKIP_OUTRO -> {
                    skipIntroRange?.let {
                        add(
                            GalleryTimelineRange(
                                GalleryRangeIds.INTRO, it.startMs, it.endMs, skipAccent,
                                editable = false,
                            ),
                        )
                    }
                    displayedOutro?.let {
                        add(GalleryTimelineRange(GalleryRangeIds.OUTRO, it.startMs, it.endMs, skipAccent))
                    }
                }

                null -> Unit
            }
        }

        val timelineMarkers = buildList {
            if (scrubState.rangeMode == GalleryRangeMode.AB_LOOP && displayedAb == null) {
                abStartMs?.let { add(GalleryTimelineMarker(it, loopAccent)) }
                    ?: abEndMs?.let { add(GalleryTimelineMarker(it, loopAccent)) }
            }
        }

        LaunchedEffect(scrubState.rangeMode) {
            if (scrubState.isPreciseSeeking && durationMs > 0L) {
                val target = galleryModeAutoScrollTargetMs(
                    mode = scrubState.rangeMode,
                    currentTimeMs = effectiveTimeMs,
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

        fun syncHandlePreview(targetMs: Long, committed: Boolean, syncFilmstripScroll: Boolean) {
            if (durationMs > 0L && syncFilmstripScroll) {
                val (targetIndex, offsetInsideStep) = filmstripScrollTarget(targetMs, durationMs, stepMs, slotWidthPx)
                coroutineScope.launch {
                    listState.scrollToItem(targetIndex, offsetInsideStep)
                }
                scrubState.update((targetMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f))
            }
            // 粗调进度条手柄 & 无缩略图网络流只在松手时 seek 一次，避免拖动过程中反复中断缓冲
            if (syncFilmstripScroll || !framePreviewAvailable) {
                if (committed) {
                    onPreciseSeek(targetMs, false)
                }
            } else {
                onPreciseSeek(targetMs, !committed)
            }
        }

        fun dragAbEndpoint(
            endpoint: RangeEndpoint,
            targetMs: Long,
            committed: Boolean,
            syncFilmstripScroll: Boolean,
        ) {
            val base = displayedAb ?: return
            val maxStart = (base.endMs - AB_MIN_SPAN_MS).coerceAtLeast(0L)
            val minEnd = (base.startMs + AB_MIN_SPAN_MS).coerceAtMost(durationMs)
            val (start, end) = if (endpoint == RangeEndpoint.START) {
                targetMs.coerceIn(0L, maxStart) to base.endMs
            } else {
                base.startMs to targetMs.coerceIn(minEnd, durationMs)
            }
            val handlePosMs = if (endpoint == RangeEndpoint.START) start else end
            dragPreview = GalleryRangePreview(GalleryRangeIds.AB, start, end, activeHandleMs = handlePosMs)
            syncHandlePreview(handlePosMs, committed, syncFilmstripScroll)
            if (committed) {
                onSetAbLoopA(start)
                onSetAbLoopB(end)
                dragPreview = null
            }
        }

        fun dragSkipEndpoint(
            kind: SkipSegmentKind,
            endpoint: RangeEndpoint,
            targetMs: Long,
            committed: Boolean,
            syncFilmstripScroll: Boolean,
        ) {
            val existing = if (kind == SkipSegmentKind.INTRO) displayedIntro else displayedOutro
            if (existing == null) return
            val sibling = if (kind == SkipSegmentKind.INTRO) skipOutroRange else skipIntroRange
            val (candStartMs, candEndMs) = SkipRangeResolver.resolveCandidateBounds(
                kind = kind,
                handle = endpoint,
                targetMs = targetMs,
                existing = existing,
                durationMs = durationMs,
            )
            val clamped = SkipTimeline.clampRangeForBar(
                kind = kind,
                candidateStartMs = candStartMs,
                candidateEndMs = candEndMs,
                adjustStart = endpoint == RangeEndpoint.START,
                durationMs = durationMs,
                siblingRange = sibling,
            ) ?: return
            val id = if (kind == SkipSegmentKind.INTRO) GalleryRangeIds.INTRO else GalleryRangeIds.OUTRO
            val handlePosMs = if (endpoint == RangeEndpoint.START) clamped.startMs else clamped.endMs
            dragPreview = GalleryRangePreview(id, clamped.startMs, clamped.endMs, activeHandleMs = handlePosMs)
            syncHandlePreview(handlePosMs, committed, syncFilmstripScroll)
            if (committed) {
                if (kind == SkipSegmentKind.INTRO) {
                    onSaveSkipCalibration(clamped, skipOutroRange)
                } else {
                    onSaveSkipCalibration(skipIntroRange, clamped)
                }
                dragPreview = null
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
        LaunchedEffect(currentScrollTimeMs, listState.isScrollInProgress, hasLaidOutItems, dragPreview) {
            if (!scrubState.isActive && dragPreview == null && hasLaidOutItems && durationMs > 0L) {
                val frac = (currentScrollTimeMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                scrubState.update(frac)
                onPreciseSeek(currentScrollTimeMs, listState.isScrollInProgress)
            }
        }

        val activeFilmstripRange = timelineRanges.firstOrNull { it.editable }
        val activeFilmstripMarker = timelineMarkers.firstOrNull()
        val filmstripCenterTimeMs = if (scrubState.isActive && durationMs > 0L) {
            (scrubState.fraction * durationMs).toLong()
        } else {
            currentScrollTimeMs
        }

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
                                .padding(horizontal = landscapeHorizontalInset)
                                .padding(bottom = LandscapeBottomBarBottomPadding)
                        } else {
                            Modifier
                                .displayCutoutPadding()
                                .padding(bottom = PortraitBarBottomPadding)
                        }
                    )
            ) {
                val tokens = GyroPlayer.Tokens
                // 1. 恒高信息/操作行：默认态时间码居中对齐中轴线，进入区间编辑时平滑过渡为左时间码 + 右操作胶囊
                AnimatedContent(
                    targetState = scrubState.rangeMode,
                    transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(110)) },
                    label = "gallery_info_row",
                ) { activeMode ->
                    if (activeMode == null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 34.dp)
                                .padding(horizontal = 16.dp, vertical = 2.dp),
                        ) {
                            if (activeChapter != null) {
                                Text(
                                    text = activeChapter.title,
                                    style = TextStyle(
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = tokens.inkSecondary,
                                        shadow = Shadow(color = Color.Black, blurRadius = 4f),
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .align(Alignment.CenterStart)
                                        .fillMaxWidth(0.32f),
                                )
                            }
                            Row(
                                modifier = Modifier.align(Alignment.Center),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = formatDuration(effectiveTimeMs, padHours = padHours),
                                    style = TextStyle(
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = tokens.ink,
                                        fontFeatureSettings = "tnum",
                                        shadow = Shadow(color = Color.Black, blurRadius = 6f),
                                    ),
                                )
                                Text(
                                    text = " / " + formatDuration(durationMs, padHours = padHours),
                                    style = TextStyle(
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Normal,
                                        color = tokens.inkSecondary,
                                        fontFeatureSettings = "tnum",
                                        shadow = Shadow(color = Color.Black, blurRadius = 6f),
                                    ),
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 34.dp)
                                .padding(horizontal = 16.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = formatDuration(effectiveTimeMs, padHours = padHours),
                                style = TextStyle(
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = tokens.ink,
                                    fontFeatureSettings = "tnum",
                                    shadow = Shadow(color = Color.Black, blurRadius = 6f),
                                ),
                            )
                            Text(
                                text = " / " + formatDuration(durationMs, padHours = padHours),
                                style = TextStyle(
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Normal,
                                    color = tokens.inkSecondary,
                                    fontFeatureSettings = "tnum",
                                    shadow = Shadow(color = Color.Black, blurRadius = 6f),
                                ),
                            )

                            Spacer(modifier = Modifier.weight(1f))

                            when (activeMode) {
                                GalleryRangeMode.AB_LOOP -> GalleryRangeActionRow(
                                    startText = abStartMs?.let { "A " + formatDuration(it, padHours = padHours) }
                                        ?: stringResource(R.string.ab_loop_set_a),
                                    startActive = abLoopASeconds >= 0,
                                    onSetStart = { onSetAbLoopA(effectiveTimeMs) },
                                    endText = abEndMs?.let { "B " + formatDuration(it, padHours = padHours) }
                                        ?: stringResource(R.string.ab_loop_set_b),
                                    endActive = abLoopBSeconds >= 0,
                                    onSetEnd = { onSetAbLoopB(effectiveTimeMs) },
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
                                        commitSkipEndpoint(SkipSegmentKind.INTRO, RangeEndpoint.START, effectiveTimeMs)
                                    },
                                    endText = displayedIntro?.endMs?.let { formatDuration(it, padHours = padHours) }
                                        ?: stringResource(PlayerR.string.skip_point_end),
                                    endActive = displayedIntro != null,
                                    onSetEnd = {
                                        commitSkipEndpoint(SkipSegmentKind.INTRO, RangeEndpoint.END, effectiveTimeMs)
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
                                        commitSkipEndpoint(SkipSegmentKind.OUTRO, RangeEndpoint.START, effectiveTimeMs)
                                    },
                                    endText = displayedOutro?.endMs?.let { formatDuration(it, padHours = padHours) }
                                        ?: stringResource(PlayerR.string.skip_point_end),
                                    endActive = displayedOutro != null,
                                    onSetEnd = {
                                        commitSkipEndpoint(SkipSegmentKind.OUTRO, RangeEndpoint.END, effectiveTimeMs)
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
                }

                // 2. 区间时间轴紧贴胶卷
                GalleryRangeTimeline(
                    durationMs = durationMs,
                    playheadMs = effectiveTimeMs,
                    bufferedMs = bufferedPosMs,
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
                    onEndpointDrag = { id, endpoint, targetMs, committed ->
                        when (id) {
                            GalleryRangeIds.AB ->
                                dragAbEndpoint(endpoint, targetMs, committed, syncFilmstripScroll = true)
                            GalleryRangeIds.INTRO ->
                                dragSkipEndpoint(
                                    SkipSegmentKind.INTRO, endpoint, targetMs, committed,
                                    syncFilmstripScroll = true,
                                )
                            GalleryRangeIds.OUTRO ->
                                dragSkipEndpoint(
                                    SkipSegmentKind.OUTRO, endpoint, targetMs, committed,
                                    syncFilmstripScroll = true,
                                )
                        }
                    },
                    modifier = Modifier.padding(horizontal = 14.dp),
                )

                // 3. 连续无缝缩略图胶卷带：圆角暗槽 + 左右边缘渐隐 + 剪辑式包裹框 + 取景器指针
                val trayShape = RoundedCornerShape(10.dp)
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .height(itemHeightDp)
                        .clip(trayShape)
                        .background(Color.Black.copy(alpha = 0.65f))
                        .border(BorderStroke(0.5.dp, tokens.hudBorder), trayShape),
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
                        items(totalSteps) { idx ->
                            val itemTimeMs = (idx.toLong() * stepMs).coerceIn(0L, durationMs.coerceAtLeast(0L))
                            val slotFraction = filmstripSlotFraction(idx, durationMs, stepMs)
                            val slotActualWidthDp = (itemWidthDp * slotFraction).coerceAtLeast(1.dp)

                            val onItemClick = {
                                coroutineScope.launch {
                                    listState.scrollToItem(idx, 0)
                                }
                                onPreciseSeek(itemTimeMs, false)
                            }
                            if (framePreviewAvailable) {
                                FilmstripThumbnailCard(
                                    timeMs = itemTimeMs,
                                    fallbackBitmap = fallbackBitmap,
                                    slotWidth = slotActualWidthDp,
                                    fullImageWidth = itemWidthDp,
                                    cardHeight = itemHeightDp,
                                    loadThumbnail = loadThumbnail,
                                    onClick = onItemClick
                                )
                            } else {
                                TimeRulerCard(
                                    timeMs = itemTimeMs,
                                    durationMs = durationMs,
                                    cardWidth = slotActualWidthDp,
                                    cardHeight = itemHeightDp,
                                    onClick = onItemClick
                                )
                            }
                        }
                    }

                    // 左右边缘渐隐：缩略图从两侧柔和滑入滑出
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .width(24.dp)
                            .fillMaxHeight()
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                                )
                            )
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(24.dp)
                            .fillMaxHeight()
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))
                                )
                            )
                    )

                    val viewportWidthPx = with(LocalDensity.current) { maxWidth.toPx() }
                    GalleryFilmstripTrimOverlay(
                        range = activeFilmstripRange,
                        marker = activeFilmstripMarker,
                        filmstripCenterTimeMs = filmstripCenterTimeMs,
                        stepMs = stepMs,
                        slotWidthPx = slotWidthPx,
                        viewportWidthPx = viewportWidthPx,
                        durationMs = durationMs,
                        padHours = padHours,
                        onEndpointDrag = { id, endpoint, targetMs, committed ->
                            when (id) {
                                GalleryRangeIds.AB ->
                                    dragAbEndpoint(endpoint, targetMs, committed, syncFilmstripScroll = false)
                                GalleryRangeIds.INTRO ->
                                    dragSkipEndpoint(
                                        SkipSegmentKind.INTRO, endpoint, targetMs, committed,
                                        syncFilmstripScroll = false,
                                    )
                                GalleryRangeIds.OUTRO ->
                                    dragSkipEndpoint(
                                        SkipSegmentKind.OUTRO, endpoint, targetMs, committed,
                                        syncFilmstripScroll = false,
                                    )
                            }
                        },
                    )

                    // 取景器风格中心游标：暗色外晕 + 白色细针 + 顶部小倒三角指示帽
                    Canvas(
                        modifier = Modifier
                            .width(12.dp)
                            .height(itemHeightDp)
                    ) {
                        val cx = size.width / 2f
                        drawLine(
                            color = Color.Black.copy(alpha = 0.55f),
                            start = Offset(cx, 0f),
                            end = Offset(cx, size.height),
                            strokeWidth = 4.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                        drawLine(
                            color = Color.White,
                            start = Offset(cx, 0f),
                            end = Offset(cx, size.height),
                            strokeWidth = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                        val capHalfW = 4.dp.toPx()
                        val capH = 5.dp.toPx()
                        val capPath = Path().apply {
                            moveTo(cx - capHalfW, 0f)
                            lineTo(cx + capHalfW, 0f)
                            lineTo(cx, capH)
                            close()
                        }
                        drawPath(
                            path = capPath,
                            color = Color.Black.copy(alpha = 0.55f),
                            style = Stroke(width = 2.dp.toPx()),
                        )
                        drawPath(path = capPath, color = Color.White)
                    }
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
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(width = cardWidth, height = cardHeight)
            .clickable(onClick = onClick)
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
    onClick: () -> Unit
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
            .background(Color.Black)
            .clickable(onClick = onClick),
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

/** A-B 区间的硬下限，和引擎侧“区间至少 0.5 秒”的校验保持一致。 */
private const val AB_MIN_SPAN_MS = 500L

/** 时间轴手柄回调里的区段标识。 */
private object GalleryRangeIds {
    const val AB = "ab"
    const val INTRO = "intro"
    const val OUTRO = "outro"
}

/** 拖动中的本地区间预览；松手提交后清空。 */
private data class GalleryRangePreview(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val activeHandleMs: Long,
)
