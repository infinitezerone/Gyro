package dev.gyro.feature.player.gesture

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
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
        val down = awaitFirstDown(requireUnconsumed = false)
        if (consumeDown) {
            down.consume()
        }
        val width = size.width.toFloat()
        if (width <= 0f) return@awaitEachGesture

        val policy = verticalPolicyProvider()
        var axis: DragAxis? = null

        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull() ?: break
            if (change.pressed) {
                val dx = change.position.x - down.position.x
                val dy = change.position.y - down.position.y
                val dismissThreshold = pullDownDismissThresholdPxProvider()
                if (dismissThreshold > 0f && dy >= dismissThreshold && dy > abs(dx)) {
                    change.consume()
                    onPullDownDismiss()
                    break
                }
                if (axis == null) {
                    if (!consumeDown && change.isConsumed) break
                    when (
                        resolveScrubMove(
                            dx = dx,
                            dy = dy,
                            touchSlopPx = touchSlopPx,
                            horizontalCommitFactor = horizontalCommitFactor,
                            verticalPolicy = policy,
                            pullUpThresholdPx = pullUpThresholdPx,
                        )
                    ) {
                        ScrubMoveDecision.YIELD_VERTICAL -> {
                            axis = DragAxis.VERTICAL
                            break
                        }
                        ScrubMoveDecision.TRIGGER_PULL_UP -> {
                            axis = DragAxis.VERTICAL
                            change.consume()
                            onPullUpPreciseSeek()
                        }
                        ScrubMoveDecision.LOCK_HORIZONTAL -> {
                            axis = DragAxis.HORIZONTAL
                            change.consume()
                            scrubState.begin(fractionForX(change.position.x, width))
                        }
                        ScrubMoveDecision.UNDECIDED,
                        ScrubMoveDecision.DISMISS_PULL_DOWN -> Unit
                    }
                }
                if (axis == DragAxis.HORIZONTAL) {
                    change.consume()
                    scrubState.update(fractionForX(change.position.x, width))
                }
            } else {
                if (axis == DragAxis.HORIZONTAL) {
                    change.consume()
                    val fraction = scrubState.fraction
                    scrubState.end(fraction)
                    onSeekFraction(fraction)
                } else if (axis == DragAxis.VERTICAL) {
                    change.consume()
                    scrubState.end(scrubState.fraction)
                } else if (
                    isScrubTapRelease(
                        dx = change.position.x - down.position.x,
                        dy = change.position.y - down.position.y,
                        touchSlopPx = touchSlopPx,
                        isConsumed = !consumeDown && change.isConsumed,
                    )
                ) {
                    change.consume()
                    val tapFraction = fractionForX(down.position.x, width)
                    scrubState.begin(tapFraction)
                    scrubState.end(tapFraction)
                    onSeekFraction(tapFraction)
                }
                break
            }
        }
    }
}
