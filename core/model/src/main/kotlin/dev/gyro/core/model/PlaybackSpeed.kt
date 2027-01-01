package dev.gyro.core.model

import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

/**
 * The single source of truth for playback speed.
 *
 * The fine-tune panel, the player sheet home and the long-press boost tiers each kept their own list before, fixing one and missing another (the long-press side
 * did not even have 4x). Values, range, snapping and formatting now live here; new tiers only change this file.
 */
object PlaybackSpeed {

    /** Minimum speed: below 0.25 has no real use case. */
    const val MIN: Float = 0.25f

    /** Maximum speed: faster and speech is unintelligible; scanning does not need it either. */
    const val MAX: Float = 4.0f

    /** Fine-tune slider step. */
    const val STEP: Float = 0.05f

    /** Full tiers shown in the two rows of the fine-tune panel, in display order. */
    val rows: List<List<Float>> = listOf(
        listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f),
        listOf(1.75f, 2.0f, 2.5f, 3.0f, 4.0f),
    )

    /** All tiers flattened, for iteration and tests. */
    val all: List<Float> = rows.flatten()

    /** High-frequency tiers in the single row on the sheet home. */
    val shortcuts: List<Float> = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    /** Long-press boost tiers: only speed up, all the way to [MAX] (4x for skimming long videos/lectures). */
    val longPress: List<Float> = listOf(1.5f, 2.0f, 3.0f, 4.0f)

    /** Snaps any speed to the [STEP] grid and clamps to [MIN]..[MAX]. */
    fun snap(value: Float): Float = (round(value / STEP) * STEP).coerceIn(MIN, MAX)

        /**
     * The closest tier to [value] among [candidates].
     *
     * Used when a stored value is not in the list: the UI must not degenerate into highlighting the first tier
     * (which would show 1.5x while actually playing at 2.5x), but show the closest real tier.
     */
    fun nearest(value: Float, candidates: List<Float> = all): Float =
        candidates.minByOrNull { abs(it - value) } ?: value.coerceIn(MIN, MAX)

    /** 1 -> "1.0", 1.5 -> "1.5", 1.25 -> "1.25", at most two decimals without trailing zeros. */
    fun format(value: Float): String {
        val rounded = round(value * 100f) / 100f
        return when {
            abs(rounded - rounded.toInt()) < 0.01f -> "${rounded.toInt()}.0"
            abs(rounded * 10f - round(rounded * 10f)) < 0.01f ->
                String.format(Locale.US, "%.1f", rounded)
            else -> String.format(Locale.US, "%.2f", rounded)
        }
    }
}
