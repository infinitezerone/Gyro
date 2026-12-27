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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

/**
 * YouTube 风格精准选帧胶片微调面板 (PreciseSeekingPanel)
 *
 * 纯声明式 Compose UI 组件：
 * - 绝不在此处执行 I/O、解码、节流计时或句柄创建，纯粹只响应状态并派发用户事件；
 * - 拖动进度条或滑动缩略图胶卷时，派发 [onPreciseSeek] 事件给 `PlayerScrubState` 节流调度；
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
    rangeState: GalleryRangeState,
    actions: GalleryPanelActions,
    modifier: Modifier = Modifier,
    peekThumbnail: ((timeMs: Long) -> Bitmap?)? = null,
    loadThumbnail: (suspend (timeMs: Long) -> Bitmap?)? = null,
    framePreviewAvailable: Boolean = true,
    videoAspectRatio: Float = 16f / 9f,
    isPlaying: Boolean = false,
    playbackSpeed: Float = 1.0f,
    windowLayout: PlayerWindowLayout = rememberPlayerWindowLayout(),
) {
    // The panel has no close button: a pull-down on the scrub bar closes it, and back should do the
    // same instead of leaving the player.
    BackHandler(enabled = scrubState.isPreciseSeeking) { actions.onDismiss() }

    AnimatedVisibility(
        visible = scrubState.isPreciseSeeking,
        enter = fadeIn(animationSpec = tween(180)),
        exit = fadeOut(animationSpec = tween(140, easing = FastOutLinearInEasing)),
        modifier = modifier
    ) {
        val durationMs = durationMsProvider()
        val coroutineScope = rememberCoroutineScope()
        val currentOnDismiss by rememberUpdatedState(actions.onDismiss)
        val haptic = LocalHapticFeedback.current
        val pullDownThresholdPx = with(LocalDensity.current) { 72.dp.toPx() }
        val timeController = remember {
            GalleryTimeController(initialInterpolatedTimeMs = timePosMsProvider())
        }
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

        val latestTimePosProvider by rememberUpdatedState(timePosMsProvider)

        // 首次进入精准微调时，重置单一时间驱动源并滚动对齐至当前位置
        LaunchedEffect(scrubState.isPreciseSeeking, durationMs) {
            val targetMs = if (scrubState.isActive && durationMs > 0L) {
                (scrubState.fraction * durationMs).toLong().coerceIn(0L, durationMs)
            } else {
                latestTimePosProvider().coerceIn(0L, durationMs.coerceAtLeast(0L))
            }
            timeController.onEnterGallery(
                isScrubActive = scrubState.isActive,
                isPlaying = isPlaying,
                currentTimeMs = targetMs,
            )
            if (scrubState.isPreciseSeeking && durationMs > 0L) {
                val (targetIndex, offsetInsideStep) = filmstripScrollTarget(targetMs, durationMs, stepMs, slotWidthPx)
                listState.scrollToItem(targetIndex, offsetInsideStep)
            }
        }

        // 1. 拖动上方进度条时（TIMELINE_DRAG），单向联动水平滚动缩略图胶卷条
        LaunchedEffect(scrubState.fraction, timeController.driver) {
            if (timeController.driver == GalleryTimeDriver.TIMELINE_DRAG &&
                !listState.isScrollInProgress && durationMs > 0L
            ) {
                val targetMs = (scrubState.fraction * durationMs).toLong()
                val (targetIndex, offsetInsideStep) = filmstripScrollTarget(targetMs, durationMs, stepMs, slotWidthPx)
                listState.scrollToItem(targetIndex, offsetInsideStep)
            }
        }

        val hasLaidOutItems by remember {
            computedStateOf { listState.layoutInfo.visibleItemsInfo.isNotEmpty() }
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

        LaunchedEffect(timeController.driver, playbackSpeed, durationMs, stepMs, slotWidthPx) {
            if (timeController.driver != GalleryTimeDriver.ENGINE_PLAYING || durationMs <= 0L) {
                return@LaunchedEffect
            }
            val startMs = latestTimePosProvider().coerceIn(0L, durationMs)
            var interpState = PlaybackInterpolationState(
                interpolatedMs = startMs.toDouble(),
                lastEngineMs = startMs,
            )
            var lastRequestedIndex = -1
            var lastRequestedOffset = -1
            timeController.updateInterpolatedTime(startMs)
            var lastFrameNanos = 0L
            while (isActive) {
                withFrameNanos { frameNanos ->
                    val deltaNanos = if (lastFrameNanos == 0L) 0L else frameNanos - lastFrameNanos
                    lastFrameNanos = frameNanos
                    if (!listState.isScrollInProgress) {
                        interpState = stepPlaybackInterpolation(
                            state = interpState,
                            engineTimeMs = latestTimePosProvider(),
                            deltaNanos = deltaNanos,
                            playbackSpeed = playbackSpeed,
                            durationMs = durationMs,
                        )
                        val displayMs = interpState.interpolatedMs.roundToLong().coerceIn(0L, durationMs)
                        if (displayMs != timeController.interpolatedTimeMs) {
                            timeController.updateInterpolatedTime(displayMs)
                        }
                        val (targetIndex, offsetInsideStep) = filmstripScrollTarget(
                            displayMs, durationMs, stepMs, slotWidthPx,
                        )
                        if (targetIndex != lastRequestedIndex || offsetInsideStep != lastRequestedOffset) {
                            lastRequestedIndex = targetIndex
                            lastRequestedOffset = offsetInsideStep
                            listState.requestScrollToItem(targetIndex, offsetInsideStep)
                        }
                    }
                }
            }
        }

        LaunchedEffect(scrubState.isActive) {
            if (scrubState.isActive) {
                timeController.onTimelineDragStart()
                if (isPlaying) {
                    actions.onPausePlayback()
                }
            }
        }

        LaunchedEffect(isPlaying) {
            timeController.onPlayingChanged(
                isPlaying = isPlaying,
                currentTimeMs = latestTimePosProvider().coerceIn(0L, durationMs.coerceAtLeast(0L)),
            )
        }

        // Safety timeout in case mpv never reports reaching the settled seek target.
        LaunchedEffect(timeController.pendingSeekTargetMs) {
            if (timeController.pendingSeekTargetMs != null) {
                delay(500L)
                timeController.clearPendingSeek()
            }
        }

        // 引擎驱动（暂停/逐帧）：单向同步胶卷条与时间轴进度，不回发 seek
        val externalTimeMs = latestTimePosProvider()
        LaunchedEffect(externalTimeMs, timeController.driver) {
            timeController.clearPendingSeekIfReached(externalTimeMs)
            val shouldSyncPausedFilmstrip = timeController.driver == GalleryTimeDriver.ENGINE_PAUSED &&
                timeController.pendingSeekTargetMs == null &&
                !listState.isScrollInProgress &&
                scrubState.isPreciseSeeking &&
                durationMs > 0L
            if (shouldSyncPausedFilmstrip) {
                val clampedMs = externalTimeMs.coerceIn(0L, durationMs)
                scrubState.update((clampedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f))
                val (targetIndex, offsetInsideStep) = filmstripScrollTarget(
                    clampedMs,
                    durationMs,
                    stepMs,
                    slotWidthPx,
                )
                listState.scrollToItem(targetIndex, offsetInsideStep)
            }
        }

        val effectiveTimeMsProvider: () -> Long = {
            timeController.resolveEffectiveTimeMs(
                durationMs = durationMs,
                scrubFraction = scrubState.fraction,
                engineTimeMs = latestTimePosProvider(),
                filmstripScrollMs = currentScrollTimeMs,
            )
        }

        val padHours = durationMs >= 3_600_000L
        // 片头/片尾标定既要求视频能定位到所在文件夹（设定按剧集保存），也要求时长足够长。
        val skipToolsAvailable = rangeState.skipCalibrationAvailable && SkipTimeline.supportsCalibration(durationMs)

        val loopAccent = GyroPlayer.Tokens.timelineLoopAccent
        val skipAccent = GyroPlayer.Tokens.timelineSkipAccent

        val annotations = resolveGalleryTimelineAnnotations(
            rangeMode = scrubState.rangeMode,
            rangeState = rangeState,
            loopAccent = loopAccent,
            skipAccent = skipAccent,
        )
        val abStartMs = annotations.abStartMs
        val abEndMs = annotations.abEndMs
        val displayedIntro = rangeState.skipIntroRange
        val displayedOutro = rangeState.skipOutroRange
        val timelineRanges = annotations.timelineRanges
        val timelineMarkers = annotations.timelineMarkers

        LaunchedEffect(scrubState.rangeMode) {
            if (scrubState.isPreciseSeeking && durationMs > 0L) {
                val target = galleryModeAutoScrollTargetMs(
                    mode = scrubState.rangeMode,
                    currentTimeMs = effectiveTimeMsProvider(),
                    introRange = rangeState.skipIntroRange,
                    outroRange = rangeState.skipOutroRange,
                )
                if (target != null) {
                    timeController.onProgrammaticJump(target)
                    val (targetIndex, offsetInsideStep) = filmstripScrollTarget(target, durationMs, stepMs, slotWidthPx)
                    listState.scrollToItem(targetIndex, offsetInsideStep)
                    scrubState.update((target.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f))
                    actions.onPreciseSeek(target, false)
                }
            }
        }

        fun commitSkipEndpoint(kind: SkipSegmentKind, handle: RangeEndpoint, targetMs: Long) {
            val existing = if (kind == SkipSegmentKind.INTRO) rangeState.skipIntroRange else rangeState.skipOutroRange
            val sibling = if (kind == SkipSegmentKind.INTRO) rangeState.skipOutroRange else rangeState.skipIntroRange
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
                SkipSegmentKind.INTRO -> actions.onSaveSkipCalibration(clamped, rangeState.skipOutroRange)
                SkipSegmentKind.OUTRO -> actions.onSaveSkipCalibration(rangeState.skipIntroRange, clamped)
            }
        }

        // 只有真实用户手势驱动（FILMSTRIP_DRAG）才允许向引擎发 seek，彻底杜绝程序同步滚动引起的回环。
        LaunchedEffect(currentScrollTimeMs, listState.isScrollInProgress, hasLaidOutItems, timeController.driver) {
            if (timeController.driver == GalleryTimeDriver.FILMSTRIP_DRAG &&
                hasLaidOutItems && durationMs > 0L
            ) {
                val frac = (currentScrollTimeMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                scrubState.update(frac)
                actions.onPreciseSeek(currentScrollTimeMs, listState.isScrollInProgress)
                if (!listState.isScrollInProgress) {
                    timeController.onFilmstripSettled(currentScrollTimeMs)
                }
            }
        }

        val activeFilmstripRange = timelineRanges.firstOrNull { it.highlighted }
        val activeFilmstripMarker = timelineMarkers.firstOrNull()
        val activeRangeMode = scrubState.rangeMode
        val isSkipMode = activeRangeMode == GalleryRangeMode.SKIP_INTRO ||
            activeRangeMode == GalleryRangeMode.SKIP_OUTRO
        val abConfigured = rangeState.abLoopASeconds >= 0 || rangeState.abLoopBSeconds >= 0

        Box(modifier = Modifier.fillMaxSize()) {
            // 点击画面空白处直接切换播放 / 暂停试听
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = actions.onTogglePlayPause,
                    ),
            )

            GalleryTopBar(
                activeRangeMode = activeRangeMode,
                abConfigured = abConfigured,
                skipToolsAvailable = skipToolsAvailable,
                skipIntroCalibrated = rangeState.skipIntroCalibrated,
                skipOutroCalibrated = rangeState.skipOutroCalibrated,
                loopAccent = loopAccent,
                skipAccent = skipAccent,
                onToggleAbLoop = {
                    scrubState.selectRangeMode(
                        if (activeRangeMode == GalleryRangeMode.AB_LOOP) {
                            null
                        } else {
                            GalleryRangeMode.AB_LOOP
                        },
                    )
                },
                onToggleSkip = {
                    if (isSkipMode) {
                        scrubState.selectRangeMode(null)
                    } else {
                        val target = if (
                            !rangeState.skipIntroCalibrated &&
                            rangeState.skipOutroCalibrated
                        ) {
                            GalleryRangeMode.SKIP_OUTRO
                        } else {
                            GalleryRangeMode.SKIP_INTRO
                        }
                        scrubState.selectRangeMode(target)
                    }
                },
                onScreenshot = actions.onScreenshot,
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
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(bottom = rememberPlayerBottomPadding(isLandscape = effectiveIsLandscape))
            ) {
                val tokens = GyroPlayer.Tokens
                val barHorizontalPadding = if (effectiveIsLandscape) landscapeHorizontalInset + 14.dp else 14.dp

                // Pull-down dismiss lives above the filmstrip so horizontal scrubbing never triggers it.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            var totalDragY = 0f
                            detectVerticalDragGestures(
                                onDragStart = { totalDragY = 0f },
                                onVerticalDrag = { change, dragAmount ->
                                    totalDragY = (totalDragY + dragAmount).coerceAtLeast(0f)
                                    if (totalDragY >= pullDownThresholdPx) {
                                        change.consume()
                                        totalDragY = 0f
                                        currentOnDismiss()
                                    }
                                }
                            )
                        },
                ) {
                    // 1. Range action row expands upward above the fixed timecode/frame-step row.
                    AnimatedVisibility(
                        visible = activeRangeMode != null,
                        enter = fadeIn(animationSpec = tween(150)) +
                            expandVertically(animationSpec = tween(180), expandFrom = Alignment.Bottom),
                        exit = fadeOut(animationSpec = tween(110)) +
                            shrinkVertically(animationSpec = tween(160), shrinkTowards = Alignment.Bottom),
                    ) {
                        val mode = activeRangeMode ?: return@AnimatedVisibility
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = barHorizontalPadding)
                                .padding(bottom = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (mode == GalleryRangeMode.SKIP_INTRO || mode == GalleryRangeMode.SKIP_OUTRO) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = tokens.hudFill,
                                    border = BorderStroke(0.5.dp, tokens.hudBorder),
                                    modifier = Modifier.height(36.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        GallerySegmentTab(
                                            label = stringResource(PlayerR.string.gallery_tool_intro),
                                            selected = mode == GalleryRangeMode.SKIP_INTRO,
                                            configured = rangeState.skipIntroCalibrated,
                                            accent = skipAccent,
                                            onClick = { scrubState.selectRangeMode(GalleryRangeMode.SKIP_INTRO) },
                                        )
                                        GallerySegmentTab(
                                            label = stringResource(PlayerR.string.gallery_tool_outro),
                                            selected = mode == GalleryRangeMode.SKIP_OUTRO,
                                            configured = rangeState.skipOutroCalibrated,
                                            accent = skipAccent,
                                            onClick = { scrubState.selectRangeMode(GalleryRangeMode.SKIP_OUTRO) },
                                        )
                                    }
                                }
                            }

                            when (mode) {
                                GalleryRangeMode.AB_LOOP -> GalleryRangeActionRow(
                                    startText = abStartMs?.let { "A " + formatDuration(it, padHours = padHours) }
                                        ?: stringResource(R.string.ab_loop_set_a),
                                    startActive = rangeState.abLoopASeconds >= 0,
                                    onSetStart = { actions.onSetAbLoopA(effectiveTimeMsProvider()) },
                                    endText = abEndMs?.let { "B " + formatDuration(it, padHours = padHours) }
                                        ?: stringResource(R.string.ab_loop_set_b),
                                    endActive = rangeState.abLoopBSeconds >= 0,
                                    onSetEnd = { actions.onSetAbLoopB(effectiveTimeMsProvider()) },
                                    accent = loopAccent,
                                    clearLabel = if (abConfigured) {
                                        stringResource(R.string.ab_loop_clear)
                                    } else {
                                        null
                                    },
                                    onClear = actions.onClearAbLoop.takeIf { abConfigured },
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
                                    clearLabel = if (rangeState.skipIntroCalibrated) {
                                        stringResource(PlayerR.string.sheet_action_clear)
                                    } else {
                                        null
                                    },
                                    onClear = ({ actions.onSaveSkipCalibration(null, rangeState.skipOutroRange) })
                                        .takeIf { rangeState.skipIntroCalibrated },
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
                                    clearLabel = if (rangeState.skipOutroCalibrated) {
                                        stringResource(PlayerR.string.sheet_action_clear)
                                    } else {
                                        null
                                    },
                                    onClear = ({ actions.onSaveSkipCalibration(rangeState.skipIntroRange, null) })
                                        .takeIf { rangeState.skipOutroCalibrated },
                                )
                            }
                        }
                    }

                    // 2. Fixed timecode + frame-step row directly above the progress bar.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 38.dp)
                            .padding(horizontal = barHorizontalPadding, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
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
                            modifier = Modifier.weight(1f),
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GalleryFrameStepChip(
                                label = "-1F",
                                leadingIcon = GyroIcons.FastRewind,
                                contentDescription = stringResource(PlayerR.string.gallery_action_prev_frame),
                                tint = tokens.ink,
                                onClick = {
                                    timeController.onFrameStep()
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    actions.onFrameStep(false)
                                },
                            )
                            GalleryTransportIconButton(
                                imageVector = if (isPlaying) GyroIcons.Pause else GyroIcons.Play,
                                contentDescription = stringResource(
                                    if (isPlaying) R.string.cd_pause else R.string.cd_play
                                ),
                                iconSize = 22.dp,
                                tint = tokens.ink,
                                onClick = actions.onTogglePlayPause,
                            )
                            GalleryFrameStepChip(
                                label = "+1F",
                                trailingIcon = GyroIcons.FastForward,
                                contentDescription = stringResource(PlayerR.string.gallery_action_next_frame),
                                tint = tokens.ink,
                                onClick = {
                                    timeController.onFrameStep()
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    actions.onFrameStep(true)
                                },
                            )
                        }
                    }

                    // 3. Range overview timeline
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
                            val targetMs = if (durationMs > 0L) (frac * durationMs).toLong() else null
                            timeController.onTimelineDragEnd(targetMs)
                            if (targetMs != null) {
                                actions.onPreciseSeek(targetMs, false)
                                val (targetIndex, offsetInsideStep) = filmstripScrollTarget(
                                    targetMs,
                                    durationMs,
                                    stepMs,
                                    slotWidthPx,
                                )
                                coroutineScope.launch {
                                    listState.scrollToItem(targetIndex, offsetInsideStep)
                                }
                            }
                        },
                        modifier = Modifier.padding(horizontal = barHorizontalPadding),
                    )
                }

                // 5. Filmstrip viewport (extra 10dp height prevents clipping the 4dp needle tips)
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(itemHeightDp + 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val contentPaddingHorizontal = (maxWidth / 2f).coerceAtLeast(0.dp)
                    val latestIsPlaying by rememberUpdatedState(isPlaying)
                    val filmstripNestedScroll = remember(timeController) {
                        object : NestedScrollConnection {
                            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                                if (source == NestedScrollSource.UserInput) {
                                    timeController.onFilmstripUserInput()
                                    if (latestIsPlaying) {
                                        actions.onPausePlayback()
                                    }
                                }
                                return Offset.Zero
                            }
                        }
                    }
                    LazyRow(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(itemHeightDp)
                            .nestedScroll(filmstripNestedScroll),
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
                                    peekThumbnail = peekThumbnail,
                                    loadThumbnail = loadThumbnail,
                                    isScrollingProvider = { listState.isScrollInProgress },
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(itemHeightDp),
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

@Composable
private fun GalleryFrameStepChip(
    label: String,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
) {
    val tokens = GyroPlayer.Tokens
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = tokens.hudFill,
        border = BorderStroke(0.5.dp, tokens.hudBorder),
        modifier = modifier
            .heightIn(min = 32.dp)
            .semantics { this.contentDescription = contentDescription },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = tint,
                maxLines = 1,
            )
            if (trailingIcon != null) {
                Icon(
                    imageVector = trailingIcon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
private fun GalleryTransportIconButton(
    imageVector: ImageVector,
    contentDescription: String,
    iconSize: Dp,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(34.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = false, radius = 17.dp),
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = imageVector,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}
