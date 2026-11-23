package dev.gyro.feature.player.gesture

import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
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
 * Ownership record of a committed single-finger drag: the pointer that resolved it and the mode it
 * resolved to.
 *
 * Kept explicit because "which finger owns this gesture" cannot be re-derived from the event stream:
 * `event.changes` is ordered by pointer id, not by who started the gesture, and once the owner lifts
 * the next pointer would silently inherit the drag (and jump the playhead to its position).
 */
private data class DragOwner(val id: PointerId, val mode: DragMode)

/**
 * Modern Modifier.Node implementation for player gestures.
 * Provides high-performance gesture discrimination without lambda recomposition churn,
 * supporting MX Player style customization (configurable sensitivity, swapping, toggles).
 */
class PlayerGestureNode(
    var config: PlayerGestureConfig,
    var callbacks: PlayerGestureCallbacks
) : DelegatingNode(), PointerInputModifierNode {

    // Double-tap accumulator state
    private var doubleTapJob: Job? = null
    private var singleTapJob: Job? = null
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
        val needsReset = this.config.isLocked != newConfig.isLocked
        this.config = newConfig
        this.callbacks = newCallbacks
        if (needsReset) {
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

            // Only capture unconsumed touches so on-screen controls (scrub bar, buttons) take priority
            val down = awaitFirstDown(requireUnconsumed = true)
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

            var isLongPressing = false
            var isPinnedToMultiTouch = false
            var hasPassedTouchSlop = false
            // Which pointer owns the committed drag, if any. Null while the sequence is still undecided
            // (so a second finger may still claim it as a pinch) and for drags that resolve to nothing
            // (edge exclusion, diagonal, feature disabled).
            var drag: DragOwner? = null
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
                        !hasPassedTouchSlop &&
                        !isPinnedToMultiTouch &&
                        callbacks.isPlaying() &&
                        callbacks.getZoomScale() <= 1.05f
                    ) {
                        isLongPressing = true
                        callbacks.onFastForwardStart(config.longPressSpeed)
                        callbacks.onHudStateChange(GestureHudState.Speed(config.longPressSpeed))
                    }
                }
            } else null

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
                val currentDrag = drag
                val canClaimPinch = currentDrag == null || currentDrag.mode == DragMode.PAN_ZOOM
                if (!isPinnedToMultiTouch && pressedPointers.size >= 2 && canClaimPinch) {
                    isPinnedToMultiTouch = true
                    // A committed pan hands the sequence over to the pinch.
                    drag = null
                    cancelTapTimers()
                    longPressJob?.cancel()
                    longPressJob = null
                    if (isLongPressing) {
                        isLongPressing = false
                        callbacks.onFastForwardEnd()
                        callbacks.onHudStateChange(GestureHudState.Idle)
                    }
                }

                // 2. Pinch/pan owns the sequence until every finger is released.
                if (isPinnedToMultiTouch) {
                    if (config.isZoomEnabled) {
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        val centroid = event.calculateCentroid(useCurrent = false)

                        if (zoomChange != 1f || panChange != Offset.Zero) {
                            val effectiveCentroid = if (centroid != Offset.Unspecified) {
                                centroid
                            } else {
                                Offset(size.width / 2f, size.height / 2f)
                            }
                            callbacks.onZoomPan(zoomChange, panChange, effectiveCentroid, true)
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
                drag?.let { owner ->
                    event.changes.forEach { change ->
                        if (change.id != owner.id) change.consume()
                    }
                }

                // 4. Single Pointer Handling — only the owner may drive the drag.
                val owner = drag
                val pointer = if (owner != null) {
                    pressedPointers.firstOrNull { it.id == owner.id }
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
                if (isLongPressing) {
                    pointer.consume()
                    continue
                }

                val dragDelta = pointer.position - downPosition
                val dist = hypot(dragDelta.x, dragDelta.y)

                if (!hasPassedTouchSlop) {
                    if (dist > touchSlop) {
                        hasPassedTouchSlop = true
                        cancelTapTimers()
                        longPressJob?.cancel()
                        longPressJob = null

                        if (config.isZoomEnabled && callbacks.getZoomScale() > 1.05f && !isOutsidePortraitActiveZone) {
                            // Zoomed in: single finger drag smoothly pans the zoomed video content
                            drag = DragOwner(pointer.id, DragMode.PAN_ZOOM)
                            callbacks.onZoomPan(1.0f, dragDelta, pointer.position, false)
                        }
                    }
                }

                // Direction is re-decided on every event until one axis wins instead of being
                // locked once at the touch-slop crossing. A thumb arc starts diagonally: dx 6 / dy 5
                // fails a 1.5x dominance test, and taking that single answer as final discarded the
                // whole swipe with no way to recover, which read as "the screen needs a long, straight
                // drag before it reacts". Ambiguity now just postpones the decision.
                if (drag == null && hasPassedTouchSlop && !isEdgeExclusion && !isOutsidePortraitActiveZone) {
                    when (resolveDragAxis(dragDelta.x, dragDelta.y, touchSlop, config.isSeekEnabled)) {
                        DragAxis.HORIZONTAL -> {
                            drag = DragOwner(pointer.id, DragMode.HORIZONTAL_SEEK)
                            dragStartPosMs = callbacks.getCurrentPositionMs()
                            lastSeekTargetMs = dragStartPosMs
                            // Anchor the mapping on the finger position that committed the seek, not on
                            // the down point. Measuring from the down point made the first preview frame
                            // carry the whole touch-slop travel as a seek delta, so a 2h film opened the
                            // HUD ~65s ahead of the playhead instead of at the current position.
                            seekAnchorX = pointer.position.x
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
                            if (!isInControlsBrightnessVolumeGuardZone && !callbacks.isPreciseSeeking()) {
                                val mode = resolveVerticalDragMode(
                                    isLeftSide = downPosition.x < size.width / 2f,
                                    swapVolumeAndBrightness = config.swapVolumeAndBrightness,
                                    brightnessEnabled = config.isBrightnessEnabled,
                                    volumeEnabled = config.isVolumeEnabled,
                                )
                                when (mode) {
                                    DragMode.VERTICAL_BRIGHTNESS -> {
                                        drag = DragOwner(pointer.id, mode)
                                        callbacks.onBrightnessStart()
                                    }
                                    DragMode.VERTICAL_VOLUME -> {
                                        drag = DragOwner(pointer.id, mode)
                                        callbacks.onVolumeStart()
                                    }
                                    else -> Unit
                                }
                            }
                        }
                        null -> Unit
                    }
                }

                val mode = drag?.mode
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
                                // 动态高响应手势滑动跨度 (seekSpan)：
                                // 彻底解决原 totalDur / 10 导致滑动距离过小、手指大幅横滑仅前进十几秒的吃力问题：
                                // 1. 短视频 (<= 3分钟)：全屏滑动可跨越整段视频 (100%)，自然单指轻滑约 1 分钟；
                                // 2. 中短视频 (3 - 20分钟)：全屏滑动跨越约 75% 时长（保底 3 分钟），单指轻滑约 2~3 分钟；
                                // 3. 剧集 / 番剧 (20 - 60分钟)：全屏滑动跨越约 60% 时长（保底 15 分钟），轻松单指划过片头片尾；
                                // 4. 电影 / 长篇 (1 - 2.5小时)：全屏滑动跨越约 45% 时长（保底 36 分钟），单指轻滑跨越 10~15 分钟；
                                // 5. 超长篇 (> 2.5小时)：全屏滑动跨越约 35% 时长（保底 60 分钟），支持超长视频快速检索。
                                val seekSpan = when {
                                    totalDur <= 180_000L -> totalDur.toFloat()
                                    totalDur <= 1_200_000L -> maxOf(totalDur * 0.75f, 180_000f)
                                    totalDur <= 3_600_000L -> maxOf(totalDur * 0.60f, 900_000f)
                                    totalDur <= 9_000_000L -> maxOf(totalDur * 0.45f, 2_160_000f)
                                    else -> maxOf(totalDur * 0.35f, 4_050_000f)
                                }
                                val deltaMs = (deltaRatio * seekSpan * config.seekSensitivity).toLong()
                                val targetMs = (dragStartPosMs + deltaMs).coerceIn(0L, totalDur)
                                lastSeekTargetMs = targetMs
                                callbacks.onSeekUpdate(targetMs, deltaMs, totalDur)
                            }
                        }
                        DragMode.VERTICAL_BRIGHTNESS -> {
                            pointer.consume()
                            // 垂直亮度滑动手势行程校准：
                            // 横屏取高度 40% (约 160dp)，竖屏取高度 25% (约 220dp)，契合单手大拇指 120-180dp 自然触控行程，
                            // 避免原 75% 屏幕高度行程过长导致单次滑动调节量过小的迟钝感。
                            val dragSpan = if (size.width > size.height) {
                                (size.height * 0.40f).coerceAtLeast(100f)
                            } else {
                                (size.height * 0.25f).coerceAtLeast(100f)
                            }
                            val deltaY = downPosition.y - pointer.position.y
                            val deltaRatio = (deltaY / dragSpan) * config.brightnessSensitivity
                            callbacks.onBrightnessUpdate(deltaRatio)
                        }
                        DragMode.VERTICAL_VOLUME -> {
                            pointer.consume()
                            // 垂直音量滑动手势行程校准：
                            // 一段行程 (100% 满额) 约需 160-220dp 划程，只调节系统媒体音量，不进入软件增益。
                            val dragSpan = if (size.width > size.height) {
                                (size.height * 0.40f).coerceAtLeast(100f)
                            } else {
                                (size.height * 0.25f).coerceAtLeast(100f)
                            }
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

            if (isLongPressing) {
                callbacks.onFastForwardEnd()
                callbacks.onHudStateChange(GestureHudState.Idle)
                return@awaitEachGesture
            }

            if (isPinnedToMultiTouch) {
                // Pinch-to-zoom ended cleanly. Reset tap state so it never false-triggers double tap.
                cancelTapTimers()
                if (config.isZoomEnabled) {
                    if (callbacks.getZoomScale() < 1.0f) {
                        callbacks.onResetZoom()
                    } else {
                        callbacks.onSettleZoom()
                    }
                }
                return@awaitEachGesture
            }

            if (hasPassedTouchSlop) {
                cancelTapTimers()
                val committedDrag = drag
                if (committedDrag != null) {
                    if (committedDrag.mode == DragMode.HORIZONTAL_SEEK) {
                        callbacks.onSeekEnd(lastSeekTargetMs)
                    }
                    coroutineScope.launch {
                        delay(700L)
                        callbacks.onHudStateChange(GestureHudState.Idle)
                    }
                }
                return@awaitEachGesture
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

                if (config.isZoomEnabled && callbacks.getZoomScale() > 1.05f) {
                    // Zoomed in: smoothly reset scale & pan to 1.0x
                    callbacks.onResetZoom()
                    return@awaitEachGesture
                }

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
