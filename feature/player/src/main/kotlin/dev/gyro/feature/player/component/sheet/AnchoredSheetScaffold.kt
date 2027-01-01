package dev.gyro.feature.player.component.sheet

import android.os.SystemClock
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroMotion
import dev.gyro.core.designsystem.theme.GyroPlayer
import dev.gyro.core.designsystem.theme.LocalGyroColorScheme
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.feature.player.PortraitSheetMetrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalWindowInfo

internal enum class SheetAnchor { Open, Hidden }

internal const val SHEET_DISMISS_POSITION_FRACTION = 0.35f
internal val SHEET_DISMISS_VELOCITY_THRESHOLD = 350.dp
private const val CONTENT_SCROLL_HIGH_REFRESH_HOLD_MS = 250L

/**
 * Resolves the resting anchor after a drag or fling ends.
 *
 * Velocity takes precedence when strong enough to express directional intent, allowing short
 * flicks to dismiss or snap back open; otherwise the 35% positional threshold decides.
 */
internal fun resolveSheetTarget(
    offsetPx: Float,
    dismissDistancePx: Float,
    velocityPxPerSec: Float,
    positionalThresholdFraction: Float = SHEET_DISMISS_POSITION_FRACTION,
    velocityThresholdPxPerSec: Float,
): SheetAnchor {
    if (dismissDistancePx <= 0f || offsetPx.isNaN()) return SheetAnchor.Open
    if (velocityPxPerSec >= velocityThresholdPxPerSec) return SheetAnchor.Hidden
    if (velocityPxPerSec <= -velocityThresholdPxPerSec) return SheetAnchor.Open
    return if (offsetPx >= dismissDistancePx * positionalThresholdFraction) {
        SheetAnchor.Hidden
    } else {
        SheetAnchor.Open
    }
}

internal fun computeSheetOpenProgress(
    offsetPx: Float,
    dismissDistancePx: Float,
): Float {
    if (dismissDistancePx <= 0f || offsetPx.isNaN()) return 0f
    return (1f - offsetPx / dismissDistancePx).coerceIn(0f, 1f)
}

internal fun computeSheetVisibleHeightPx(
    offsetPx: Float,
    dismissDistancePx: Float,
    isLandscape: Boolean,
): Float {
    if (isLandscape || dismissDistancePx <= 0f || offsetPx.isNaN()) return 0f
    return (dismissDistancePx - offsetPx).coerceIn(0f, dismissDistancePx)
}

@OptIn(ExperimentalFoundationApi::class)
@Stable
internal class AnchoredSheetState(
    density: Density,
    initialIsLandscape: Boolean,
) {
    val anchoredState = AnchoredDraggableState(initialValue = SheetAnchor.Hidden)

    var dismissDistancePx by mutableFloatStateOf(0f)
        private set

    var isLandscape by mutableStateOf(initialIsLandscape)
        private set

    private var hasOpened = false
    private var isClosing = false
    private var isProgrammaticTransition by mutableStateOf(false)
    private var nestedFlingJob: Job? = null

    private val velocityThresholdPx = with(density) { SHEET_DISMISS_VELOCITY_THRESHOLD.toPx() }

    val flingBehavior: TargetedFlingBehavior = object : TargetedFlingBehavior {
        override suspend fun ScrollScope.performFling(
            initialVelocity: Float,
            onRemainingDistanceUpdated: (Float) -> Unit,
        ): Float {
            val currentOffset = anchoredState.offset
            val anchors = anchoredState.anchors
            if (currentOffset.isNaN() || anchors.size == 0) {
                onRemainingDistanceUpdated(0f)
                return 0f
            }
            val target = resolveSheetTarget(
                offsetPx = currentOffset,
                dismissDistancePx = dismissDistancePx,
                velocityPxPerSec = initialVelocity,
                velocityThresholdPxPerSec = velocityThresholdPx,
            )
            val targetOffset = anchors.positionOf(target)
            if (targetOffset.isNaN()) {
                onRemainingDistanceUpdated(0f)
                return 0f
            }
            val travel = targetOffset - currentOffset
            if (abs(travel) <= 0.5f) {
                if (travel != 0f) scrollBy(travel)
                onRemainingDistanceUpdated(0f)
                return 0f
            }
            val isFastDirectionalFlick = when (target) {
                SheetAnchor.Hidden -> initialVelocity >= velocityThresholdPx
                SheetAnchor.Open -> initialVelocity <= -velocityThresholdPx
            }
            val spec: AnimationSpec<Float> = when (target) {
                SheetAnchor.Hidden -> if (isFastDirectionalFlick) GyroMotion.fastSpatialPxSpring else GyroMotion.sheetExitSpring
                SheetAnchor.Open -> if (isFastDirectionalFlick) GyroMotion.defaultSpatialPxSpring else GyroMotion.sheetEnterSpring
            }
            var previousValue = currentOffset
            animate(
                initialValue = currentOffset,
                targetValue = targetOffset,
                initialVelocity = initialVelocity,
                animationSpec = spec,
            ) { value, _ ->
                val delta = value - previousValue
                val consumed = scrollBy(delta)
                previousValue += consumed
                onRemainingDistanceUpdated(targetOffset - previousValue)
            }
            val residual = targetOffset - anchoredState.offset
            if (!residual.isNaN() && abs(residual) <= 1f && residual != 0f) {
                scrollBy(residual)
            }
            onRemainingDistanceUpdated(0f)
            return 0f
        }
    }

    val openProgress: Float
        get() = computeSheetOpenProgress(anchoredState.offset, dismissDistancePx)

    val visibleHeightPx: Float
        get() = computeSheetVisibleHeightPx(anchoredState.offset, dismissDistancePx, isLandscape)

    val portraitMetrics: PortraitSheetMetrics
        get() = if (isLandscape || dismissDistancePx <= 0f || anchoredState.offset.isNaN()) {
            PortraitSheetMetrics.Empty
        } else {
            val visible = computeSheetVisibleHeightPx(anchoredState.offset, dismissDistancePx, false)
            PortraitSheetMetrics(
                visibleHeightPx = visible,
                fullHeightPx = dismissDistancePx,
                openProgress = (visible / dismissDistancePx).coerceIn(0f, 1f),
            )
        }

    val isDisplacedFromOpen: Boolean
        get() = anchoredState.offset.let { !it.isNaN() && it > 0.5f }

    val isMotionActive: Boolean
        get() {
            if (isProgrammaticTransition || anchoredState.isAnimationRunning) return true
            val offset = anchoredState.offset
            return dismissDistancePx > 0f &&
                !offset.isNaN() &&
                offset > 0.5f &&
                offset < dismissDistancePx - 0.5f
        }

    fun setClosingTarget(closing: Boolean) {
        isClosing = closing
    }

    fun updateBounds(distancePx: Float, landscape: Boolean) {
        if (distancePx <= 0f) return
        // Freeze anchors during exit: avoids portrait system-bar restore or outer recomposition triggering updateAnchors and causing a snap/jump that breaks the exit spring.
        if (isClosing && !anchoredState.offset.isNaN()) return
        val uninitialized = anchoredState.offset.isNaN()
        val orientationChanged = isLandscape != landscape
        val distanceChanged = abs(distancePx - dismissDistancePx) > 0.5f
        isLandscape = landscape
        dismissDistancePx = distancePx
        if (!uninitialized && !orientationChanged && !distanceChanged) return
        val newAnchors = DraggableAnchors {
            SheetAnchor.Open at 0f
            SheetAnchor.Hidden at distancePx
        }
        val newTarget = if (uninitialized || !hasOpened) {
            SheetAnchor.Hidden
        } else {
            SheetAnchor.Open
        }
        anchoredState.updateAnchors(newAnchors, newTarget)
    }

    fun dispatchNestedDelta(deltaY: Float): Float {
        if (anchoredState.offset.isNaN() || isClosing) return 0f
        nestedFlingJob?.cancel()
        nestedFlingJob = null
        return anchoredState.dispatchRawDelta(deltaY)
    }

    suspend fun performNestedFling(velocityY: Float): Float {
        if (anchoredState.offset.isNaN() || isClosing) return 0f
        nestedFlingJob = currentCoroutineContext()[Job]
        var leftoverVelocity = velocityY
        try {
            anchoredState.anchoredDrag { anchors ->
                val minPos = anchors.minPosition()
                val maxPos = anchors.maxPosition()
                val scrollScope = object : ScrollScope {
                    override fun scrollBy(pixels: Float): Float {
                        val current = anchoredState.offset
                        if (current.isNaN()) return 0f
                        val next = (current + pixels).coerceIn(minPos, maxPos)
                        val consumed = next - current
                        dragTo(next)
                        return consumed
                    }
                }
                with(flingBehavior) {
                    leftoverVelocity = scrollScope.performFling(velocityY)
                }
            }
        } finally {
            nestedFlingJob = null
        }
        return velocityY - leftoverVelocity
    }

    suspend fun open() {
        isClosing = false
        isProgrammaticTransition = true
        try {
            snapshotFlow { !anchoredState.offset.isNaN() && dismissDistancePx > 0f }.first { it }
            hasOpened = true
            try {
                animateToAnchor(SheetAnchor.Open, GyroMotion.sheetEnterSpring)
            } catch (_: CancellationException) {
                currentCoroutineContext().ensureActive()
            }
        } finally {
            isProgrammaticTransition = false
        }
    }

    suspend fun close() {
        isClosing = true
        nestedFlingJob?.cancel()
        nestedFlingJob = null
        val startOffset = anchoredState.offset
        if (startOffset.isNaN() || dismissDistancePx <= 0f) return
        if (startOffset >= dismissDistancePx - 0.5f) return
        isProgrammaticTransition = true
        try {
            animateToAnchor(SheetAnchor.Hidden, GyroMotion.sheetExitSpring)
        } finally {
            isProgrammaticTransition = false
        }
    }

    private suspend fun animateToAnchor(
        target: SheetAnchor,
        spec: AnimationSpec<Float>,
    ) {
        anchoredState.anchoredDrag(targetValue = target) { anchors, latestTarget ->
            val targetOffset = anchors.positionOf(latestTarget)
            val startOffset = anchoredState.offset
            if (!targetOffset.isNaN() && !startOffset.isNaN() && abs(targetOffset - startOffset) > 0.5f) {
                animate(
                    initialValue = startOffset,
                    targetValue = targetOffset,
                    initialVelocity = 0f,
                    animationSpec = spec,
                ) { value, velocity ->
                    dragTo(value, velocity)
                }
            }
            if (!targetOffset.isNaN()) {
                dragTo(targetOffset, 0f)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.anchoredSheetLayout(
    sheetState: AnchoredSheetState,
    isLandscape: Boolean,
): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val distance = if (isLandscape) placeable.width.toFloat() else placeable.height.toFloat()
    if (!isLookingAhead && distance > 0f) {
        sheetState.updateBounds(distance, isLandscape)
    }
    layout(placeable.width, placeable.height) {
        val offset = sheetState.anchoredState.offset
        val shift = if (offset.isNaN()) distance else offset
        if (isLandscape) {
            placeable.placeRelative(shift.roundToInt(), 0)
        } else {
            placeable.place(0, shift.roundToInt())
        }
    }
}

/**
 * Unified custom-anchor sheet shell built on Compose 1.12 [AnchoredDraggableState] + [snapFlingBehavior],
 * taking over enter/exit animations, drag tracking, velocity-sensitive fling, scrim alpha and portrait video avoidance.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun AnchoredSheetScaffold(
    visible: Boolean,
    isLandscape: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    heightFraction: Float = 0.45f,
    onBindSheetMetricsProvider: (() -> PortraitSheetMetrics) -> Unit = {},
    onUnbindSheetMetricsProvider: (() -> PortraitSheetMetrics) -> Unit = {},
    onSheetMotionActiveChanged: (Boolean) -> Unit = {},
    onHidden: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val screenHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }

    val sheetState = remember(density) {
        AnchoredSheetState(density = density, initialIsLandscape = isLandscape)
    }
    sheetState.setClosingTarget(!visible)

    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val latestOnHidden by rememberUpdatedState(onHidden)
    val latestOnSheetMotionActiveChanged by rememberUpdatedState(onSheetMotionActiveChanged)

    var isContentScrolling by remember { mutableStateOf(false) }
    val lastContentScrollMs = remember { LongArray(1) }
    val notifyContentScroll = remember {
        {
            lastContentScrollMs[0] = SystemClock.uptimeMillis()
            if (!isContentScrolling) {
                isContentScrolling = true
            }
        }
    }
    LaunchedEffect(isContentScrolling) {
        if (!isContentScrolling) return@LaunchedEffect
        while (true) {
            val remaining = CONTENT_SCROLL_HIGH_REFRESH_HOLD_MS -
                (SystemClock.uptimeMillis() - lastContentScrollMs[0])
            if (remaining <= 0L) {
                isContentScrolling = false
                break
            }
            delay(remaining)
        }
    }

    val isMotionActive by remember(sheetState) {
        derivedStateOf { sheetState.isMotionActive || isContentScrolling }
    }
    LaunchedEffect(isMotionActive) {
        latestOnSheetMotionActiveChanged(isMotionActive)
    }
    DisposableEffect(Unit) {
        onDispose {
            latestOnSheetMotionActiveChanged(false)
        }
    }

    val metricsProvider: () -> PortraitSheetMetrics = remember(sheetState) {
        { sheetState.portraitMetrics }
    }
    DisposableEffect(metricsProvider) {
        onBindSheetMetricsProvider(metricsProvider)
        onDispose {
            onUnbindSheetMetricsProvider(metricsProvider)
        }
    }

    LaunchedEffect(visible, sheetState) {
        if (visible) {
            sheetState.open()
            snapshotFlow {
                sheetState.anchoredState.settledValue == SheetAnchor.Hidden &&
                    sheetState.anchoredState.targetValue == SheetAnchor.Hidden &&
                    sheetState.openProgress <= 0.005f
            }.first { it }
            latestOnDismiss()
        } else {
            sheetState.close()
            latestOnHidden()
        }
    }

    // In portrait the content list and sheet share vertical scroll: leftover scroll at the list top pulls the sheet down,
    // and once the sheet leaves Open, all vertical drags and flings belong to the sheet.
    val nestedScrollConnection = remember(sheetState, isLandscape, notifyContentScroll) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available != Offset.Zero) {
                    notifyContentScroll()
                }
                if (isLandscape || source != NestedScrollSource.UserInput) return Offset.Zero
                if (!sheetState.isDisplacedFromOpen) return Offset.Zero
                return Offset(0f, sheetState.dispatchNestedDelta(available.y))
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (consumed != Offset.Zero || available != Offset.Zero) {
                    notifyContentScroll()
                }
                if (isLandscape || source != NestedScrollSource.UserInput) return Offset.Zero
                if (available.y <= 0f) return Offset.Zero
                return Offset(0f, sheetState.dispatchNestedDelta(available.y))
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (available != Velocity.Zero) {
                    notifyContentScroll()
                }
                if (isLandscape) return Velocity.Zero
                if (!sheetState.isDisplacedFromOpen || sheetState.openProgress <= 0.005f) {
                    return Velocity.Zero
                }
                sheetState.performNestedFling(available.y)
                return available
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (consumed != Velocity.Zero || available != Velocity.Zero) {
                    notifyContentScroll()
                }
                if (isLandscape) return Velocity.Zero
                if (!sheetState.isDisplacedFromOpen || sheetState.openProgress <= 0.005f) {
                    return Velocity.Zero
                }
                sheetState.performNestedFling(available.y)
                return available
            }
        }
    }

    // Landscape sheet width follows the window (42%); a 340dp lower bound keeps the 10-band equalizer and controls uncrowded,
    // a 400dp upper bound avoids covering half the screen and blocking video.
    val landscapeDrawerWidth = with(LocalDensity.current) {
        val windowWidth = LocalWindowInfo.current.containerSize.width.toDp()
        minOf(400.dp, maxOf(340.dp, windowWidth * 0.42f))
    }
    val sheetModifier = if (isLandscape) {
        Modifier
            .fillMaxHeight()
            .width(landscapeDrawerWidth)
    } else {
        Modifier
            .fillMaxWidth()
            .heightIn(max = screenHeight * heightFraction)
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Transparent full-screen tap layer: tapping empty space still closes the sheet without dimming the video.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = visible,
                    onClick = onDismiss,
                )
        )

        // anchoredDraggable must precede anchoredSheetLayout so the touch coordinate system stays stable without jitter.
        Box(
            modifier = sheetModifier
                .preferredFrameRate(if (isMotionActive) FrameRateCategory.High else FrameRateCategory.Default)
                .align(if (isLandscape) Alignment.CenterEnd else Alignment.BottomCenter)
                .nestedScroll(nestedScrollConnection)
                .anchoredDraggable(
                    state = sheetState.anchoredState,
                    orientation = if (isLandscape) Orientation.Horizontal else Orientation.Vertical,
                    enabled = visible,
                    overscrollEffect = null,
                    flingBehavior = sheetState.flingBehavior,
                )
                .anchoredSheetLayout(
                    sheetState = sheetState,
                    isLandscape = isLandscape,
                )
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (isLandscape) Modifier.fillMaxHeight() else Modifier)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
                shape = if (isLandscape) {
                    RoundedCornerShape(
                        topStart = GyroDimens.SideSheetRadius,
                        bottomStart = GyroDimens.SideSheetRadius,
                    )
                } else {
                    GyroShapes.Sheet
                },
                color = if (isLandscape) {
                    // Landscape floats over video: use the player profile translucent panel; never hand-tune alpha.
                    GyroPlayer.Tokens.sheetBackgroundTranslucent
                } else {
                    GyroPlayer.Tokens.sheetBackground
                },
                contentColor = GyroColors.TextPrimary,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (!isLandscape) {
                                Modifier
                                    .windowInsetsPadding(
                                        WindowInsets.navigationBars
                                            .union(WindowInsets.ime)
                                            .only(WindowInsetsSides.Bottom),
                                    )
                                    .padding(top = 8.dp, bottom = 16.dp)
                            } else {
                                Modifier
                                    .windowInsetsPadding(
                                        WindowInsets.displayCutout
                                            .union(WindowInsets.navigationBars)
                                            .only(WindowInsetsSides.End)
                                    )
                                    .windowInsetsPadding(
                                        WindowInsets.displayCutout
                                            .union(WindowInsets.statusBars)
                                            .only(WindowInsetsSides.Top),
                                    )
                                    // Landscape uses a full-height side sheet; the bottom only avoids the actually visible navigation bar (also handling the 180-degree reversed cutout edge).
                                    // IgnoringVisibility keeps reserving the bar height even during immersive playback (bar hidden),
                                    // which stacks with the content's own bottom padding to create an obvious empty gap.
                                    .windowInsetsPadding(
                                        WindowInsets.displayCutout
                                            .union(WindowInsets.navigationBars)
                                            .union(WindowInsets.ime)
                                            .only(WindowInsetsSides.Bottom),
                                    )
                                    .padding(top = 8.dp, bottom = 8.dp)
                            }
                        )
                ) {
                    // Disable content overscroll: continued pulls at the list top go straight to nestedScroll driving the sheet,
                    // avoiding a stretch-rebound that makes the feel lag.
                    // When the landscape sheet floats over video, provide the translucent sheet palette uniformly so inner cards and components match.
                    val baseScheme = LocalGyroColorScheme.current
                    val playerTokens = GyroPlayer.Tokens
                    val contentColorScheme = remember(isLandscape, baseScheme, playerTokens) {
                        if (isLandscape) playerTokens.translucentSheetColorScheme(baseScheme) else baseScheme
                    }
                    CompositionLocalProvider(
                        LocalOverscrollFactory provides null,
                        LocalGyroColorScheme provides contentColorScheme,
                    ) {
                        content()
                    }
                }
            }
        }
    }
}
