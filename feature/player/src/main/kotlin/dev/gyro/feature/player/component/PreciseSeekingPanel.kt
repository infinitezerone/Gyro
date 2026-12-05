package dev.gyro.feature.player.component

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.model.ChapterInfo
import dev.gyro.core.model.time.formatDuration
import dev.gyro.feature.player.PlayerScrubState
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
 * YouTube 风格精准选帧胶片微调面板 (PreciseSeekingPanel)
 *
 * 纯声明式 Compose UI 组件：
 * - 绝不在此处执行 I/O、解码、节流计时或句柄创建，纯粹只响应状态并派发用户事件；
 * - 拖动进度条或滑动缩略图胶卷时，派发 [onPreciseSeek] 事件给业务层（ViewModel）调度；
 * - 缩略图由业务层通过 [loadThumbnail] 提供。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PreciseSeekingPanel(
    scrubState: PlayerScrubState,
    timePosMsProvider: () -> Long,
    durationMsProvider: () -> Long,
    bufferedPosMsProvider: () -> Long,
    chapters: List<ChapterInfo>,
    fallbackBitmap: Bitmap?,
    onSeekToFraction: (Float) -> Unit,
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
    onClearAbLoop: () -> Unit = {}
) {
    // The panel has no close button: a pull-down on the scrub bar closes it, and back should do the
    // same instead of leaving the player.
    BackHandler(enabled = scrubState.isPreciseSeeking) { onDismiss() }

    AnimatedVisibility(
        visible = scrubState.isPreciseSeeking,
        enter = fadeIn(animationSpec = tween(180)) + slideInVertically(animationSpec = tween(220)) { it },
        exit = fadeOut(animationSpec = tween(120, easing = FastOutLinearInEasing)) +
            slideOutVertically(animationSpec = tween(140, easing = FastOutLinearInEasing)) { it },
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
        val configuration = LocalConfiguration.current
        val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val landscapeHorizontalInset = if (isLandscape) rememberLandscapeHorizontalInset() else 0.dp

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

        // 面板当前生效的展示时间：
        // - 拖动上方进度条时由 scrubState.fraction 驱动
        // - 滑动或静止在胶卷时由胶卷当前对齐的中心时间 currentScrollTimeMs 驱动
        val effectiveTimeMs = if (scrubState.isActive && durationMs > 0L) {
            (scrubState.fraction * durationMs).toLong()
        } else {
            currentScrollTimeMs
        }

        val activeChapter = remember(chapters, effectiveTimeMs) {
            chapters.lastOrNull { it.timeMs <= effectiveTimeMs }
        }

        // 滑动胶卷条时派发精准 Seek 事件给业务层统一调度（速度自适应抑制 + 停稳精准 Seek）
        LaunchedEffect(currentScrollTimeMs, listState.isScrollInProgress, hasLaidOutItems) {
            if (!scrubState.isActive && hasLaidOutItems && durationMs > 0L) {
                val frac = (currentScrollTimeMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                scrubState.update(frac)
                onPreciseSeek(currentScrollTimeMs, listState.isScrollInProgress)
            }
        }

        Column(
            modifier = Modifier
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
                    if (isLandscape) {
                        Modifier
                            .padding(horizontal = landscapeHorizontalInset)
                            .padding(bottom = LandscapeBottomBarBottomPadding)
                    } else {
                        Modifier
                            .displayCutoutPadding()
                            .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
                            .padding(bottom = 44.dp)
                    }
                )
        ) {
            // 1. 顶行：章节提示（若有） + 精准时间码
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (activeChapter != null) {
                    Text(
                        text = activeChapter.title,
                        style = TextStyle(
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.88f),
                            shadow = Shadow(color = Color.Black, blurRadius = 4f)
                        ),
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }

                // 精准时间码
                Text(
                    text = formatDuration(effectiveTimeMs, padHours = (durationMs >= 3600_000L)),
                    style = TextStyle(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        fontFeatureSettings = "tnum",
                        shadow = Shadow(color = Color.Black, blurRadius = 6f)
                    )
                )
                Text(
                    text = " / " + formatDuration(durationMs, padHours = (durationMs >= 3600_000L)),
                    style = TextStyle(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Normal,
                        color = Color.White.copy(alpha = 0.65f),
                        fontFeatureSettings = "tnum",
                        shadow = Shadow(color = Color.Black, blurRadius = 6f)
                    ),
                    modifier = Modifier.padding(end = 6.dp)
                )
            }

            Spacer(modifier = Modifier.height(2.dp))

            // 1.5 A-B 快捷标记：胶卷拖到目标帧后直接点 A / B，和逐帧微调同一套操作节奏。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AbLoopMarkChip(
                    label = if (abLoopASeconds >= 0) {
                        "A " + formatDuration((abLoopASeconds * 1000).toLong())
                    } else {
                        stringResource(R.string.ab_loop_set_a)
                    },
                    active = abLoopASeconds >= 0,
                    onClick = { onSetAbLoopA(effectiveTimeMs) }
                )
                Spacer(modifier = Modifier.width(8.dp))
                AbLoopMarkChip(
                    label = if (abLoopBSeconds >= 0) {
                        "B " + formatDuration((abLoopBSeconds * 1000).toLong())
                    } else {
                        stringResource(R.string.ab_loop_set_b)
                    },
                    active = abLoopBSeconds >= 0,
                    onClick = { onSetAbLoopB(effectiveTimeMs) }
                )
                if (abLoopASeconds >= 0 || abLoopBSeconds >= 0) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.ab_loop_clear),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White.copy(alpha = 0.65f),
                        modifier = Modifier
                            .clickable(onClick = onClearAbLoop)
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                    )
                }
            }

            // 2. 进度条直接位于缩略图胶卷的正上方（0 间距紧贴胶卷）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .offset(y = 2.dp)
            ) {
                PlayerScrubBar(
                    timePosMs = effectiveTimeMs,
                    durationMs = durationMs,
                    bufferedPosMs = bufferedPosMs,
                    scrubState = scrubState,
                    onSeekToFraction = { frac ->
                        onSeekToFraction(frac)
                        if (durationMs > 0L) {
                            val targetMs = (frac * durationMs).toLong()
                            val (targetIndex, offsetInsideStep) = filmstripScrollTarget(targetMs, durationMs, stepMs, slotWidthPx)
                            coroutineScope.launch {
                                listState.scrollToItem(targetIndex, offsetInsideStep)
                            }
                        }
                    },
                    chapters = chapters,
                    abLoopASeconds = abLoopASeconds,
                    abLoopBSeconds = abLoopBSeconds,
                    onDismiss = currentOnDismiss,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 3. 连续无缝缩略图胶卷带：左右留白精确等于视口半宽，确保首帧左缘对应 0:00、末帧右缘对应总时长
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

                // 中心高亮标尺指针线（固定在视口正中，游标左缘/右缘严丝合缝对齐起止帧）
                Canvas(
                    modifier = Modifier
                        .width(3.dp)
                        .height(itemHeightDp + 6.dp)
                ) {
                    drawLine(
                        color = Color.White,
                        start = Offset(size.width / 2, 0f),
                        end = Offset(size.width / 2, size.height),
                        strokeWidth = 2.5.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    }
}

/**
 * A/B 标记按钮：未设置时显示“设 A / 设 B”，设置后显示时间并高亮。
 */
@Composable
private fun AbLoopMarkChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (active) Color(0xFFFFB74D).copy(alpha = 0.22f) else Color.White.copy(alpha = 0.12f),
        border = BorderStroke(
            width = 0.5.dp,
            color = if (active) Color(0xFFFFB74D) else Color.White.copy(alpha = 0.18f)
        ),
        modifier = Modifier.height(30.dp)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                color = if (active) Color(0xFFFFB74D) else Color.White,
                maxLines = 1
            )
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
