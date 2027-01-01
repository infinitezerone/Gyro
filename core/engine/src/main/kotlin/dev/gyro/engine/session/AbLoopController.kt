package dev.gyro.engine.session

import dev.gyro.engine.EngineSubsystem
import dev.gyro.engine.MpvEvent
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.state.PlaybackStore
import dev.gyro.engine.trace.EngineLog
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A-B loop control (AbLoopController).
 *
 * Drives mpv's `ab-loop-a/b` properties and the `ab-loop` command directly:
 * - both points are observed as STRING ("no" or a seconds string), so external changes (e.g. from the console) flow back into the snapshot;
 * - the snapshot stores seconds (-1.0 means unset); the UI converts to progress fractions.
 */
class AbLoopController(
    private val bridge: MpvNativeBridge,
    private val store: PlaybackStore = PlaybackStore(),
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) : EngineSubsystem {

    companion object {
        private const val TAG = "AbLoopController"
        private const val NO_LOOP = -1.0

        /** Parses mpv's ab-loop property string ("no" or seconds); returns [NO_LOOP] when unset. */
        private fun parseLoopPoint(raw: String): Double {
            if (raw.isBlank() || raw.equals("no", ignoreCase = true)) return NO_LOOP
            return raw.toDoubleOrNull()?.coerceAtLeast(0.0) ?: NO_LOOP
        }
    }

    private val _abLoopASeconds = store.property({ it.abLoopASeconds }) { s, v -> s.copy(abLoopASeconds = v) }
    val abLoopASeconds: StateFlow<Double> = _abLoopASeconds.asStateFlow()

    private val _abLoopBSeconds = store.property({ it.abLoopBSeconds }) { s, v -> s.copy(abLoopBSeconds = v) }
    val abLoopBSeconds: StateFlow<Double> = _abLoopBSeconds.asStateFlow()

    @Volatile
    private var awaitingLoopReset: Boolean = false

    override fun registerObservers() {
        bridge.observeProperty("ab-loop-a", MpvNativeBridge.Format.STRING)
        bridge.observeProperty("ab-loop-b", MpvNativeBridge.Format.STRING)
        bridge.observeProperty("eof-reached", MpvNativeBridge.Format.FLAG)
    }

    override fun onEvent(event: MpvEvent) {
        when (event) {
            is MpvEvent.StringProperty -> when (event.name) {
                "ab-loop-a" -> _abLoopASeconds.value = parseLoopPoint(event.value)
                "ab-loop-b" -> _abLoopBSeconds.value = parseLoopPoint(event.value)
            }
            is MpvEvent.DoubleProperty -> if (event.name == "time-pos") {
                enforceLoopBoundaryIfNeeded(event.value)
            }
            is MpvEvent.FlagProperty -> if (event.name == "eof-reached" && event.value) {
                val a = _abLoopASeconds.value
                val b = _abLoopBSeconds.value
                if (a >= 0.0 && b > a) {
                    awaitingLoopReset = true
                    EngineLog.i(TAG, "eof-reached: seeking to A=${a}s (B=${b}s)")
                    bridge.command(arrayOf("seek", a.toString(), "absolute", "exact"))
                    bridge.setPropertyBoolean("pause", false)
                }
            }
            is MpvEvent.Lifecycle -> when (event.id) {
                MpvNativeBridge.Event.PLAYBACK_RESTART -> {
                    // Re-arm the fallback guard after mpv finishes a seek or native loop jump;
                    // enforceLoopBoundaryIfNeeded still checks live time-pos < B before seeking.
                    val wasAwaiting = awaitingLoopReset
                    awaitingLoopReset = false
                    val a = _abLoopASeconds.value
                    val b = _abLoopBSeconds.value
                    if (a >= 0.0 && b > a) {
                        val livePos = bridge.getPropertyDouble("time-pos")
                        val seeking = bridge.getPropertyBoolean("seeking")
                        EngineLog.i(
                            TAG,
                            "PLAYBACK_RESTART: A=${a}s B=${b}s livePos=${livePos}s seeking=$seeking wasAwaiting=$wasAwaiting"
                        )
                    }
                }
                MpvNativeBridge.Event.FILE_LOADED,
                MpvNativeBridge.Event.END_FILE,
                MpvNativeBridge.Event.SHUTDOWN -> {
                    _abLoopASeconds.value = NO_LOOP
                    _abLoopBSeconds.value = NO_LOOP
                    awaitingLoopReset = false
                }
            }
            else -> Unit
        }
    }

    override fun reset() {
        _abLoopASeconds.value = NO_LOOP
        _abLoopBSeconds.value = NO_LOOP
        awaitingLoopReset = false
    }

    private fun enforceLoopBoundaryIfNeeded(timePosSeconds: Double) {
        val a = _abLoopASeconds.value
        val b = _abLoopBSeconds.value
        if (a < 0.0 || b <= a || !store.current.isPlaying) return
        if (timePosSeconds < b) {
            awaitingLoopReset = false
            return
        }
        if (awaitingLoopReset) return
        if (bridge.getPropertyBoolean("seeking") == true) {
            EngineLog.i(TAG, "enforceLoopBoundary: skipped (seeking=true) timePos=${timePosSeconds}s B=${b}s")
            return
        }
        // Confirm against live mpv time-pos before seeking: a queued event >= B may arrive after
        // mpv has already looped back to A natively, which would otherwise yank playback back twice.
        val livePosSeconds = bridge.getPropertyDouble("time-pos") ?: timePosSeconds
        if (livePosSeconds < b) {
            awaitingLoopReset = false
            EngineLog.i(TAG, "enforceLoopBoundary: skipped stale event timePos=${timePosSeconds}s livePos=${livePosSeconds}s B=${b}s")
            return
        }

        awaitingLoopReset = true
        EngineLog.i(TAG, "enforceLoopBoundary: seeking to A=${a}s (timePos=${timePosSeconds}s livePos=${livePosSeconds}s B=${b}s)")
        bridge.command(arrayOf("seek", a.toString(), "absolute", "exact"))
    }

    fun setLoopA(seconds: Double) {
        // ab-loop-a/b are numeric (time) properties and must be written as DOUBLE; a string write is rejected by mpv,
        // while local state still says 'set', so the UI shows A/B markers but nothing actually loops.
        bridge.setPropertyDouble("ab-loop-a", seconds)
        _abLoopASeconds.value = seconds
        EngineLog.i(
            TAG,
            "setLoopA: wrote ${seconds}s, readback=${bridge.getPropertyDouble("ab-loop-a")}"
        )
    }

    fun setLoopB(seconds: Double) {
        bridge.setPropertyDouble("ab-loop-b", seconds)
        _abLoopBSeconds.value = seconds
        EngineLog.i(
            TAG,
            "setLoopB: wrote ${seconds}s, readback=${bridge.getPropertyDouble("ab-loop-b")}"
        )
    }

    fun clearLoop() {
        bridge.setPropertyString("ab-loop-a", "no")
        bridge.setPropertyString("ab-loop-b", "no")
        _abLoopASeconds.value = NO_LOOP
        _abLoopBSeconds.value = NO_LOOP
        awaitingLoopReset = false
        EngineLog.i(TAG, "clearLoop: A/B points cleared")
    }
}
