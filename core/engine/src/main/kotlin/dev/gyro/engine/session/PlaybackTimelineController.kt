package dev.gyro.engine.session

import dev.gyro.engine.EngineSubsystem
import dev.gyro.engine.MpvEvent
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.model.SessionPhase
import dev.gyro.engine.state.PlaybackStore
import dev.gyro.engine.state.hasActiveAbLoop
import dev.gyro.engine.trace.EngineLog
import dev.gyro.engine.tracks.TrackAndChapterManager
import dev.gyro.engine.video.GeometrySessionState
import dev.gyro.engine.video.VideoGeometryCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.abs

open class PlaybackTimelineController internal constructor(
    private val bridge: MpvNativeBridge,
    private val geometry: VideoGeometryCoordinator? = null,
    private val trackManager: TrackAndChapterManager,
    private val elapsedRealtimeMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val store: PlaybackStore = PlaybackStore()
) : EngineSubsystem {
    constructor(
        bridge: MpvNativeBridge,
        geometry: VideoGeometryCoordinator,
        trackManager: TrackAndChapterManager,
        store: PlaybackStore
    ) : this(bridge, geometry, trackManager, { System.nanoTime() / 1_000_000L }, store)

    companion object {
        private const val TAG = "PlaybackTimelineController"
        // mpv may land on a neighbouring keyframe instead of the exact target.
        private const val SEEK_SETTLE_TOLERANCE_MS = 1500L
        private const val SEEK_SETTLE_TIMEOUT_MS = 2500L
        private const val EOF_TAIL_MIN_TOLERANCE_MS = 10_000L
        private const val EOF_TAIL_RATIO = 0.02

        /**
         * Returns true when `eof-reached=true` arrives far before the end of a file with known
         * duration (for example, a mid-stream network/TLS failure surfaced as EOF under
         * `keep-open=yes`).
         */
        internal fun isPrematureEof(positionMs: Long, durationMs: Long): Boolean {
            if (durationMs <= 0L) return false
            val toleranceMs = maxOf(EOF_TAIL_MIN_TOLERANCE_MS, (durationMs * EOF_TAIL_RATIO).toLong())
            return durationMs - positionMs > toleranceMs
        }
    }

    private val _timePosMs = MutableStateFlow(0L)
    val timePosMs: StateFlow<Long> = _timePosMs.asStateFlow()
    val hasTimePosSubscribersFlow: Flow<Boolean>
        get() = _timePosMs.subscriptionCount.map { it > 0 }.distinctUntilChanged()

    private val _durationMs = store.property({ it.durationMs }) { s, v -> s.copy(durationMs = v) }
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _bufferedPosMs = MutableStateFlow(0L)
    val bufferedPosMs: StateFlow<Long> = _bufferedPosMs.asStateFlow()
    val hasBufferedPosSubscribersFlow: Flow<Boolean>
        get() = _bufferedPosMs.subscriptionCount.map { it > 0 }.distinctUntilChanged()

    @Volatile
    private var timePosObserved = false

    @Volatile
    private var bufferedPosObserved = false

    @Volatile
    private var fileLoaded = false

    @Volatile
    private var loadedAtGeometryState: GeometrySessionState? = null

    val isFileLoaded: Boolean
        get() = when (store.current.session) {
            is SessionPhase.Loaded -> true
            is SessionPhase.Resolving,
            is SessionPhase.AwaitingSurface,
            is SessionPhase.Submitting,
            is SessionPhase.Failed -> false
            SessionPhase.Idle -> {
                val geom = geometry
                if (geom == null) {
                    fileLoaded
                } else {
                    when (val geomState = geom.sessionState.value) {
                        is GeometrySessionState.Demuxed, is GeometrySessionState.Presenting -> true
                        else -> if (fileLoaded && geomState == loadedAtGeometryState) {
                            true
                        } else {
                            fileLoaded = false
                            false
                        }
                    }
                }
            }
        }

    private data class PendingSeek(
        val targetMs: Long,
        val originMs: Long,
        val issuedElapsedMs: Long,
    )

    @Volatile
    private var pendingSeek: PendingSeek? = null

    @Volatile
    private var pendingSeekMs = -1L

    @Volatile
    private var atEof = false

    @Volatile
    private var streamErrorObserved = false

    override fun registerObservers() {
        bridge.observeProperty("duration", MpvNativeBridge.Format.DOUBLE)
        bridge.observeProperty("eof-reached", MpvNativeBridge.Format.FLAG)
        timePosObserved = false
        bufferedPosObserved = false
        syncTimePosObservation()
        setBufferedPosObservationActive(_bufferedPosMs.subscriptionCount.value > 0)
    }

    @Synchronized
    fun syncTimePosObservation() {
        val needed = _timePosMs.subscriptionCount.value > 0 ||
            store.current.hasActiveAbLoop ||
            pendingSeek != null
        if (timePosObserved == needed) return
        timePosObserved = needed
        if (needed) {
            bridge.observeProperty("time-pos", MpvNativeBridge.Format.DOUBLE)
        } else {
            bridge.unobserveProperty("time-pos")
        }
    }

    @Synchronized
    fun setBufferedPosObservationActive(active: Boolean) {
        if (bufferedPosObserved == active) return
        bufferedPosObserved = active
        if (active) {
            bridge.observeProperty("demuxer-cache-time", MpvNativeBridge.Format.DOUBLE)
        } else {
            bridge.unobserveProperty("demuxer-cache-time")
        }
    }

    /**
     * Reads the live playback position when `time-pos` observation is paused; otherwise returns
     * the latest observed value without crossing JNI.
     */
    fun readCurrentPositionMs(): Long {
        if (isFileLoaded && !timePosObserved && !atEof && pendingSeek == null) {
            val freshMs = bridge.getPropertyDouble("time-pos")
                ?.let { (it * 1000.0).toLong().coerceAtLeast(0L) }
            if (freshMs != null) {
                _timePosMs.value = freshMs
                return freshMs
            }
        }
        return _timePosMs.value
    }

    override fun onEvent(event: MpvEvent) {
        when (event) {
            is MpvEvent.Lifecycle -> onLifecycleEvent(event.id)
            is MpvEvent.EndFile -> onEndFileEvent(event.reason)
            is MpvEvent.StreamError -> {
                streamErrorObserved = true
                pendingSeek = null
                atEof = false
            }
            is MpvEvent.FlagProperty -> if (event.name == "eof-reached") {
                onEofReachedChanged(event.value)
            }
            is MpvEvent.DoubleProperty -> when (event.name) {
                "time-pos" -> onPositionChanged(event.value)
                "duration" -> onDurationChanged(event.value)
                "demuxer-cache-time" -> onBufferedPositionChanged(event.value)
            }
            else -> Unit
        }
    }

    private fun onLifecycleEvent(id: Int) {
        when (id) {
            MpvNativeBridge.Event.FILE_LOADED -> onFileLoaded()
            MpvNativeBridge.Event.END_FILE -> markEof(unloaded = true)
            MpvNativeBridge.Event.PLAYBACK_RESTART -> {
                atEof = false
                val active = pendingSeek
                if (active != null && bridge.getPropertyBoolean("seeking") != true) {
                    val posMs = bridge.getPropertyDouble("time-pos")
                        ?.let { (it * 1000.0).toLong().coerceAtLeast(0L) }
                    if (posMs != null) {
                        val isStalePreSeek =
                            abs(active.targetMs - active.originMs) > SEEK_SETTLE_TOLERANCE_MS &&
                                abs(posMs - active.originMs) <= SEEK_SETTLE_TOLERANCE_MS &&
                                elapsedRealtimeMs() - active.issuedElapsedMs < SEEK_SETTLE_TIMEOUT_MS
                        if (isStalePreSeek) return
                        pendingSeek = null
                        _timePosMs.value = posMs
                        syncTimePosObservation()
                    } else {
                        pendingSeek = null
                        syncTimePosObservation()
                    }
                }
            }
            MpvNativeBridge.Event.SHUTDOWN -> clearPlaybackState()
        }
    }

    private fun onEndFileEvent(reason: Int) {
        when (reason) {
            MpvNativeBridge.EndReason.EOF -> markEof(unloaded = true)
            MpvNativeBridge.EndReason.QUIT,
            MpvNativeBridge.EndReason.ERROR -> clearPlaybackState()
        }
    }

    private fun onEofReachedChanged(reached: Boolean) {
        if (!reached) {
            atEof = false
        } else if (!store.current.hasActiveAbLoop) {
            markEof(unloaded = false)
        }
    }

    private fun clearPlaybackState() {
        fileLoaded = false
        loadedAtGeometryState = null
        atEof = false
        streamErrorObserved = false
        _bufferedPosMs.value = 0L
    }

    /**
     * Marks playback as having reached end-of-file and snaps [timePosMs] to [durationMs].
     *
     * With `keep-open=yes`, mpv emits `eof-reached=true` without unloading the file (`unloaded=false`),
     * so [fileLoaded] and cache state stay valid for subsequent seeks or replay. Premature EOF
     * (after a stream transfer error or mid-stream before the tail window) keeps the current
     * position instead of snapping to [durationMs].
     */
    private fun markEof(unloaded: Boolean) {
        val dur = _durationMs.value
        if (!unloaded) {
            val livePosMs = if (isFileLoaded) {
                bridge.getPropertyDouble("time-pos")
                    ?.let { (it * 1000.0).toLong().coerceAtLeast(0L) }
            } else {
                null
            }
            val effectivePosMs = livePosMs ?: _timePosMs.value
            if (streamErrorObserved || (effectivePosMs > 0L && isPrematureEof(effectivePosMs, dur))) {
                pendingSeek = null
                atEof = false
                if (livePosMs != null) {
                    _timePosMs.value = livePosMs
                }
                EngineLog.w(
                    TAG,
                    "markEof: suppressing premature EOF snap (pos=${effectivePosMs}ms, dur=${dur}ms, " +
                        "streamError=$streamErrorObserved)",
                )
                return
            }
        }
        if (unloaded) {
            fileLoaded = false
            loadedAtGeometryState = null
            _bufferedPosMs.value = 0L
        }
        pendingSeek = null
        atEof = true
        if (dur > 0L && !streamErrorObserved) {
            _timePosMs.value = dur
        }
    }

    override fun reset() {
        fileLoaded = false
        loadedAtGeometryState = null
        pendingSeek = null
        timePosObserved = false
        bufferedPosObserved = false
        pendingSeekMs = -1L
        atEof = false
        streamErrorObserved = false
        _timePosMs.value = 0L
        _durationMs.value = 0L
        _bufferedPosMs.value = 0L
    }

    fun observeEvents(scope: CoroutineScope): Job = scope.launch(
        Dispatchers.Unconfined,
        start = CoroutineStart.UNDISPATCHED
    ) {
        bridge.events.collect(::onEvent)
    }

    fun onLoadStarted(startPositionMs: Long, initialDurationMs: Long = 0L) {
        fileLoaded = false
        loadedAtGeometryState = null
        pendingSeek = null
        atEof = false
        streamErrorObserved = false
        val startMs = startPositionMs.coerceAtLeast(0L)
        _timePosMs.value = startMs
        _durationMs.value = initialDurationMs.coerceAtLeast(0L)
        _bufferedPosMs.value = startMs
    }

    fun onLoadCommandIssued() {
        pendingSeekMs = -1L
    }

    fun onFileLoaded() {
        fileLoaded = true
        atEof = false
        loadedAtGeometryState = geometry?.sessionState?.value
        if (pendingSeekMs >= 0L) {
            val target = pendingSeekMs
            pendingSeekMs = -1L
            // FILE_LOADED is authoritative even if geometry has not consumed the same event yet.
            seekAbsolute(target)
        }
    }

    fun onPositionChanged(positionSeconds: Double) {
        val positionMs = (positionSeconds * 1000.0).toLong().coerceAtLeast(0L)
        val activeSeek = pendingSeek
        if (activeSeek != null) {
            val reached = abs(positionMs - activeSeek.targetMs) <= SEEK_SETTLE_TOLERANCE_MS
            val stale = elapsedRealtimeMs() - activeSeek.issuedElapsedMs >= SEEK_SETTLE_TIMEOUT_MS
            // Pre-seek reports must not pull the displayed position back before mpv lands.
            if (!reached && !stale) return
            pendingSeek = null
            syncTimePosObservation()
        } else if (atEof) {
            return
        }
        _timePosMs.value = positionMs
    }

    fun onDurationChanged(durationSeconds: Double) {
        _durationMs.value = (durationSeconds * 1000.0).toLong().coerceAtLeast(0L)
    }

    fun onBufferedPositionChanged(positionSeconds: Double) {
        val rawMs = (positionSeconds * 1000.0).toLong().coerceAtLeast(_timePosMs.value)
        val dur = _durationMs.value
        _bufferedPosMs.value = if (dur > 0L) rawMs.coerceAtMost(dur) else rawMs
    }

    fun seekTo(positionMs: Long) {
        val dur = _durationMs.value
        if (store.current.playbackState == dev.gyro.engine.model.PlaybackState.ENDED && (dur <= 0L || positionMs < dur - 1000L)) {
            store.update { it.copy(playbackState = dev.gyro.engine.model.PlaybackState.READY) }
        }
        if (!isFileLoaded) {
            pendingSeekMs = positionMs
            return
        }
        seekAbsolute(positionMs)
    }

    private fun seekAbsolute(positionMs: Long) {
        beginPendingSeek(positionMs)
        val seconds = positionMs / 1000.0
        EngineLog.i(TAG, "seekAbsolute: target=${positionMs}ms (${seconds}s)")
        bridge.command(arrayOf("seek", "$seconds", "absolute"))
    }

    fun seekRelative(offsetMs: Long) {
        if (!isFileLoaded) return
        // Chained seeks build on the displayed target, or live mpv position when unobserved.
        val basePosMs = if (pendingSeek != null) pendingSeek!!.targetMs else readCurrentPositionMs()
        val targetMs = (basePosMs + offsetMs).coerceAtLeast(0L)
        beginPendingSeek(targetMs)
        val seconds = offsetMs / 1000.0
        bridge.command(arrayOf("seek", "$seconds", "relative"))
    }

    fun frameStep(forward: Boolean) {
        if (!isFileLoaded) return
        pendingSeek = null
        atEof = false
        bridge.command(arrayOf(if (forward) "frame-step" else "frame-back-step"))
    }

    fun seekToChapter(index: Int) {
        val chapterList = trackManager.chapters.value
        if (index !in chapterList.indices) {
            EngineLog.w(TAG, "seekToChapter: index $index out of bounds (0..${chapterList.size - 1})")
            return
        }
        if (!isFileLoaded) {
            pendingSeekMs = chapterList[index].timeMs
            return
        }
        beginPendingSeek(chapterList[index].timeMs)
        bridge.setPropertyLong("chapter", index.toLong())
        trackManager.onChapterPropertyChanged(index)
        EngineLog.i(TAG, "seekToChapter: jumped to chapter $index (${chapterList[index].title})")
    }

    private fun beginPendingSeek(targetMs: Long) {
        val target = targetMs.coerceAtLeast(0L)
        val origin = pendingSeek?.originMs ?: _timePosMs.value
        atEof = false
        streamErrorObserved = false
        pendingSeek = PendingSeek(
            targetMs = target,
            originMs = origin,
            issuedElapsedMs = elapsedRealtimeMs(),
        )
        _timePosMs.value = target
        syncTimePosObservation()
    }
}

@Deprecated("Use PlaybackTimelineController directly", ReplaceWith("PlaybackTimelineController"))
typealias RealPlaybackTimelineController = PlaybackTimelineController
