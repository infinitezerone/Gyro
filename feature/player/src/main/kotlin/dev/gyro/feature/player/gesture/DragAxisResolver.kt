package dev.gyro.feature.player.gesture

import kotlin.math.abs

/**
 * Which family of single-finger drag a move has earned.
 *
 * Extracted from the pointer loop so the thresholds can be tested without a Compose host: the
 * arbitration used to live inline in [PlayerGestureNode], which meant every tuning change needed a
 * device and every regression shipped silently.
 */
internal enum class DragAxis {
    HORIZONTAL,
    VERTICAL
}

/**
 * A horizontal seek needs this much lateral travel (in touch-slop units) before it commits, so a
 * couple of pixels of drift during a deliberate vertical swipe never steals the feed scroll.
 */
internal const val HORIZONTAL_SEEK_COMMIT_FACTOR = 1.2f

/**
 * How much more horizontal than vertical the movement has to be. Kept close to 1 because thumb
 * arcs start diagonally; a wider margin threw those away instead of waiting for them to straighten.
 */
internal const val HORIZONTAL_SEEK_DOMINANCE = 1.1f

/** Vertical handlers keep a wider margin: they must not steal a mostly-horizontal seek. */
internal const val VERTICAL_DRAG_DOMINANCE = 1.5f

/**
 * Resolves the drag axis from the movement accumulated since the finger went down, or returns null
 * while it is still ambiguous.
 *
 * Null is not a rejection: the caller re-asks on the next pointer event, so an ambiguous first move
 * merely postpones the decision instead of discarding the whole gesture. The two gates are
 * deliberately asymmetric — a seek must clear [HORIZONTAL_SEEK_COMMIT_FACTOR] touch slops of lateral
 * travel, which keeps a deliberate vertical swipe from being read as a tiny seek, while the vertical
 * side keeps the plain slop and a 1.5x ratio because the feed pager behind it needs priority.
 */
internal fun resolveDragAxis(
    dx: Float,
    dy: Float,
    touchSlop: Float,
    seekEnabled: Boolean,
): DragAxis? {
    val absX = abs(dx)
    val absY = abs(dy)
    return when {
        seekEnabled &&
            absX >= touchSlop * HORIZONTAL_SEEK_COMMIT_FACTOR &&
            absX > absY * HORIZONTAL_SEEK_DOMINANCE -> DragAxis.HORIZONTAL
        absY >= touchSlop && absY > absX * VERTICAL_DRAG_DOMINANCE -> DragAxis.VERTICAL
        else -> null
    }
}

/**
 * Picks the vertical handler for the side the finger landed on.
 *
 * A disabled side stays disabled: when brightness is off, a left-side swipe does nothing rather than
 * falling through to volume on the other side, which would make the two halves of the screen
 * disagree about what the user just asked for.
 */
internal fun resolveVerticalDragMode(
    isLeftSide: Boolean,
    swapVolumeAndBrightness: Boolean,
    brightnessEnabled: Boolean,
    volumeEnabled: Boolean,
): DragMode? {
    val targetsBrightness = if (swapVolumeAndBrightness) !isLeftSide else isLeftSide
    return when {
        targetsBrightness && brightnessEnabled -> DragMode.VERTICAL_BRIGHTNESS
        !targetsBrightness && volumeEnabled -> DragMode.VERTICAL_VOLUME
        else -> null
    }
}
