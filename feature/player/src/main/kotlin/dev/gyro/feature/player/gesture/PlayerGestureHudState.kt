package dev.gyro.feature.player.gesture

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Single owner of the gesture HUD, shaped like [PlayerZoomState] and Compose's `DrawerState` / `LazyListState`.
 *
 * Three constraints stop 'should the hint hide' from relying on everyone's discipline:
 * - state is read-only ([current] has no public setter); the outside can only change it via [begin] / [end] / [flash] / [hide];
 * - the timer is owned here, only [begin] / [end] / [flash] can reset it, and there is no second cancellation point;
 * - lifecycle follows composition ([rememberGestureHudState] uses `rememberCoroutineScope`),
 * so leaving the page cancels automatically with no manual cleanup.
 *
 * Key distinction: gesture 'in progress' and 'ended' are events, not timeouts. After [begin] the HUD stays
 * as long as the finger holds still without updates; only [end] hides it. Inferring gesture end from 'how long since the last update'
 * would make the hint vanish on its own while holding still to adjust volume.
 */
@Stable
class GestureHudStateHolder(private val scope: CoroutineScope) {

    var current: GestureHudState by mutableStateOf(GestureHudState.Idle)
        private set

    private var pending: Job? = null

    /** Gesture in progress: persistent with no timeout. Repeated calls only update content. */
    fun begin(state: GestureHudState) {
        pending?.cancel()
        pending = null
        current = state
    }

    /** Gesture ended: linger briefly so the readout stays readable, then hide. */
    fun end(lingerMs: Long = DEFAULT_LINGER_MS) {
        pending?.cancel()
        pending = scope.launch {
            delay(lingerMs)
            current = GestureHudState.Idle
        }
    }

    /** One-shot flash (e.g. double-tap accumulation hint): no 'gesture ended' event exists to rely on, so it hides on a timer. */
    fun flash(state: GestureHudState, holdMs: Long) {
        pending?.cancel()
        current = state
        pending = scope.launch {
            delay(holdMs)
            current = GestureHudState.Idle
        }
    }

    /** Hides immediately without waiting for linger. */
    fun hide() {
        pending?.cancel()
        pending = null
        current = GestureHudState.Idle
    }

    companion object {
        /** Visual linger between release and the hint disappearing; only to read the number, it carries no state logic. */
        const val DEFAULT_LINGER_MS = 260L
    }
}

@Composable
fun rememberGestureHudState(initial: GestureHudState = GestureHudState.Idle): GestureHudStateHolder {
    val scope = rememberCoroutineScope()
    return remember(scope) { GestureHudStateHolder(scope).also { it.begin(initial) } }
}
