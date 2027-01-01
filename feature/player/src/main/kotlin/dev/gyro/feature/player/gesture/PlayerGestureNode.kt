package dev.gyro.feature.player.gesture

import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import dev.gyro.core.model.PlayerGestureConfig

enum class DragMode {
    UNDETERMINED,
    VERTICAL_BRIGHTNESS,
    VERTICAL_VOLUME,
    VERTICAL_SWITCH_VIDEO,
    HORIZONTAL_SEEK,
    PAN_ZOOM
}

/**
 * Who owns the current pointer sequence, as one value instead of four booleans that had to agree.
 *
 * The old shape (`isLongPressing`, `isPinnedToMultiTouch`, `hasPassedTouchSlop`, `drag`) described
 * the same state machine but let illegal combinations be written down: nothing stopped a pinned
 * pinch and a committed drag from being true at once. Here the states are exclusive by construction,
 * and every branch of the detector is a `when` over this.
 */
private sealed interface Phase {
    /** Finger down, nothing decided: tap, long press and drag are all still possible. */
    data object Pending : Phase

    /** Long-press speed boost owns the sequence until the finger lifts. */
    data object SpeedBoost : Phase

    /** Pinch/pan owns the sequence until every finger is released. */
    data object Zooming : Phase

    /** Touch slop crossed, axis not yet clear. Taps are already cancelled; the drag is not committed. */
    data object Arbitrating : Phase

    /**
     * A single-finger drag is committed: [owner] is the only pointer allowed to drive it, and [mode]
     * decides which handler runs (seek / brightness / volume / pan).
     *
     * Ownership is explicit because "which finger owns this gesture" cannot be re-derived from the
     * event stream: `event.changes` is ordered by pointer id, not by who started the gesture, and once
     * the owner lifts the next pointer would silently inherit the drag (jumping the playhead to its
     * position).
     */
    data class Dragging(val owner: PointerId, val mode: DragMode) : Phase
}

/**
 * Modern Modifier.Node implementation for player gestures.
 * Provides high-performance gesture discrimination without lambda recomposition churn,
 * supporting customizable sensitivity, side swapping, and individual toggles.
 */
class PlayerGestureNode(
    var config: PlayerGestureConfig,
    var callbacks: PlayerGestureCallbacks
) : DelegatingNode(), PointerInputModifierNode {

    // Double-tap accumulator & HUD dismiss state
    private var doubleTapJob: Job? = null
    private var singleTapJob: Job? = null
    private var accumulatedSeconds: Int = 0
    private var doubleTapSide: DoubleTapSide? = null
    private var doubleTapToken: Long = 0L
    private var doubleTapBasePosMs: Long = 0L
    private var lastTapTimestamp: Long = 0L
    private var lastTapPosition: Offset = Offset.Zero

    private val pointerInputNode = delegate(
        SuspendingPointerInputModifierNode {
            detectGestures()
        }
    )

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize
    ) {
        pointerInputNode.onPointerEvent(pointerEvent, pass, bounds)
    }

    override fun onCancelPointerInput() {
        pointerInputNode.onCancelPointerInput()
    }

    fun update(newConfig: PlayerGestureConfig, newCallbacks: PlayerGestureCallbacks) {
        val needsReset = this.config.isLocked != newConfig.isLocked ||
            this.config.isPlaybackReadyForGestures != newConfig.isPlaybackReadyForGestures
        this.config = newConfig
        this.callbacks = newCallbacks
        if (needsReset) {
            // A pending single/double-tap timer must not fire after the player stops being a
            // gesture target (error, first-frame init, lock) - it would seek a file that never
            // decoded or reveal controls from a gesture that is no longer valid.
            cancelTapTimers()
            pointerInputNode.resetPointerInputHandler()
        }
    }

    override fun onDetach() {
        cancelTapTimers()
    }

    private fun cancelTapTimers() {
        lastTapTimestamp = 0L
        lastTapPosition = Offset.Zero
        singleTapJob?.cancel()
        singleTapJob = null
        doubleTapJob?.cancel()
        doubleTapJob = null
    }

    private inner class GestureSequenceState(
        val downPosition: Offset,
        val containerSize: IntSize,
        val touchSlop: Float,
        val isEdgeExclusion: Boolean,
        val isOutsidePortraitActiveZone: Boolean,
        val isInGuardZone: Boolean,
        initialDragStartPosMs: Long,
    ) {
        var phase: Phase = Phase.Pending
        var rotationUnlocked = false
        var accumulatedRotation = 0f
        var dragStartPosMs = initialDragStartPosMs
        var lastSeekTargetMs = initialDragStartPosMs
        var seekAnchorX = 0f
        var longPressJob: Job? = null
        var completedNormally = false

        fun cancelLongPress() {
            longPressJob?.cancel()
            longPressJob = null
        }
    }

    private suspend fun PointerInputScope.detectGestures() {
        awaitEachGesture {
            if (config.isLocked) {
                awaitLockedModeTap()
                return@awaitEachGesture
            }
            if (!config.isPlaybackReadyForGestures) {
                awaitNotReadyTap()
                return@awaitEachGesture
            }

            // Only capture unconsumed touches so on-screen controls (scrub bar, buttons) take priority
            val down = awaitFirstDown(requireUnconsumed = true)
            val downTimestamp = SystemClock.uptimeMillis()
            val downPosition = down.position
            val touchSlop = viewConfiguration.touchSlop
            val isOutsidePortraitActiveZone = isOutsidePortraitZone(downPosition, size.height)
            val state = GestureSequenceState(
                downPosition = downPosition,
                containerSize = size,
                touchSlop = touchSlop,
                isEdgeExclusion = downPosition.x < config.edgeExclusionPx ||
                    downPosition.x > size.width - config.edgeExclusionPx,
                isOutsidePortraitActiveZone = isOutsidePortraitActiveZone,
                isInGuardZone = isInControlsBrightnessVolumeGuardZone(
                    downPosition = downPosition,
                    containerSize = size,
                    controlsVisible = callbacks.areControlsVisible(),
                    metrics = callbacks.getControlsGestureGuardMetrics(),
                ),
                initialDragStartPosMs = callbacks.getCurrentPositionMs(),
            )
            state.longPressJob = launchLongPressIfEligible(state)

            var shouldEvaluateTap = false
            try {
                val yieldedToPager = trackActiveGestureLoop(state)
                if (yieldedToPager) {
                    state.completedNormally = true
                    return@awaitEachGesture
                }
                shouldEvaluateTap = finishEndedPhase(state)
                state.completedNormally = true
            } finally {
                if (!state.completedNormally) {
                    cleanupInterruptedGesture(state)
                }
            }

            if (shouldEvaluateTap) {
                processCleanTap(
                    downTimestamp = downTimestamp,
                    downPosition = downPosition,
                    touchSlop = touchSlop,
                    containerSize = size,
                    isOutsidePortraitActiveZone = isOutsidePortraitActiveZone,
                )
            }
        }
    }

    private suspend fun AwaitPointerEventScope.awaitLockedModeTap() {
        awaitFirstDown(requireUnconsumed = true)
        if (waitForUpOrCancellation() != null) {
            callbacks.onSingleTap()
        }
    }

    private suspend fun AwaitPointerEventScope.awaitNotReadyTap() {
        // Error / first-frame init: never enter double-tap / seek / brightness / volume / zoom.
        val down = awaitFirstDown(requireUnconsumed = true)
        var drift = 0f
        while (true) {
            val event = awaitPointerEvent()
            val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!pointer.pressed) break
            val delta = pointer.position - down.position
            drift = maxOf(drift, hypot(delta.x, delta.y))
        }
        if (drift <= viewConfiguration.touchSlop) {
            callbacks.onSingleTap()
        }
    }

    private fun PointerInputScope.isOutsidePortraitZone(downPosition: Offset, height: Int): Boolean {
        if (size.width >= height) return false
        val topExclusion = with(this) { 48.dp.toPx() }
        val bottomExclusion = with(this) { 56.dp.toPx() }
        return downPosition.y < topExclusion || downPosition.y > height - bottomExclusion
    }

    private fun launchLongPressIfEligible(state: GestureSequenceState): Job? {
        if (!config.isLongPressSpeedEnabled || state.isOutsidePortraitActiveZone || !callbacks.isPlaying()) {
            return null
        }
        return coroutineScope.launch {
            delay(config.longPressTimeoutMs)
            if (state.phase == Phase.Pending && callbacks.isPlaying() && !callbacks.isPanningEnabled()) {
                state.phase = Phase.SpeedBoost
                callbacks.onFastForwardStart(config.longPressSpeed)
                callbacks.hud?.begin(GestureHudState.Speed(config.longPressSpeed))
            }
        }
    }

    private suspend fun AwaitPointerEventScope.trackActiveGestureLoop(state: GestureSequenceState): Boolean {
        while (true) {
            val event = awaitPointerEvent()
            val pressedPointers = event.changes.filter { it.pressed && !it.isConsumed }
            if (pressedPointers.isEmpty()) return false

            maybeEnterPinchZoom(state, pressedPointers.size)
            if (state.phase == Phase.Zooming) {
                dispatchPinchZoom(event, state)
                continue
            }

            val dragging = state.phase as? Phase.Dragging
            if (dragging != null) {
                event.changes.forEach { change ->
                    if (change.id != dragging.owner) change.consume()
                }
            }

            val pointer = if (dragging != null) {
                pressedPointers.firstOrNull { it.id == dragging.owner }
            } else {
                pressedPointers.firstOrNull()
            }
            if (pointer == null) {
                event.changes.forEach { it.consume() }
                return false
            }
            if (state.phase == Phase.SpeedBoost) {
                pointer.consume()
                continue
            }

            val dragDelta = pointer.position - state.downPosition
            maybeCommitSlopPhase(state, pointer, dragDelta)
            if (maybeClaimDragAxis(state, pointer, dragDelta)) {
                return true
            }
            (state.phase as? Phase.Dragging)?.mode?.let { mode ->
                dispatchDraggingMove(state, pointer, mode)
            }
        }
    }

    private fun maybeEnterPinchZoom(state: GestureSequenceState, pressedCount: Int) {
        val currentDrag = state.phase as? Phase.Dragging
        val canClaimPinch = currentDrag == null || currentDrag.mode == DragMode.PAN_ZOOM
        if (state.phase != Phase.Zooming && pressedCount >= 2 && canClaimPinch) {
            val wasBoosting = state.phase == Phase.SpeedBoost
            state.phase = Phase.Zooming
            cancelTapTimers()
            state.cancelLongPress()
            if (wasBoosting) {
                callbacks.onFastForwardEnd()
                callbacks.hud?.end()
            }
        }
    }

    private fun dispatchPinchZoom(event: PointerEvent, state: GestureSequenceState) {
        if (config.isZoomEnabled) {
            val zoomChange = event.calculateZoom()
            val panChange = event.calculatePan()
            val rawRotationChange = event.calculateRotation()
            val rotationChange = if (state.rotationUnlocked) {
                rawRotationChange
            } else {
                state.accumulatedRotation += rawRotationChange
                if (kotlin.math.abs(state.accumulatedRotation) >= ROTATION_SLOP_DEGREES) {
                    state.rotationUnlocked = true
                    state.accumulatedRotation - kotlin.math.sign(state.accumulatedRotation) * ROTATION_SLOP_DEGREES
                } else {
                    0f
                }
            }
            val centroid = event.calculateCentroid(useCurrent = false)
            if (zoomChange != 1f || panChange != Offset.Zero || rotationChange != 0f) {
                val effectiveCentroid = if (centroid != Offset.Unspecified) {
                    centroid
                } else {
                    Offset(state.containerSize.width / 2f, state.containerSize.height / 2f)
                }
                callbacks.onZoomPan(zoomChange, panChange, effectiveCentroid, true, rotationChange)
            }
        }
        event.changes.forEach { if (it.positionChanged()) it.consume() }
    }

    private fun maybeCommitSlopPhase(
        state: GestureSequenceState,
        pointer: PointerInputChange,
        dragDelta: Offset,
    ) {
        if (state.phase != Phase.Pending || hypot(dragDelta.x, dragDelta.y) <= state.touchSlop) return
        cancelTapTimers()
        state.cancelLongPress()
        state.phase = if (config.isZoomEnabled && callbacks.isPanningEnabled() && !state.isOutsidePortraitActiveZone) {
            callbacks.onZoomPan(1.0f, dragDelta, pointer.position, false)
            Phase.Dragging(pointer.id, DragMode.PAN_ZOOM)
        } else {
            Phase.Arbitrating
        }
    }

    /** Returns `true` when vertical drag yields control back to a parent video pager. */
    private fun maybeClaimDragAxis(
        state: GestureSequenceState,
        pointer: PointerInputChange,
        dragDelta: Offset,
    ): Boolean {
        if (state.phase != Phase.Arbitrating ||
            state.isEdgeExclusion ||
            state.isOutsidePortraitActiveZone ||
            callbacks.isPreciseSeeking()
        ) {
            return false
        }
        when (resolveDragAxis(dragDelta.x, dragDelta.y, state.touchSlop, config.isSeekEnabled)) {
            DragAxis.HORIZONTAL -> {
                state.dragStartPosMs = callbacks.getCurrentPositionMs()
                state.lastSeekTargetMs = state.dragStartPosMs
                state.seekAnchorX = pointer.position.x
                state.phase = Phase.Dragging(pointer.id, DragMode.HORIZONTAL_SEEK)
                callbacks.onSeekStart(state.dragStartPosMs)
            }
            DragAxis.VERTICAL -> {
                if (config.verticalSwipeMode == dev.gyro.core.model.VerticalSwipeMode.SWITCH_VIDEO) {
                    cancelTapTimers()
                    state.cancelLongPress()
                    return true
                }
                if (!state.isInGuardZone) {
                    val mode = resolveVerticalDragMode(
                        isLeftSide = state.downPosition.x < state.containerSize.width / 2f,
                        swapVolumeAndBrightness = config.swapVolumeAndBrightness,
                        brightnessEnabled = config.isBrightnessEnabled,
                        volumeEnabled = config.isVolumeEnabled,
                    )
                    state.phase = when (mode) {
                        DragMode.VERTICAL_BRIGHTNESS -> {
                            callbacks.onBrightnessStart()
                            Phase.Dragging(pointer.id, mode)
                        }
                        DragMode.VERTICAL_VOLUME -> {
                            callbacks.onVolumeStart()
                            Phase.Dragging(pointer.id, mode)
                        }
                        else -> Phase.Arbitrating
                    }
                }
            }
            null -> Unit
        }
        return false
    }

    private fun dispatchDraggingMove(
        state: GestureSequenceState,
        pointer: PointerInputChange,
        mode: DragMode,
    ) {
        val posChange = pointer.positionChange()
        when (mode) {
            DragMode.PAN_ZOOM -> {
                pointer.consume()
                if (posChange != Offset.Zero) {
                    callbacks.onZoomPan(1.0f, posChange, pointer.position, false)
                }
            }
            DragMode.HORIZONTAL_SEEK -> {
                pointer.consume()
                val totalDur = callbacks.getDurationMs()
                if (totalDur > 0L) {
                    val deltaRatio = ((pointer.position.x - state.seekAnchorX) / state.containerSize.width)
                        .coerceIn(-1f, 1f)
                    val deltaMs = (deltaRatio * seekSpanMs(totalDur) * config.seekSensitivity).toLong()
                    val targetMs = (state.dragStartPosMs + deltaMs).coerceIn(0L, totalDur)
                    state.lastSeekTargetMs = targetMs
                    callbacks.onSeekUpdate(targetMs, totalDur)
                }
            }
            DragMode.VERTICAL_BRIGHTNESS -> {
                pointer.consume()
                val dragSpan = verticalGestureSpanPx(
                    state.containerSize.width.toFloat(),
                    state.containerSize.height.toFloat(),
                )
                val deltaRatio = ((state.downPosition.y - pointer.position.y) / dragSpan) * config.brightnessSensitivity
                callbacks.onBrightnessUpdate(deltaRatio)
            }
            DragMode.VERTICAL_VOLUME -> {
                pointer.consume()
                val dragSpan = verticalGestureSpanPx(
                    state.containerSize.width.toFloat(),
                    state.containerSize.height.toFloat(),
                )
                val deltaRatio = ((state.downPosition.y - pointer.position.y) / dragSpan) * config.volumeSensitivity
                callbacks.onVolumeUpdate(deltaRatio)
            }
            else -> Unit
        }
    }

    private fun finishEndedPhase(state: GestureSequenceState): Boolean {
        state.cancelLongPress()
        return when (val ended = state.phase) {
            Phase.SpeedBoost -> {
                callbacks.onFastForwardEnd()
                callbacks.hud?.end()
                false
            }
            Phase.Zooming -> {
                cancelTapTimers()
                if (config.isZoomEnabled) callbacks.onSettleZoom()
                false
            }
            Phase.Arbitrating -> {
                cancelTapTimers()
                false
            }
            is Phase.Dragging -> {
                cancelTapTimers()
                if (ended.mode == DragMode.HORIZONTAL_SEEK) callbacks.onSeekEnd(state.lastSeekTargetMs)
                callbacks.hud?.end()
                false
            }
            Phase.Pending -> true
        }
    }

    private fun cleanupInterruptedGesture(state: GestureSequenceState) {
        state.cancelLongPress()
        when (val interrupted = state.phase) {
            Phase.SpeedBoost -> {
                callbacks.onFastForwardEnd()
                callbacks.hud?.end()
            }
            Phase.Zooming -> if (config.isZoomEnabled) callbacks.onSettleZoom()
            is Phase.Dragging -> {
                if (interrupted.mode == DragMode.HORIZONTAL_SEEK) callbacks.onSeekEnd(state.lastSeekTargetMs)
                callbacks.hud?.end()
            }
            Phase.Pending, Phase.Arbitrating -> Unit
        }
    }

    private fun processCleanTap(
        downTimestamp: Long,
        downPosition: Offset,
        touchSlop: Float,
        containerSize: IntSize,
        isOutsidePortraitActiveZone: Boolean,
    ) {
        val now = SystemClock.uptimeMillis()
        if (now - downTimestamp >= config.longPressTimeoutMs) return

        if (callbacks.isPreciseSeeking()) {
            singleTapJob?.cancel()
            singleTapJob = null
            lastTapTimestamp = 0L
            callbacks.onSingleTap()
            return
        }

        val timeDelta = now - lastTapTimestamp
        val tapDist = hypot(downPosition.x - lastTapPosition.x, downPosition.y - lastTapPosition.y)
        val isDoubleTapAccumulating = doubleTapJob?.isActive == true && doubleTapSide != null
        val thirdW = containerSize.width / 3f
        val isLeftSide = downPosition.x < thirdW
        val isRightSide = downPosition.x > containerSize.width - thirdW
        val isSameAccumulatingSide = (isLeftSide && doubleTapSide == DoubleTapSide.LEFT) ||
            (isRightSide && doubleTapSide == DoubleTapSide.RIGHT)

        if (isDoubleTapAccumulating && isSameAccumulatingSide &&
            !isOutsidePortraitActiveZone && config.isDoubleTapSeekEnabled
        ) {
            singleTapJob?.cancel()
            singleTapJob = null
            lastTapTimestamp = 0L
            accumulatedSeconds += config.doubleTapSeekSeconds
            val currentSide = doubleTapSide ?: (if (isLeftSide) DoubleTapSide.LEFT else DoubleTapSide.RIGHT)
            scheduleDoubleTapSeek(currentSide)
            return
        }

        if (timeDelta in 40L..config.doubleTapTimeoutMs && tapDist < touchSlop * 3.5f) {
            handleInitialDoubleTap(isLeftSide, isRightSide, isOutsidePortraitActiveZone)
            return
        }

        flushPendingAccumulatedSeekIfNeeded(isDoubleTapAccumulating)
        lastTapTimestamp = now
        lastTapPosition = downPosition
        singleTapJob?.cancel()
        singleTapJob = coroutineScope.launch {
            delay(config.singleTapDelayMs)
            callbacks.onSingleTap()
        }
    }

    private fun handleInitialDoubleTap(
        isLeftSide: Boolean,
        isRightSide: Boolean,
        isOutsidePortraitActiveZone: Boolean,
    ) {
        singleTapJob?.cancel()
        singleTapJob = null
        lastTapTimestamp = 0L
        if (isOutsidePortraitActiveZone) return
        when {
            isLeftSide && config.isDoubleTapSeekEnabled -> {
                accumulatedSeconds = config.doubleTapSeekSeconds
                doubleTapSide = DoubleTapSide.LEFT
                doubleTapBasePosMs = callbacks.getCurrentPositionMs()
                scheduleDoubleTapSeek(DoubleTapSide.LEFT)
            }
            isRightSide && config.isDoubleTapSeekEnabled -> {
                accumulatedSeconds = config.doubleTapSeekSeconds
                doubleTapSide = DoubleTapSide.RIGHT
                doubleTapBasePosMs = callbacks.getCurrentPositionMs()
                scheduleDoubleTapSeek(DoubleTapSide.RIGHT)
            }
            config.isDoubleTapPlayPauseEnabled -> callbacks.onDoubleTapPlayPause()
        }
    }

    private fun scheduleDoubleTapSeek(side: DoubleTapSide) {
        val deltaMs = if (side == DoubleTapSide.LEFT) -accumulatedSeconds * 1000L else accumulatedSeconds * 1000L
        val duration = callbacks.getDurationMs()
        val targetMs = if (duration > 0L) {
            (doubleTapBasePosMs + deltaMs).coerceIn(0L, duration)
        } else {
            (doubleTapBasePosMs + deltaMs).coerceAtLeast(0L)
        }
        callbacks.hud?.flash(
            GestureHudState.DoubleTap(side, accumulatedSeconds, ++doubleTapToken, targetMs),
            DOUBLE_TAP_HUD_MS,
        )
        doubleTapJob?.cancel()
        doubleTapJob = coroutineScope.launch {
            delay(DOUBLE_TAP_COMMIT_DELAY_MS)
            val seekDelta = if (side == DoubleTapSide.LEFT) -accumulatedSeconds * 1000L else accumulatedSeconds * 1000L
            callbacks.onDoubleTapSeek(seekDelta)
            accumulatedSeconds = 0
            doubleTapSide = null
        }
    }

    private fun flushPendingAccumulatedSeekIfNeeded(isDoubleTapAccumulating: Boolean) {
        if (!isDoubleTapAccumulating) return
        doubleTapJob?.cancel()
        doubleTapJob = null
        val currentSide = doubleTapSide
        if (currentSide != null && accumulatedSeconds > 0) {
            val seekDelta = if (currentSide == DoubleTapSide.LEFT) {
                -accumulatedSeconds * 1000L
            } else {
                accumulatedSeconds * 1000L
            }
            callbacks.onDoubleTapSeek(seekDelta)
        }
        accumulatedSeconds = 0
        doubleTapSide = null
        callbacks.hud?.hide()
    }
}

/**
 * ModifierNodeElement that attaches [PlayerGestureNode] into the Compose layout node hierarchy.
 */
data class PlayerGestureElement(
    val config: PlayerGestureConfig,
    val callbacks: PlayerGestureCallbacks
) : ModifierNodeElement<PlayerGestureNode>() {

    override fun create(): PlayerGestureNode = PlayerGestureNode(config, callbacks)

    override fun update(node: PlayerGestureNode) {
        node.update(config, callbacks)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "playerGestures"
        properties["config"] = config
    }
}


fun Modifier.playerGestures(
    config: PlayerGestureConfig,
    callbacks: PlayerGestureCallbacks
): Modifier = this.then(PlayerGestureElement(config, callbacks))

private const val ROTATION_SLOP_DEGREES = 8f

/**
 * Delay after a single tap to wait for a second tap before committing the seek.
 *
 * Different from [PlayerGestureConfig.doubleTapTimeoutMs]: the latter only decides whether a second tap counts as accumulation,
 * while this delay decides when the seek really happens; the two are independent.
 */
private const val DOUBLE_TAP_COMMIT_DELAY_MS = 650L

/** Linger of the hint after committing a seek, so the user sees where it jumped. */
private const val DOUBLE_TAP_HUD_LINGER_MS = 400L

/** Total time the HUD stays visible, derived from the commit delay so the two numbers cannot drift. */
private const val DOUBLE_TAP_HUD_MS = DOUBLE_TAP_COMMIT_DELAY_MS + DOUBLE_TAP_HUD_LINGER_MS

