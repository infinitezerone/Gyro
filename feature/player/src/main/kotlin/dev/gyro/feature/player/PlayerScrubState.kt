package dev.gyro.feature.player

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue

/**
 * Immutable snapshot of scrub progress to prevent invalid intermediate states.
 */
data class PlayerScrubSnapshot(
    val active: Boolean = false,
    val fraction: Float = 0f,
    val isPreciseSeeking: Boolean = false,
    val originTimeMs: Long = 0L,
    val wasPlayingBeforePreciseSeek: Boolean = false,
    val rangeMode: GalleryRangeMode? = null,
    val pendingSeekFraction: Float? = null,
)

/**
 * Range type being edited in the frame-by-frame gallery.
 *
 * Only one range is edited at a time (A-B loop / intro / outro), avoiding stacked handles and action rows.
 * It only describes 'which segment is being edited' and holds no range data; ranges stay in A-B state / SkipProfile.
 * Pure UI expansion state serving only the player, so it lives in `:feature:player` rather than `:core:model`.
 */
enum class GalleryRangeMode {
    AB_LOOP,
    SKIP_INTRO,
    SKIP_OUTRO,
}

/**
 * Single source of truth for scrub/seek state in the Gyro player.
 * Both horizontal on-screen gestures and the bottom scrub bar read and write via this holder.
 * Leaf composables read from this state to avoid recomposing the entire controls overlay.
 *
 * In YouTube-style Precise Seeking mode:
 * - Entering precise seek pauses video and remembers origin position & playing status.
 * - When finger releases, precise seeking mode REMAINS OPEN, keeping the video paused and
 *   holding the filmstrip visible until user confirms (Resume) or cancels.
 */
@Stable
class PlayerScrubState internal constructor(
    private val seekCoordinator: ScrubSeekCoordinator? = null,
) {
    constructor() : this(seekCoordinator = null)

    var state by mutableStateOf(PlayerScrubSnapshot())
        private set

    val isActive: Boolean
        get() = state.active

    val fraction: Float
        get() = state.fraction

    val isPreciseSeeking: Boolean
        get() = state.isPreciseSeeking

    val originTimeMs: Long
        get() = state.originTimeMs

    val wasPlayingBeforePreciseSeek: Boolean
        get() = state.wasPlayingBeforePreciseSeek

    val rangeMode: GalleryRangeMode?
        get() = state.rangeMode

    val pendingSeekFraction: Float?
        get() = state.pendingSeekFraction

    val displayFraction: Float?
        get() = if (state.active) state.fraction else state.pendingSeekFraction

    fun begin(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        state = state.copy(
            active = true,
            fraction = clamped,
            pendingSeekFraction = null,
        )
    }

    fun update(fraction: Float) {
        if (!state.active && !state.isPreciseSeeking) return
        state = state.copy(fraction = fraction.coerceIn(0f, 1f))
    }

    fun enterPreciseSeeking(
        originMs: Long,
        wasPlaying: Boolean,
        mode: GalleryRangeMode? = null,
    ) {
        state = state.copy(
            isPreciseSeeking = true,
            originTimeMs = originMs,
            wasPlayingBeforePreciseSeek = wasPlaying,
            rangeMode = mode,
            pendingSeekFraction = null,
        )
    }

    /** Switches to another range type in the entry menu; null collapses all range controls and shows only the filmstrip. */
    fun selectRangeMode(mode: GalleryRangeMode?) {
        if (!state.isPreciseSeeking) return
        state = state.copy(rangeMode = mode)
    }

    /**
     * Closes precise seeking and clears the in-flight scrub flag with it.
     *
     * A dismiss can arrive mid-drag (dragging the bar, then swiping down closes the panel), and that
     * path never reaches [end], so leaving `active` set would keep the controls pinned visible: the
     * auto-hide timer refuses to run while a scrub is in flight.
     */
    fun exitPreciseSeeking() {
        state = state.copy(
            active = false,
            isPreciseSeeking = false,
            rangeMode = null,
            pendingSeekFraction = null,
        )
    }

    fun end(fraction: Float, holdPending: Boolean = false) {
        val clamped = fraction.coerceIn(0f, 1f)
        // Preserves isPreciseSeeking so the panel stays open after finger release!
        state = state.copy(
            active = false,
            fraction = clamped,
            pendingSeekFraction = if (holdPending) clamped else null,
        )
    }

    fun clearPendingSeek() {
        if (state.pendingSeekFraction != null) {
            state = state.copy(pendingSeekFraction = null)
        }
    }

    fun cancel() {
        state = PlayerScrubSnapshot(active = false, fraction = 0f, isPreciseSeeking = false, pendingSeekFraction = null)
    }

    /**
     * Dispatches a scrub/filmstrip seek through the UI-owned [ScrubSeekCoordinator] so
     * drag velocity, fling debounce, and same-frame jitter stay inside the Compose state holder.
     */
    fun dispatchPreciseSeek(
        positionMs: Long,
        isScrubbing: Boolean,
        fallbackSeek: (Long) -> Unit = {},
    ) {
        val coordinator = seekCoordinator
        if (coordinator != null) {
            coordinator.onPreciseSeek(positionMs, isScrubbing)
        } else {
            fallbackSeek(positionMs)
        }
    }

    fun resetSeekThrottle() {
        seekCoordinator?.reset()
    }
}

/**
 * Remembers a [PlayerScrubState] wired with a Compose-scoped [ScrubSeekCoordinator],
 * keeping high-frequency gesture shaping out of `PlayerViewModel`.
 */
@Composable
fun rememberPlayerScrubState(
    activeUriProvider: () -> Uri?,
    onSeek: (Long) -> Unit,
): PlayerScrubState {
    val scope = rememberCoroutineScope()
    val currentUriProvider by rememberUpdatedState(activeUriProvider)
    val currentOnSeek by rememberUpdatedState(onSeek)
    return remember(scope) {
        PlayerScrubState(
            seekCoordinator = ScrubSeekCoordinator(
                scope = scope,
                activeUriProvider = { currentUriProvider() },
                issueSeek = { targetMs -> currentOnSeek(targetMs) },
            ),
        )
    }
}
