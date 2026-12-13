package dev.gyro.feature.player.component

import dev.gyro.feature.player.PlayerScrubState
import dev.gyro.feature.player.component.rememberChapterHaptics

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.model.ChapterInfo
import dev.gyro.core.model.SkipRange
import dev.gyro.feature.player.gesture.DragAxis
import dev.gyro.feature.player.gesture.HORIZONTAL_SEEK_COMMIT_FACTOR
import dev.gyro.feature.player.gesture.HORIZONTAL_SEEK_DOMINANCE
import dev.gyro.feature.player.gesture.VERTICAL_DRAG_DOMINANCE
import kotlin.math.abs

private val ScrubBarPullUpThreshold = 24.dp

private val ScrubBarMorphSpring = spring<Dp>(
    stiffness = Spring.StiffnessMediumLow,
    dampingRatio = Spring.DampingRatioNoBouncy,
)

/**
 * 独立叶子级通栏自适应弹性进度条 (PlayerScrubBar)
 * - 常态：纯白 3.5dp 细轨 + 无描边 10dp 纯白圆球；章节采用 2dp 断口分节；
 * - 拖拽 / 精准微调态：轨道克制微扩为 5.5dp，圆球滑块保持圆形同步放大至 14dp；
 * - 尺寸热区恒定（20dp），支持上滑进入 YouTube 风格精准选帧胶片模式；
 * - 手势带方向锁定：横向快进一旦成立，本次手势的上滑不再生效，避免拖动途中误触弹面板。
 */
@Composable
fun PlayerScrubBar(
    timePosMs: Long,
    durationMs: Long,
    bufferedPosMs: Long,
    scrubState: PlayerScrubState,
    onSeekToFraction: (Float) -> Unit,
    modifier: Modifier = Modifier,
    chapters: List<ChapterInfo> = emptyList(),
    abLoopASeconds: Double = -1.0,
    abLoopBSeconds: Double = -1.0,
    skipIntroRange: SkipRange? = null,
    skipOutroRange: SkipRange? = null,
    enablePreciseSeekPullUp: Boolean = true,
    onEnterPreciseSeeking: (Long) -> Unit = {},
    onDismiss: () -> Unit = {}
) {
    val isHoveredOrScrubbing = scrubState.isActive
    val isPreciseSeeking = scrubState.isPreciseSeeking
    val isExpanded = isHoveredOrScrubbing || isPreciseSeeking

    val barHeight by animateDpAsState(
        targetValue = if (isExpanded) 5.5.dp else 3.5.dp,
        animationSpec = ScrubBarMorphSpring,
        label = "barHeight"
    )
    val thumbSize by animateDpAsState(
        targetValue = if (isExpanded) 14.dp else 10.dp,
        animationSpec = ScrubBarMorphSpring,
        label = "thumbSize"
    )

    val chapterFractions = remember(chapters, durationMs) {
        if (durationMs <= 0L || chapters.isEmpty()) {
            emptyList()
        } else {
            val durFloat = durationMs.toFloat()
            chapters.mapNotNull { ch ->
                if (ch.timeMs > 0L && ch.timeMs < durationMs) {
                    (ch.timeMs.toFloat() / durFloat).coerceIn(0f, 1f)
                } else null
            }
        }
    }

    val playedRatio = if (scrubState.isActive) {
        scrubState.fraction
    } else if (durationMs > 0L) {
        (timePosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val bufferedRatio = if (durationMs > 0L) {
        (bufferedPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    val density = LocalDensity.current
    val pullUpThresholdPx = with(density) { ScrubBarPullUpThreshold.toPx() }
    val pullDownThresholdPx = with(density) { 36.dp.toPx() } // 精准面板内下滑收起阈值
    val touchSlopPx = LocalViewConfiguration.current.touchSlop
    val haptics = rememberChapterHaptics()

    val currentTimePosMs by rememberUpdatedState(timePosMs)
    val currentOnSeekToFraction by rememberUpdatedState(onSeekToFraction)
    val currentOnEnterPreciseSeeking by rememberUpdatedState(onEnterPreciseSeeking)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentHaptics by rememberUpdatedState(haptics)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(20.dp) // 保持恒定触控高度，根除布局抖动反馈环
            .pointerInput(durationMs) {
                if (durationMs <= 0L) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val width = size.width.toFloat()
                    if (width <= 0f) return@awaitEachGesture

                    val startX = down.position.x
                    val startY = down.position.y

                    // 方向锁定：手势一旦判定为横向快进，本次手势后续的上滑一律失效，避免快进途中
                    // 手抖上抬就弹出精准选帧面板。null 表示尚未判定，此时仍允许两个方向竞争。
                    var axis: DragAxis? = null
                    val pullUpGatePx = maxOf(pullUpThresholdPx, touchSlopPx)

                    // Whether the finger landed while the precise panel was already open. Inside the
                    // panel the pull-up branch stays disabled: it is already open, so an upward drift
                    // while scrubbing must not re-trigger it.
                    val startedInsidePreciseSeeking = scrubState.isPreciseSeeking

                    val currentPlaybackFraction = if (durationMs > 0L) {
                        (currentTimePosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    } else 0f

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (change.pressed) {
                            val curX = change.position.x
                            val deltaX = curX - startX
                            val deltaY = change.position.y - startY

                            // 处于精准微调面板中时，在进度条上向下滑动直接收起面板
                            if (scrubState.isPreciseSeeking && deltaY >= pullDownThresholdPx && deltaY > abs(deltaX)) {
                                change.consume()
                                currentHaptics.tick()
                                currentOnDismiss()
                                break
                            }

                            if (axis == null) {
                                // 上滑优先判定：门槛高于横向提交距离，且要求纵向明显主导。
                                // 激活时以当前播放进度为基准展开，绝不瞬移跳转到碰触的 X 坐标。
                                if (enablePreciseSeekPullUp &&
                                    !startedInsidePreciseSeeking &&
                                    deltaY <= -pullUpGatePx &&
                                    abs(deltaY) > abs(deltaX) * VERTICAL_DRAG_DOMINANCE
                                ) {
                                    axis = DragAxis.VERTICAL
                                    change.consume()
                                    scrubState.begin(currentPlaybackFraction)
                                    currentHaptics.tick()
                                    currentOnEnterPreciseSeeking(currentTimePosMs)
                                } else if (abs(deltaX) >= touchSlopPx * HORIZONTAL_SEEK_COMMIT_FACTOR &&
                                    abs(deltaX) > abs(deltaY) * HORIZONTAL_SEEK_DOMINANCE
                                ) {
                                    axis = DragAxis.HORIZONTAL
                                    change.consume()
                                    scrubState.begin((curX / width).coerceIn(0f, 1f))
                                }
                            }

                            if (axis == DragAxis.HORIZONTAL) {
                                change.consume()
                                scrubState.update((curX / width).coerceIn(0f, 1f))
                            }
                        } else {
                            if (axis != null) {
                                change.consume()
                                val finalFraction = scrubState.fraction
                                scrubState.end(finalFraction)
                                // 呼出精准选帧面板的手势结束时仅停留保持面板，不触发盲目跳转
                                if (axis == DragAxis.HORIZONTAL) {
                                    currentOnSeekToFraction(finalFraction)
                                }
                            } else {
                                // 原地轻点/点击进度条（未发生拖拽且未呼出精准微调），在抬手时触发跳转
                                change.consume()
                                val tapFraction = (startX / width).coerceIn(0f, 1f)
                                scrubState.begin(tapFraction)
                                scrubState.end(tapFraction)
                                currentOnSeekToFraction(tapFraction)
                            }
                            break
                        }
                    }
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val totalWidth = maxWidth
        val segments = remember(chapterFractions) { buildScrubBarSegments(chapterFractions) }
        val segmentPath = remember { Path() }
        val abFractions = remember(durationMs, abLoopASeconds, abLoopBSeconds) {
            if (durationMs <= 0L) {
                emptyList()
            } else {
                listOfNotNull(
                    if (abLoopASeconds >= 0.0) (abLoopASeconds * 1000.0 / durationMs).toFloat().coerceIn(0f, 1f) else null,
                    if (abLoopBSeconds >= 0.0) (abLoopBSeconds * 1000.0 / durationMs).toFloat().coerceIn(0f, 1f) else null
                )
            }
        }
        val abMinFrac = if (abFractions.size == 2) minOf(abFractions[0], abFractions[1]) else null
        val abMaxFrac = if (abFractions.size == 2) maxOf(abFractions[0], abFractions[1]) else null
        val skipHighlightFractions = remember(durationMs, skipIntroRange, skipOutroRange) {
            if (durationMs <= 0L) {
                emptyList()
            } else {
                listOfNotNull(skipIntroRange, skipOutroRange)
                    .filter { it.isValid }
                    .mapNotNull { range ->
                        val startFrac = (range.startMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        val endFrac = (range.endMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        if (endFrac > startFrac) startFrac to endFrac else null
                    }
            }
        }

        // 1. 分节胶囊纯白轨道：常态 3.5dp，拖拽时克制微扩至 5.5dp，章节处保留 2dp 断口
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(barHeight)
        ) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas

            val gapHalfPx = 1.dp.toPx()
            val outerR = CornerRadius(h / 2f)
            val innerR = CornerRadius(minOf(h / 2f, 1.5.dp.toPx()))

            for ((segIndex, segment) in segments.withIndex()) {
                val (startFrac, endFrac) = segment
                val leftPx = if (segIndex == 0) 0f else startFrac * w + gapHalfPx
                val rightPx = if (segIndex == segments.lastIndex) w else endFrac * w - gapHalfPx
                if (rightPx <= leftPx) continue

                val leftRadius = if (segIndex == 0) outerR else innerR
                val rightRadius = if (segIndex == segments.lastIndex) outerR else innerR

                segmentPath.reset()
                segmentPath.addRoundRect(
                    RoundRect(
                        left = leftPx,
                        top = 0f,
                        right = rightPx,
                        bottom = h,
                        topLeftCornerRadius = leftRadius,
                        bottomLeftCornerRadius = leftRadius,
                        topRightCornerRadius = rightRadius,
                        bottomRightCornerRadius = rightRadius
                    )
                )

                clipPath(segmentPath) {
                    // 底槽
                    drawRect(
                        color = Color.White.copy(alpha = 0.24f),
                        topLeft = Offset(leftPx, 0f),
                        size = Size(rightPx - leftPx, h)
                    )

                    // 网络缓冲进度
                    val bufRight = (w * bufferedRatio).coerceIn(leftPx, rightPx)
                    if (bufRight > leftPx) {
                        drawRect(
                            color = Color.White.copy(alpha = 0.44f),
                            topLeft = Offset(leftPx, 0f),
                            size = Size(bufRight - leftPx, h)
                        )
                    }

                    // 纯白已播进度（在胶囊内保持平直垂直前沿，配合拖拽粗条感）
                    val playRight = (w * playedRatio).coerceIn(leftPx, rightPx)
                    if (playRight > leftPx) {
                        drawRect(
                            color = Color.White,
                            topLeft = Offset(leftPx, 0f),
                            size = Size(playRight - leftPx, h)
                        )
                    }

                    // 片头/片尾跳过区间高亮（克制天蓝色，提示可跳过区段）
                    for ((skipStartFrac, skipEndFrac) in skipHighlightFractions) {
                        val skipLeft = (w * skipStartFrac).coerceIn(leftPx, rightPx)
                        val skipRight = (w * skipEndFrac).coerceIn(leftPx, rightPx)
                        if (skipRight > skipLeft) {
                            drawRect(
                                color = Color(0xFF64B5F6).copy(alpha = 0.55f),
                                topLeft = Offset(skipLeft, 0f),
                                size = Size(skipRight - skipLeft, h)
                            )
                        }
                    }

                    // A-B 循环高亮区间（高饱和琥珀色，绘制在跳过区间之上，重合时优先突出当前循环区间）
                    if (abMinFrac != null && abMaxFrac != null) {
                        val abLeft = (w * abMinFrac).coerceIn(leftPx, rightPx)
                        val abRight = (w * abMaxFrac).coerceIn(leftPx, rightPx)
                        if (abRight > abLeft) {
                            drawRect(
                                color = Color(0xFFFFB74D).copy(alpha = 0.90f),
                                topLeft = Offset(abLeft, 0f),
                                size = Size(abRight - abLeft, h)
                            )
                        }
                    }
                }
            }
        }

        // 2. A-B 循环端点琥珀标记
        if (abFractions.isNotEmpty() && totalWidth > 3.dp) {
            abFractions.forEach { frac ->
                val tickOffset = (totalWidth * frac - 1.5.dp)
                    .coerceIn(0.dp, (totalWidth - 3.dp).coerceAtLeast(0.dp))
                Canvas(
                    modifier = Modifier
                        .offset(x = tickOffset)
                        .width(3.dp)
                        .height(barHeight + 7.dp)
                ) {
                    drawLine(
                        color = Color.Black.copy(alpha = 0.45f),
                        start = Offset(size.width / 2f, 0f),
                        end = Offset(size.width / 2f, size.height),
                        strokeWidth = 4.5.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = Color(0xFFFFB74D),
                        start = Offset(size.width / 2f, 0f),
                        end = Offset(size.width / 2f, size.height),
                        strokeWidth = 3.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
        }

        // 3. 无描边纯白进度圆球（常态 10dp，拖拽/展开态微放大至 14dp）
        if (totalWidth > thumbSize) {
            val thumbOffset = (totalWidth * playedRatio - thumbSize / 2)
                .coerceIn(0.dp, (totalWidth - thumbSize).coerceAtLeast(0.dp))
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .width(thumbSize)
                    .height(thumbSize)
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.White,
                    shadowElevation = 3.dp,
                    modifier = Modifier.fillMaxSize()
                ) {}
            }
        }
    }
}

internal fun buildScrubBarSegments(chapterFractions: List<Float>): List<Pair<Float, Float>> {
    val splits = mutableListOf<Float>()
    for (frac in chapterFractions.sorted()) {
        if (frac <= 0.001f || frac >= 0.999f) continue
        if (splits.isEmpty() || frac - splits.last() >= 0.005f) {
            splits.add(frac)
        }
    }
    if (splits.isEmpty()) return listOf(0f to 1f)
    return buildList(splits.size + 1) {
        var prev = 0f
        for (split in splits) {
            add(prev to split)
            prev = split
        }
        add(prev to 1f)
    }
}
