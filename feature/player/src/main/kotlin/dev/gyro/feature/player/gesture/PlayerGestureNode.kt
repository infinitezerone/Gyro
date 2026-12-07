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
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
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
    private var hudDismissJob: Job? = null
    private var accumulatedSeconds: Int = 0
    private var doubleTapSide: DoubleTapSide? = null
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
        super.onDetach()
    }

    private fun cancelTapTimers() {
        lastTapTimestamp = 0L
        lastTapPosition = Offset.Zero
        singleTapJob?.cancel()
        singleTapJob = null
        doubleTapJob?.cancel()
        doubleTapJob = null
        hudDismissJob?.cancel()
        hudDismissJob = null
    }

    private suspend fun PointerInputScope.detectGestures() {
        awaitEachGesture {
            if (config.isLocked) {
                // In locked mode, only single tap to toggle controls / unlock button
                awaitFirstDown(requireUnconsumed = true)
                val up = waitForUpOrCancellation()
                if (up != null) {
                    callbacks.onSingleTap()
                }
                return@awaitEachGesture
            }

            if (!config.isPlaybackReadyForGestures) {
                // Error / first-frame init: never enter double-tap / seek / brightness / volume /
                // zoom. This branch only watches for a clean tap to show controls and consumes
                // nothing, so a configured SWITCH_VIDEO pager can still own vertical drags; if the
                // user configured BRIGHTNESS_AND_VOLUME, no handler claims the drag and nothing
                // happens - do not silently turn it into a feed swipe.
                val down = awaitFirstDown(requireUnconsumed = true)
            hudDismissJob?.cancel()
            hudDismissJob = null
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
                return@awaitEachGesture
            }

            // Only capture unconsumed touches so on-screen controls (scrub bar, buttons) take priority
            val down = awaitFirstDown(requireUnconsumed = true)
            hudDismissJob?.cancel()
            hudDismissJob = null
            val downTimestamp = SystemClock.uptimeMillis()
            val downPosition = down.position
            val touchSlop = viewConfiguration.touchSlop
            val isEdgeExclusion = downPosition.x < config.edgeExclusionPx ||
                    downPosition.x > size.width - config.edgeExclusionPx

            val isPortrait = size.width < size.height

            // 竖屏手势安全区约束（防系统边缘误触）：
            // 仅排除顶部状态栏/下拉通知栏区域 (48dp) 与底部全面屏手势横条区域 (56dp)，
            // 画面主体及上下黑边区域（即用户单手握持时大拇指自然落点的舒适区）均全面开放手势支持。
            val isOutsidePortraitActiveZone = if (isPortrait) {
                val topExclusion = with(this) { 48.dp.toPx() }
                val bottomExclusion = with(this) { 56.dp.toPx() }
                downPosition.y < topExclusion || downPosition.y > size.height - bottomExclusion
            } else {
                false
            }
            val isInControlsBrightnessVolumeGuardZone = isInControlsBrightnessVolumeGuardZone(
                downPosition = downPosition,
                containerSize = size,
                controlsVisible = callbacks.areControlsVisible(),
                metrics = callbacks.getControlsGestureGuardMetrics()
            )

            var phase: Phase = Phase.Pending
            var rotationUnlocked = false
            var accumulatedRotation = 0f
            var dragStartPosMs = callbacks.getCurrentPositionMs()
            var lastSeekTargetMs = dragStartPosMs
            // Pointer x where the seek was committed; the seek delta is measured from here so the
            // preview opens exactly on the current playhead instead of one touch-slop further along.
            var seekAnchorX = 0f

            // Start long press detection
            var longPressJob: Job? = if (
                config.isLongPressSpeedEnabled &&
                !isOutsidePortraitActiveZone &&
                callbacks.isPlaying()
            ) {
                coroutineScope.launch {
                    delay(config.longPressTimeoutMs)
                    if (
                        phase == Phase.Pending &&
                        callbacks.isPlaying() &&
                        !callbacks.isPanningEnabled()
                    ) {
                        hudDismissJob?.cancel()
                        hudDismissJob = null
                        phase = Phase.SpeedBoost
                        callbacks.onFastForwardStart(config.longPressSpeed)
                        callbacks.onHudStateChange(GestureHudState.Speed(config.longPressSpeed))
                    }
                }
            } else null

            var completedNormally = false
            try {
                while (true) {
                val event = awaitPointerEvent()
                val pressedPointers = event.changes.filter { it.pressed && !it.isConsumed }

                if (pressedPointers.isEmpty()) {
                    // All fingers lifted or consumed by overlay
                    break
                }

                // 1. Pinch-to-zoom may only claim the sequence while no drag mode is committed.
                // A committed single-finger drag (seek / brightness / volume) owns the whole sequence:
                // extra touches anywhere on the screen must not interrupt it. PAN_ZOOM is the one
                // exception, because adding a finger to an already-zoomed picture is a pinch.
                val currentDrag = phase as? Phase.Dragging
                val canClaimPinch = currentDrag == null || currentDrag.mode == DragMode.PAN_ZOOM
                if (phase != Phase.Zooming && pressedPointers.size >= 2 && canClaimPinch) {
                    val wasBoosting = phase == Phase.SpeedBoost
                    // A committed pan hands the sequence over to the pinch.
                    phase = Phase.Zooming
                    cancelTapTimers()
                    longPressJob?.cancel()
                    longPressJob = null
                    if (wasBoosting) {
                        callbacks.onFastForwardEnd()
                        callbacks.onHudStateChange(GestureHudState.Idle)
                    }
                }

                // 2. Pinch/pan owns the sequence until every finger is released.
                if (phase == Phase.Zooming) {
                    if (config.isZoomEnabled) {
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        val rawRotationChange = event.calculateRotation()
                        val rotationChange = if (rotationUnlocked) {
                            rawRotationChange
                        } else {
                            accumulatedRotation += rawRotationChange
                            if (kotlin.math.abs(accumulatedRotation) >= ROTATION_SLOP_DEGREES) {
                                rotationUnlocked = true
                                accumulatedRotation - kotlin.math.sign(accumulatedRotation) * ROTATION_SLOP_DEGREES
                            } else {
                                0f
                            }
                        }
                        val centroid = event.calculateCentroid(useCurrent = false)

                        if (zoomChange != 1f || panChange != Offset.Zero || rotationChange != 0f) {
                            val effectiveCentroid = if (centroid != Offset.Unspecified) {
                                centroid
                            } else {
                                Offset(size.width / 2f, size.height / 2f)
                            }
                            callbacks.onZoomPan(zoomChange, panChange, effectiveCentroid, true, rotationChange)
                        }
                    }

                    event.changes.forEach {
                        if (it.positionChanged()) {
                            it.consume()
                        }
                    }
                    continue
                }

                // 3. A committed drag swallows every other pointer, including fingers that just went
                // down: they must neither zoom the picture nor scroll the parent pager.
                val dragging = phase as? Phase.Dragging
                if (dragging != null) {
                    event.changes.forEach { change ->
                        if (change.id != dragging.owner) change.consume()
                    }
                }

                // 4. Single Pointer Handling — only the owner may drive the drag.
                val pointer = if (dragging != null) {
                    pressedPointers.firstOrNull { it.id == dragging.owner }
                } else {
                    pressedPointers.firstOrNull()
                }
                if (pointer == null) {
                    // The owner lifted while another finger is still down. End the drag here instead of
                    // letting the remaining pointer inherit it, otherwise the playhead would jump to
                    // wherever that finger happens to be.
                    event.changes.forEach { it.consume() }
                    break
                }
                if (phase == Phase.SpeedBoost) {
                    pointer.consume()
                    continue
                }

                val dragDelta = pointer.position - downPosition
                val dist = hypot(dragDelta.x, dragDelta.y)

                // Touch slop is the last moment a tap can still become a drag. Crossing it commits the
                // sequence to Arbitrating (or straight to a pan while zoomed), which is what makes the
                // tap handling below unreachable.
                if (phase == Phase.Pending && dist > touchSlop) {
                    cancelTapTimers()
                    longPressJob?.cancel()
                    longPressJob = null
                    phase = if (config.isZoomEnabled && callbacks.isPanningEnabled() && !isOutsidePortraitActiveZone) {
                        // Zoomed in: single finger drag smoothly pans the zoomed video content
                        callbacks.onZoomPan(1.0f, dragDelta, pointer.position, false)
                        Phase.Dragging(pointer.id, DragMode.PAN_ZOOM)
                    } else {
                        Phase.Arbitrating
                    }
                }

                // Direction is re-decided on every event until one axis wins instead of being
                // locked once at the touch-slop crossing. A thumb arc starts diagonally: dx 6 / dy 5
                // fails a 1.5x dominance test, and taking that single answer as final discarded the
                // whole swipe with no way to recover, which read as "the screen needs a long, straight
                // drag before it reacts". Ambiguity now just postpones the decision.
                //
                // While the filmstrip is open the panel owns the timeline: it has its own origin and
                // its own mapping, and a screen swipe would overwrite the target it is showing from a
                // second, unrelated scale. One gate for both axes keeps the mode honest.
                if (phase == Phase.Arbitrating &&
                    !isEdgeExclusion &&
                    !isOutsidePortraitActiveZone &&
                    !callbacks.isPreciseSeeking()
                ) {
                    when (resolveDragAxis(dragDelta.x, dragDelta.y, touchSlop, config.isSeekEnabled)) {
                        DragAxis.HORIZONTAL -> {
                            dragStartPosMs = callbacks.getCurrentPositionMs()
                            lastSeekTargetMs = dragStartPosMs
                            // Anchor the mapping on the finger position that committed the seek, not on
                            // the down point. Measuring from the down point made the first preview frame
                            // carry the whole touch-slop travel as a seek delta, so a 2h film opened the
                            // HUD ~65s ahead of the playhead instead of at the current position.
                            seekAnchorX = pointer.position.x
                            phase = Phase.Dragging(pointer.id, DragMode.HORIZONTAL_SEEK)
                            callbacks.onSeekStart(dragStartPosMs)
                        }
                        DragAxis.VERTICAL -> {
                            if (config.verticalSwipeMode == dev.gyro.core.model.VerticalSwipeMode.SWITCH_VIDEO) {
                                // Yield vertical drag to parent VerticalPager for native TikTok feed scrolling
                                cancelTapTimers()
                                longPressJob?.cancel()
                                longPressJob = null
                                return@awaitEachGesture
                            }
                            if (!isInControlsBrightnessVolumeGuardZone) {
                                val mode = resolveVerticalDragMode(
                                    isLeftSide = downPosition.x < size.width / 2f,
                                    swapVolumeAndBrightness = config.swapVolumeAndBrightness,
                                    brightnessEnabled = config.isBrightnessEnabled,
                                    volumeEnabled = config.isVolumeEnabled,
                                )
                                phase = when (mode) {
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
                }

                val mode = (phase as? Phase.Dragging)?.mode
                if (mode != null) {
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
                                val deltaX = pointer.position.x - seekAnchorX
                                val deltaRatio = (deltaX / size.width).coerceIn(-1f, 1f)
                                // How much of the timeline one full screen width of travel covers.
                                // The old table scaled 0.35-1.0 of the duration per screen, which on a
                                // 45 minute episode worked out to ~2.5 minutes per centimetre and ~5
                                // minutes on a feature: every small correction overshot, and the HUD
                                // ran through targets faster than the eye could follow. A weak
                                // proportional span keeps long films traversable without making the
                                // short ones twitchy.
                                val seekSpan = seekSpanMs(totalDur)
                                val deltaMs = (deltaRatio * seekSpan * config.seekSensitivity).toLong()
                                val targetMs = (dragStartPosMs + deltaMs).coerceIn(0L, totalDur)
                                lastSeekTargetMs = targetMs
                                callbacks.onSeekUpdate(targetMs, deltaMs, totalDur)
                            }
                        }
                        DragMode.VERTICAL_BRIGHTNESS -> {
                            pointer.consume()
                            val dragSpan = verticalGestureSpanPx(size.width.toFloat(), size.height.toFloat())
                            val deltaY = downPosition.y - pointer.position.y
                            val deltaRatio = (deltaY / dragSpan) * config.brightnessSensitivity
                            callbacks.onBrightnessUpdate(deltaRatio)
                        }
                        DragMode.VERTICAL_VOLUME -> {
                            pointer.consume()
                            val dragSpan = verticalGestureSpanPx(size.width.toFloat(), size.height.toFloat())
                            val deltaY = downPosition.y - pointer.position.y
                            val deltaRatio = (deltaY / dragSpan) * config.volumeSensitivity
                            callbacks.onVolumeUpdate(deltaRatio)
                        }
                        else -> {
                            // Ignored edge drag
                        }
                    }
                }
            }

            // Gesture Ended (All pointers up)
            longPressJob?.cancel()
            longPressJob = null

            // Gesture Ended (All pointers up): one branch per phase, so end handling and the state
            // that produced it cannot drift apart.
            when (val ended = phase) {
                Phase.SpeedBoost -> {
                    callbacks.onFastForwardEnd()
                    callbacks.onHudStateChange(GestureHudState.Idle)
                    completedNormally = true
                    return@awaitEachGesture
                }

                Phase.Zooming -> {
                    // Pinch-to-zoom ended cleanly. Reset tap state so it never false-triggers double tap.
                    cancelTapTimers()
                    if (config.isZoomEnabled) {
                        callbacks.onSettleZoom()
                    }
                    completedNormally = true
                    return@awaitEachGesture
                }

                Phase.Arbitrating -> {
                    // Slop was crossed but no handler claimed the drag (edge zone, disabled feature, or
                    // a diagonal that never resolved). The tap is already gone; there is nothing to commit.
                    cancelTapTimers()
                    completedNormally = true
                    return@awaitEachGesture
                }

                is Phase.Dragging -> {
                    cancelTapTimers()
                    if (ended.mode == DragMode.HORIZONTAL_SEEK) {
                        callbacks.onSeekEnd(lastSeekTargetMs)
                    }
                    hudDismissJob = coroutineScope.launch {
                        delay(700L)
                        callbacks.onHudStateChange(GestureHudState.Idle)
                    }
                    completedNormally = true
                    return@awaitEachGesture
                }

                // A clean tap: fall through to tap & double-tap processing.
                Phase.Pending -> Unit
            }
            completedNormally = true
            } finally {
                if (!completedNormally) {
                    longPressJob?.cancel()
                    longPressJob = null
                    when (val interrupted = phase) {
                        Phase.SpeedBoost -> {
                            callbacks.onFastForwardEnd()
                            callbacks.onHudStateChange(GestureHudState.Idle)
                        }
                        Phase.Zooming -> {
                            if (config.isZoomEnabled) {
                                callbacks.onSettleZoom()
                            }
                        }
                        is Phase.Dragging -> {
                            if (interrupted.mode == DragMode.HORIZONTAL_SEEK) {
                                callbacks.onSeekEnd(lastSeekTargetMs)
                            }
                            callbacks.onHudStateChange(GestureHudState.Idle)
                        }
                        Phase.Pending, Phase.Arbitrating -> Unit
                    }
                }
            }

            // Tap & Double-Tap Processing (Only for clean single-finger taps without movement)
            val now = SystemClock.uptimeMillis()
            if (now - downTimestamp >= config.longPressTimeoutMs) {
                return@awaitEachGesture
            }
            val timeDelta = now - lastTapTimestamp
            val tapDist = hypot(downPosition.x - lastTapPosition.x, downPosition.y - lastTapPosition.y)
            val isDoubleTapAccumulating = doubleTapJob?.isActive == true && doubleTapSide != null
            val thirdW = size.width / 3f
            val isLeftSide = downPosition.x < thirdW
            val isRightSide = downPosition.x > size.width - thirdW
            val isSameAccumulatingSide = (isLeftSide && doubleTapSide == DoubleTapSide.LEFT) ||
                (isRightSide && doubleTapSide == DoubleTapSide.RIGHT)

            if (callbacks.isPreciseSeeking()) {
                // When filmstrip precise seeking is open, tapping blank area immediately dismisses it without double-tap delay!
                singleTapJob?.cancel()
                singleTapJob = null
                lastTapTimestamp = 0L
                callbacks.onSingleTap()
                return@awaitEachGesture
            }

            if (isDoubleTapAccumulating && isSameAccumulatingSide && !isOutsidePortraitActiveZone && config.isDoubleTapSeekEnabled) {
                // Subsequent single taps within active accumulation window: increment/decrement directly!
                singleTapJob?.cancel()
                singleTapJob = null
                lastTapTimestamp = 0L

                accumulatedSeconds += config.doubleTapSeekSeconds
                val currentSide = doubleTapSide ?: (if (isLeftSide) DoubleTapSide.LEFT else DoubleTapSide.RIGHT)
                callbacks.onHudStateChange(GestureHudState.DoubleTap(currentSide, accumulatedSeconds))

                doubleTapJob?.cancel()
                doubleTapJob = coroutineScope.launch {
                    delay(650L)
                    val seekDelta = if (currentSide == DoubleTapSide.LEFT) {
                        -accumulatedSeconds * 1000L
                    } else {
                        accumulatedSeconds * 1000L
                    }
                    callbacks.onDoubleTapSeek(seekDelta)
                    accumulatedSeconds = 0
                    doubleTapSide = null
                    delay(400L)
                    callbacks.onHudStateChange(GestureHudState.Idle)
                }
                return@awaitEachGesture
            }

            if (timeDelta in 40L..config.doubleTapTimeoutMs && tapDist < touchSlop * 3.5f) {
                // Detected Double-Tap!
                singleTapJob?.cancel()
                singleTapJob = null
                lastTapTimestamp = 0L

                if (isOutsidePortraitActiveZone) {
                    // 竖屏黑边区域双击不触发快进快退，保持画面静止
                    return@awaitEachGesture
                }

                if (isLeftSide && config.isDoubleTapSeekEnabled) {
                    // Left double-tap (Seek Backward)
                    val stepSeconds = config.doubleTapSeekSeconds
                    accumulatedSeconds = stepSeconds
                    doubleTapSide = DoubleTapSide.LEFT
                    callbacks.onHudStateChange(GestureHudState.DoubleTap(DoubleTapSide.LEFT, accumulatedSeconds))

                    doubleTapJob?.cancel()
                    doubleTapJob = coroutineScope.launch {
                        delay(650L)
                        callbacks.onDoubleTapSeek(-accumulatedSeconds * 1000L)
                        accumulatedSeconds = 0
                        doubleTapSide = null
                        delay(400L)
                        callbacks.onHudStateChange(GestureHudState.Idle)
                    }
                } else if (isRightSide && config.isDoubleTapSeekEnabled) {
                    // Right double-tap (Seek Forward)
                    val stepSeconds = config.doubleTapSeekSeconds
                    accumulatedSeconds = stepSeconds
                    doubleTapSide = DoubleTapSide.RIGHT
                    callbacks.onHudStateChange(GestureHudState.DoubleTap(DoubleTapSide.RIGHT, accumulatedSeconds))

                    doubleTapJob?.cancel()
                    doubleTapJob = coroutineScope.launch {
                        delay(650L)
                        callbacks.onDoubleTapSeek(accumulatedSeconds * 1000L)
                        accumulatedSeconds = 0
                        doubleTapSide = null
                        delay(400L)
                        callbacks.onHudStateChange(GestureHudState.Idle)
                    }
                } else if (config.isDoubleTapPlayPauseEnabled) {
                    // Center double-tap (Play/Pause)
                    callbacks.onDoubleTapPlayPause()
                }
            } else {
                // First tap
                if (isDoubleTapAccumulating) {
                    // Tap occurred outside current accumulation side; commit pending seek immediately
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
                    callbacks.onHudStateChange(GestureHudState.Idle)
                }

                lastTapTimestamp = now
                lastTapPosition = downPosition
                singleTapJob?.cancel()
                singleTapJob = coroutineScope.launch {
                    delay(config.singleTapDelayMs)
                    callbacks.onSingleTap()
                }
            }
        }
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

