package dev.gyro.feature.player.gesture

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import dev.gyro.feature.player.PlayerScrubState
import kotlin.math.abs

internal enum class ScrubVerticalPolicy {
    YIELD_TO_PARENT,
    PULL_UP_TO_PRECISE_SEEK,
    NONE,
}

internal enum class ScrubMoveDecision {
    UNDECIDED,
    LOCK_HORIZONTAL,
    TRIGGER_PULL_UP,
    YIELD_VERTICAL,
    DISMISS_PULL_DOWN,
}

internal fun resolveScrubMove(
    dx: Float,
    dy: Float,
    touchSlopPx: Float,
    horizontalCommitFactor: Float,
    verticalPolicy: ScrubVerticalPolicy,
    pullUpThresholdPx: Float = 0f,
    pullDownDismissThresholdPx: Float = 0f,
): ScrubMoveDecision {
    val absX = abs(dx)
    val absY = abs(dy)
    if (pullDownDismissThresholdPx > 0f && dy >= pullDownDismissThresholdPx && dy > absX) {
        return ScrubMoveDecision.DISMISS_PULL_DOWN
    }
    when (verticalPolicy) {
        ScrubVerticalPolicy.YIELD_TO_PARENT -> {
            if (absY >= touchSlopPx && absY > absX) {
                return ScrubMoveDecision.YIELD_VERTICAL
            }
        }
        ScrubVerticalPolicy.PULL_UP_TO_PRECISE_SEEK -> {
            val pullUpGate = maxOf(pullUpThresholdPx, touchSlopPx)
            if (dy <= -pullUpGate && absY > absX * VERTICAL_DRAG_DOMINANCE) {
                return ScrubMoveDecision.TRIGGER_PULL_UP
            }
        }
        ScrubVerticalPolicy.NONE -> Unit
    }
    if (absX >= touchSlopPx * horizontalCommitFactor && absX > absY * HORIZONTAL_SEEK_DOMINANCE) {
        return ScrubMoveDecision.LOCK_HORIZONTAL
    }
    return ScrubMoveDecision.UNDECIDED
}

internal fun isScrubTapRelease(
    dx: Float,
    dy: Float,
    touchSlopPx: Float,
    isConsumed: Boolean,
): Boolean = !isConsumed && abs(dx) < touchSlopPx && abs(dy) < touchSlopPx

private class ScrubGestureConfig(
    val scrubState: PlayerScrubState,
    val touchSlopPx: Float,
    val consumeDown: Boolean,
    val horizontalCommitFactor: Float,
    val verticalPolicy: ScrubVerticalPolicy,
    val pullUpThresholdPx: Float,
    val pullDownDismissThresholdPxProvider: () -> Float,
    val fractionForX: (x: Float, width: Float) -> Float,
    val onSeekFraction: (Float) -> Unit,
    val onPullUpPreciseSeek: () -> Unit,
    val onPullDownDismiss: () -> Unit,
)

/**
 * Shared scrub-bar pointer arbitration for horizontal scrubbing, vertical pull-up/yield/dismiss,
 * and stationary tap-to-seek without leaking vertical drags into seeks.
 */
internal fun Modifier.scrubBarGesture(
    key1: Any?,
    key2: Any? = Unit,
    enabled: Boolean,
    scrubState: PlayerScrubState,
    touchSlopPx: Float,
    consumeDown: Boolean,
    horizontalCommitFactor: Float,
    verticalPolicyProvider: () -> ScrubVerticalPolicy,
    pullUpThresholdPx: Float = 0f,
    pullDownDismissThresholdPxProvider: () -> Float = { 0f },
    fractionForX: (x: Float, width: Float) -> Float,
    onSeekFraction: (Float) -> Unit,
    onPullUpPreciseSeek: () -> Unit = {},
    onPullDownDismiss: () -> Unit = {},
): Modifier = pointerInput(key1, key2) {
    if (!enabled) return@pointerInput
    awaitEachGesture {
        val config = ScrubGestureConfig(
            scrubState = scrubState,
            touchSlopPx = touchSlopPx,
            consumeDown = consumeDown,
            horizontalCommitFactor = horizontalCommitFactor,
            verticalPolicy = verticalPolicyProvider(),
            pullUpThresholdPx = pullUpThresholdPx,
            pullDownDismissThresholdPxProvider = pullDownDismissThresholdPxProvider,
            fractionForX = fractionForX,
            onSeekFraction = onSeekFraction,
            onPullUpPreciseSeek = onPullUpPreciseSeek,
            onPullDownDismiss = onPullDownDismiss,
        )
        runScrubGestureSession(config)
    }
}

private suspend fun AwaitPointerEventScope.runScrubGestureSession(config: ScrubGestureConfig) {
    val down = awaitFirstDown(requireUnconsumed = false)
    if (config.consumeDown) down.consume()
    val width = size.width.toFloat()
    if (width <= 0f) return

    var axis: DragAxis? = null
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull() ?: break
        if (!change.pressed) {
            handleScrubRelease(change, down, width, axis, config)
            break
        }
        val dx = change.position.x - down.position.x
        val dy = change.position.y - down.position.y
        if (shouldDismissPullDown(dx, dy, config)) {
            change.consume()
            config.onPullDownDismiss()
            break
        }
        if (axis == null) {
            if (!config.consumeDown && change.isConsumed) break
            axis = resolveAndApplyAxis(change, dx, dy, width, config)
            if (axis == DragAxis.VERTICAL && config.verticalPolicy == ScrubVerticalPolicy.YIELD_TO_PARENT) {
                break
            }
        }
        if (axis == DragAxis.HORIZONTAL) {
            change.consume()
            config.scrubState.update(config.fractionForX(change.position.x, width))
        }
    }
}

private fun shouldDismissPullDown(dx: Float, dy: Float, config: ScrubGestureConfig): Boolean {
    val dismissThreshold = config.pullDownDismissThresholdPxProvider()
    return dismissThreshold > 0f && dy >= dismissThreshold && dy > abs(dx)
}

private fun resolveAndApplyAxis(
    change: PointerInputChange,
    dx: Float,
    dy: Float,
    width: Float,
    config: ScrubGestureConfig,
): DragAxis? = when (
    resolveScrubMove(
        dx = dx,
        dy = dy,
        touchSlopPx = config.touchSlopPx,
        horizontalCommitFactor = config.horizontalCommitFactor,
        verticalPolicy = config.verticalPolicy,
        pullUpThresholdPx = config.pullUpThresholdPx,
    )
) {
    ScrubMoveDecision.YIELD_VERTICAL -> DragAxis.VERTICAL
    ScrubMoveDecision.TRIGGER_PULL_UP -> {
        change.consume()
        config.onPullUpPreciseSeek()
        DragAxis.VERTICAL
    }
    ScrubMoveDecision.LOCK_HORIZONTAL -> {
        change.consume()
        config.scrubState.begin(config.fractionForX(change.position.x, width))
        DragAxis.HORIZONTAL
    }
    ScrubMoveDecision.UNDECIDED,
    ScrubMoveDecision.DISMISS_PULL_DOWN -> null
}

private fun handleScrubRelease(
    change: PointerInputChange,
    down: PointerInputChange,
    width: Float,
    axis: DragAxis?,
    config: ScrubGestureConfig,
) {
    when (axis) {
        DragAxis.HORIZONTAL -> {
            change.consume()
            val fraction = config.scrubState.fraction
            config.scrubState.end(fraction, holdPending = true)
            config.onSeekFraction(fraction)
        }
        DragAxis.VERTICAL -> {
            change.consume()
            config.scrubState.end(config.scrubState.fraction)
        }
        null -> if (
            isScrubTapRelease(
                dx = change.position.x - down.position.x,
                dy = change.position.y - down.position.y,
                touchSlopPx = config.touchSlopPx,
                isConsumed = !config.consumeDown && change.isConsumed,
            )
        ) {
            change.consume()
            val tapFraction = config.fractionForX(down.position.x, width)
            config.scrubState.begin(tapFraction)
            config.scrubState.end(tapFraction, holdPending = true)
            config.onSeekFraction(tapFraction)
        }
    }
}
