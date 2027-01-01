package dev.gyro.core.designsystem.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

internal const val BounceResistance: Float = 0.55f
internal val BounceMaxOffset: Dp = 120.dp

private const val BounceFlingVelocityThreshold: Float = 250f
private const val BounceFlingVelocityScale: Float = 0.30f
private const val BounceMaxImpulseVelocityFactor: Float = 18f

/** Asymptotic damping mapping: monotonically increasing and never hitting a hard cap, so continued dragging cannot rebound or reset. */
internal fun rubberBand(
    rawPx: Float,
    maxOffsetPx: Float,
    resistance: Float = BounceResistance,
): Float {
    if (rawPx == 0f || maxOffsetPx <= 0f) return 0f
    val absRaw = abs(rawPx)
    val scaled = resistance * absRaw
    val mag = (scaled * maxOffsetPx) / (maxOffsetPx + scaled)
    return if (rawPx >= 0f) mag else -mag
}

/** Inverse of [rubberBand], keeping position continuous when the gesture is re-captured mid-rebound. */
internal fun inverseRubberBand(
    visualPx: Float,
    maxOffsetPx: Float,
    resistance: Float = BounceResistance,
): Float {
    if (visualPx == 0f || maxOffsetPx <= 0f) return 0f
    val clamped = abs(visualPx).coerceAtMost(maxOffsetPx * 0.98f)
    val mag = (maxOffsetPx * clamped) / (resistance * (maxOffsetPx - clamped))
    return if (visualPx >= 0f) mag else -mag
}

@Composable
fun rememberGyroBounceOverscrollFactory(
    maxOffset: Dp = BounceMaxOffset,
): OverscrollFactory {
    val density = LocalDensity.current
    val maxOffsetPx = with(density) { maxOffset.toPx() }
    return remember(maxOffsetPx) {
        GyroBounceOverscrollFactory(maxOffsetPx = maxOffsetPx)
    }
}

internal data class GyroBounceOverscrollFactory(
    private val maxOffsetPx: Float,
) : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect =
        GyroBounceOverscrollEffect(maxOffsetPx = maxOffsetPx)
}

internal class GyroBounceOverscrollEffect(
    private val maxOffsetPx: Float,
) : OverscrollEffect {
    private var activeBounceJob: Job? = null

    internal var rawPullX: Float = 0f
    internal var rawPullY: Float = 0f

    internal var visualOffsetX: Float by mutableFloatStateOf(0f)
    internal var visualOffsetY: Float by mutableFloatStateOf(0f)

    override val isInProgress: Boolean
        get() = abs(visualOffsetX) > 0.5f || abs(visualOffsetY) > 0.5f

    override val node: DelegatableNode = object : Modifier.Node(), LayoutModifierNode {
        override fun MeasureScope.measure(
            measurable: Measurable,
            constraints: Constraints,
        ): MeasureResult {
            val placeable = measurable.measure(constraints)
            return layout(placeable.width, placeable.height) {
                placeable.placeWithLayer(IntOffset.Zero) {
                    translationX = visualOffsetX
                    translationY = visualOffsetY
                }
            }
        }
    }

    override fun applyToScroll(
        delta: Offset,
        source: NestedScrollSource,
        performScroll: (Offset) -> Offset,
    ): Offset {
        if (source != NestedScrollSource.UserInput) {
            return performScroll(delta)
        }

        activeBounceJob?.cancel()
        activeBounceJob = null

        val (preX, unwoundX) = unwindAxis(rawPullX, delta.x)
        val (preY, unwoundY) = unwindAxis(rawPullY, delta.y)
        rawPullX = unwoundX
        rawPullY = unwoundY

        val preConsumed = Offset(preX, preY)
        val remaining = delta - preConsumed
        val scrollConsumed = performScroll(remaining)
        val leftover = remaining - scrollConsumed

        // Ignore sub-pixel rounding residuals while the list is actively scrolling in the middle.
        val absorbX = if (leftover.x != 0f && (scrollConsumed.x == 0f || abs(leftover.x) > 1f)) {
            leftover.x
        } else {
            0f
        }
        val absorbY = if (leftover.y != 0f && (scrollConsumed.y == 0f || abs(leftover.y) > 1f)) {
            leftover.y
        } else {
            0f
        }

        if (absorbX != 0f) {
            rawPullX += absorbX
        }
        if (absorbY != 0f) {
            rawPullY += absorbY
        }

        visualOffsetX = rubberBand(rawPullX, maxOffsetPx)
        visualOffsetY = rubberBand(rawPullY, maxOffsetPx)

        return preConsumed + scrollConsumed + Offset(absorbX, absorbY)
    }

    override suspend fun applyToFling(
        velocity: Velocity,
        performFling: suspend (Velocity) -> Velocity,
    ) {
        val hadPullX = abs(visualOffsetX) > 0.5f
        val hadPullY = abs(visualOffsetY) > 0.5f

        if (!hadPullX) {
            rawPullX = 0f
            visualOffsetX = 0f
        }
        if (!hadPullY) {
            rawPullY = 0f
            visualOffsetY = 0f
        }

        if (hadPullX || hadPullY) {
            coroutineScope {
                val unoverscrolledVelocity = Velocity(
                    x = if (hadPullX) 0f else velocity.x,
                    y = if (hadPullY) 0f else velocity.y,
                )
                if (unoverscrolledVelocity != Velocity.Zero) {
                    launch { performFling(unoverscrolledVelocity) }
                }
                runBounceAnimation {
                    if (hadPullX) {
                        launch { springBackX(velocity.x) }
                    }
                    if (hadPullY) {
                        launch { springBackY(velocity.y) }
                    }
                }
            }
            return
        }

        val consumed = performFling(velocity)
        val available = velocity - consumed
        val bounceX = abs(available.x) > BounceFlingVelocityThreshold
        val bounceY = abs(available.y) > BounceFlingVelocityThreshold
        if (!bounceX && !bounceY) return

        runBounceAnimation {
            if (bounceX) {
                launch { impulseBounceX(available.x) }
            }
            if (bounceY) {
                launch { impulseBounceY(available.y) }
            }
        }
    }

    private suspend fun runBounceAnimation(block: suspend CoroutineScope.() -> Unit) {
        activeBounceJob?.cancel()
        coroutineScope {
            val job = launch(block = block)
            activeBounceJob = job
            try {
                job.join()
            } finally {
                if (activeBounceJob === job) {
                    activeBounceJob = null
                }
            }
        }
    }

    internal fun inwardReleaseVelocity(currentVisual: Float, releaseVelocity: Float): Float {
        if (currentVisual == 0f || releaseVelocity == 0f) return 0f
        if ((currentVisual > 0f) == (releaseVelocity > 0f)) return 0f
        val maxVel = maxOffsetPx * BounceMaxImpulseVelocityFactor
        return (releaseVelocity * BounceResistance).coerceIn(-maxVel, maxVel)
    }

    private suspend fun springBackX(releaseVelocity: Float) {
        animate(
            initialValue = visualOffsetX,
            targetValue = 0f,
            initialVelocity = inwardReleaseVelocity(visualOffsetX, releaseVelocity),
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = 320f,
            ),
        ) { value, _ ->
            visualOffsetX = value
            rawPullX = inverseRubberBand(value, maxOffsetPx)
        }
        visualOffsetX = 0f
        rawPullX = 0f
    }

    private suspend fun springBackY(releaseVelocity: Float) {
        animate(
            initialValue = visualOffsetY,
            targetValue = 0f,
            initialVelocity = inwardReleaseVelocity(visualOffsetY, releaseVelocity),
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = 320f,
            ),
        ) { value, _ ->
            visualOffsetY = value
            rawPullY = inverseRubberBand(value, maxOffsetPx)
        }
        visualOffsetY = 0f
        rawPullY = 0f
    }

    private suspend fun impulseBounceX(availableVelocity: Float) {
        val maxVel = maxOffsetPx * BounceMaxImpulseVelocityFactor
        val initVel = (availableVelocity * BounceFlingVelocityScale).coerceIn(-maxVel, maxVel)
        animate(
            initialValue = 0f,
            targetValue = 0f,
            initialVelocity = initVel,
            animationSpec = spring(
                dampingRatio = 0.85f,
                stiffness = 380f,
            ),
        ) { value, _ ->
            rawPullX = value
            visualOffsetX = rubberBand(value, maxOffsetPx)
        }
        rawPullX = 0f
        visualOffsetX = 0f
    }

    private suspend fun impulseBounceY(availableVelocity: Float) {
        val maxVel = maxOffsetPx * BounceMaxImpulseVelocityFactor
        val initVel = (availableVelocity * BounceFlingVelocityScale).coerceIn(-maxVel, maxVel)
        animate(
            initialValue = 0f,
            targetValue = 0f,
            initialVelocity = initVel,
            animationSpec = spring(
                dampingRatio = 0.85f,
                stiffness = 380f,
            ),
        ) { value, _ ->
            rawPullY = value
            visualOffsetY = rubberBand(value, maxOffsetPx)
        }
        rawPullY = 0f
        visualOffsetY = 0f
    }

    private fun unwindAxis(raw: Float, delta: Float): Pair<Float, Float> {
        val consumed = when {
            raw > 0f && delta < 0f -> maxOf(delta, -raw)
            raw < 0f && delta > 0f -> minOf(delta, -raw)
            else -> return 0f to raw
        }
        val nextRaw = raw + consumed
        return consumed to (if (abs(nextRaw) < 0.01f) 0f else nextRaw)
    }
}
