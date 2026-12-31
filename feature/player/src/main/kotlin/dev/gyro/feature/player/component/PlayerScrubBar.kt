package dev.gyro.feature.player.component

import dev.gyro.feature.player.PlayerScrubState
import dev.gyro.feature.player.component.rememberChapterHaptics

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.model.ChapterInfo
import dev.gyro.core.model.PlaybackSpeed
import dev.gyro.core.model.SkipRange
import dev.gyro.feature.player.gesture.HORIZONTAL_SEEK_COMMIT_FACTOR
import dev.gyro.feature.player.gesture.ScrubVerticalPolicy
import dev.gyro.feature.player.gesture.scrubBarGesture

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
    onDismiss: () -> Unit = {},
    seekDeltaSeconds: Int? = null,
    seekDeltaToken: Long = 0L,
    fastForwardSpeed: Float? = null,
) {
    val isHoveredOrScrubbing = scrubState.isActive
    val isPreciseSeeking = scrubState.isPreciseSeeking
    val isDeltaActive = seekDeltaSeconds != null
    val isFastForwardActive = !isDeltaActive && fastForwardSpeed != null
    val isPillActive = isDeltaActive || isFastForwardActive
    val isExpanded = isHoveredOrScrubbing || isPreciseSeeking || isPillActive

    var lastDeltaSeconds by remember { mutableIntStateOf(0) }
    if (seekDeltaSeconds != null) {
        lastDeltaSeconds = seekDeltaSeconds
    }
    var lastSpeedLabel by remember { mutableStateOf("") }
    if (fastForwardSpeed != null) {
        lastSpeedLabel = "${PlaybackSpeed.format(fastForwardSpeed).removeSuffix(".0")}x"
    }
    var lastPillWasFastForward by remember { mutableStateOf(false) }
    if (isDeltaActive) {
        lastPillWasFastForward = false
    } else if (isFastForwardActive) {
        lastPillWasFastForward = true
    }
    val deltaLabel = if (lastDeltaSeconds >= 0) "+$lastDeltaSeconds" else "$lastDeltaSeconds"
    val pillLabel = if (isDeltaActive) deltaLabel else lastSpeedLabel

    val barHeight by animateDpAsState(
        targetValue = if (isExpanded) 5.5.dp else 3.5.dp,
        animationSpec = ScrubBarMorphSpring,
        label = "barHeight"
    )
    val thumbHeight by animateDpAsState(
        targetValue = when {
            isPillActive -> 22.dp
            isExpanded -> 14.dp
            else -> 10.dp
        },
        animationSpec = ScrubBarMorphSpring,
        label = "thumbHeight"
    )
    val thumbWidth by animateDpAsState(
        targetValue = when {
            isDeltaActive -> if (deltaLabel.length >= 4) 48.dp else 40.dp
            isFastForwardActive -> if (lastSpeedLabel.length >= 4) 56.dp else 48.dp
            isExpanded -> 14.dp
            else -> 10.dp
        },
        animationSpec = ScrubBarMorphSpring,
        label = "thumbWidth"
    )
    var pulseActive by remember { mutableStateOf(false) }
    LaunchedEffect(seekDeltaToken, isDeltaActive) {
        if (isDeltaActive && seekDeltaToken > 0L) {
            pulseActive = true
            delay(75)
            pulseActive = false
        } else {
            pulseActive = false
        }
    }
    val thumbPulseScale by animateFloatAsState(
        targetValue = if (pulseActive) 1.04f else 1f,
        animationSpec = spring(
            dampingRatio = 0.85f,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "thumbPulseScale"
    )
    val pillTextAlpha by animateFloatAsState(
        targetValue = if (isPillActive) 1f else 0f,
        animationSpec = tween(durationMillis = if (isPillActive) 140 else 90),
        label = "pillTextAlpha"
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

    val activeOrPendingFraction = scrubState.displayFraction
    val playedRatio = if (activeOrPendingFraction != null) {
        activeOrPendingFraction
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
    val currentEnablePreciseSeekPullUp by rememberUpdatedState(enablePreciseSeekPullUp)
    val currentOnSeekToFraction by rememberUpdatedState(onSeekToFraction)
    val currentOnEnterPreciseSeeking by rememberUpdatedState(onEnterPreciseSeeking)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentHaptics by rememberUpdatedState(haptics)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(20.dp) // 保持恒定触控高度，根除布局抖动反馈环
            .scrubBarGesture(
                key1 = durationMs,
                enabled = durationMs > 0L,
                scrubState = scrubState,
                touchSlopPx = touchSlopPx,
                consumeDown = true,
                horizontalCommitFactor = HORIZONTAL_SEEK_COMMIT_FACTOR,
                verticalPolicyProvider = {
                    if (currentEnablePreciseSeekPullUp && !scrubState.isPreciseSeeking) {
                        ScrubVerticalPolicy.PULL_UP_TO_PRECISE_SEEK
                    } else {
                        ScrubVerticalPolicy.NONE
                    }
                },
                pullUpThresholdPx = pullUpThresholdPx,
                pullDownDismissThresholdPxProvider = {
                    if (scrubState.isPreciseSeeking) pullDownThresholdPx else 0f
                },
                fractionForX = { x, width -> (x / width).coerceIn(0f, 1f) },
                onSeekFraction = { frac ->
                    currentOnSeekToFraction(frac)
                },
                onPullUpPreciseSeek = {
                    val currentPlaybackFraction = if (durationMs > 0L) {
                        (currentTimePosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    scrubState.begin(currentPlaybackFraction)
                    currentHaptics.tick()
                    currentOnEnterPreciseSeeking(currentTimePosMs)
                },
                onPullDownDismiss = {
                    currentHaptics.tick()
                    currentOnDismiss()
                },
            ),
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

        // 3. 无描边纯白进度把手（常态 10dp 圆点；拖拽扩至 14dp；双击快进/快退时原地撑开为 +10/-10 纯白胶囊）
        if (totalWidth > 10.dp) {
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        val totalPx = totalWidth.toPx()
                        val thumbPx = thumbWidth.toPx()
                        val maxOffset = (totalPx - thumbPx).coerceAtLeast(0f)
                        translationX = (totalPx * playedRatio - thumbPx / 2f).coerceIn(0f, maxOffset)
                        scaleX = thumbPulseScale
                        scaleY = thumbPulseScale
                    }
                    .requiredWidth(thumbWidth)
                    .requiredHeight(thumbHeight),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.White,
                    shadowElevation = 3.dp,
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (pillTextAlpha > 0.01f) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = pillLabel,
                                maxLines = 1,
                                softWrap = false,
                                style = TextStyle(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF111111).copy(alpha = pillTextAlpha),
                                    fontFeatureSettings = "tnum",
                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                ),
                            )
                            if (lastPillWasFastForward) {
                                Icon(
                                    imageVector = GyroIcons.FastForward,
                                    contentDescription = null,
                                    tint = Color(0xFF111111).copy(alpha = pillTextAlpha),
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                    }
                }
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
