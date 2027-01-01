package dev.gyro.engine.session

import dev.gyro.core.model.HwdecMode
import dev.gyro.engine.EngineSubsystem
import dev.gyro.engine.MpvEvent
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.audio.AudioFocusController
import dev.gyro.engine.config.HwdecValues
import dev.gyro.engine.model.EnginePlaybackException
import dev.gyro.engine.model.PlaybackFact
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.SessionPhase
import dev.gyro.engine.model.toFact
import dev.gyro.engine.state.PlaybackStore
import dev.gyro.engine.state.hasActiveAbLoop
import dev.gyro.engine.trace.EngineLog
import dev.gyro.engine.trace.SwitchTrace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MpvLoadException(
    reason: Int,
    message: String,
    cause: Throwable? = null,
) : EnginePlaybackException(reason, message, cause)

/**
 * Controller responsible for core playback actions (play, pause, speed, hwdec)
 * and mapping mpv playback lifecycle events into [PlaybackStore].
 */
open class PlaybackLifecycleController(
    private val bridge: MpvNativeBridge,
    private val store: PlaybackStore,
    private val audioFocusManager: AudioFocusController,
    private val getTimePosMs: () -> Long,
    private val getRequestedTitle: () -> String = { "" },
    private val onReplay: () -> Unit = NoOpReplay,
    private val onFact: (PlaybackFact) -> Unit = {},
    private val scopeProvider: () -> CoroutineScope? = { null },
    private val seekBufferingDelayMs: Long = DEFAULT_SEEK_BUFFERING_DELAY_MS,
    private val cacheSpeedStaleTimeoutMs: Long = DEFAULT_CACHE_SPEED_STALE_TIMEOUT_MS,
    private val elapsedRealtimeMs: () -> Long = { System.nanoTime() / 1_000_000L },
) : EngineSubsystem {

    private var cumulativeVoDropped: Long = 0L
    private var lastRawVoDrop: Long = 0L

    private var cumulativeDecDropped: Long = 0L
    private var lastRawDecDrop: Long = 0L

        /**
     * Decoder switched at runtime (manual switch by the user or a recovery policy); null means never switched.
     *
     * `hwdec-current` only has a value once decoding really starts, while mpv's `hwdec` property keeps the
     * requested value during a load. The load path uses this to tell 'the value requested for this file' from 'the value currently requested by the engine',
     * so a per-file override from the previous title is not reported as the current one.
     */
    @Volatile
    var requestedHwdec: String? = null
        private set

    @Volatile
    private var frameStepSuppressUntilMs: Long = 0L

    @Volatile
    private var diagnosticsObserved: Boolean = false

    @Volatile
    private var lastStreamError: String? = null

    private val bufferingLock = Any()
    private var isPausedForCache: Boolean = false
    private var isSeeking: Boolean = false
    private var seekBufferingActive: Boolean = false
    private var seekBufferingJob: Job? = null
    private var seekGeneration: Long = 0L
    private var cacheSpeedDecayJob: Job? = null
    private var cacheSpeedGeneration: Long = 0L

    companion object {
        private const val TAG = "PlaybackLifecycle"
        const val DEFAULT_SEEK_BUFFERING_DELAY_MS = 500L
        const val DEFAULT_CACHE_SPEED_STALE_TIMEOUT_MS = 2_500L
        private const val CACHE_GROWTH_EPSILON_SEC = 1e-3
        private const val FRAME_STEP_SUPPRESS_WINDOW_MS = 500L
        private val NoOpReplay: () -> Unit = {}

        /**
         * Properties consumed strictly by the on-demand stats / buffering HUD. Keeping them
         * unobserved when [PlaybackStore.hasDiagnosticsSubscribers] is false avoids constant
         * cross-JNI and event-queue churn during steady-state playback.
         */
        internal val DIAGNOSTICS_OBSERVERS: List<Pair<String, Int>> = listOf(
            "frame-drop-count" to MpvNativeBridge.Format.INT64,
            "decoder-frame-drop-count" to MpvNativeBridge.Format.INT64,
            "mistimed-frame-count" to MpvNativeBridge.Format.INT64,
            "vo-delayed-frame-count" to MpvNativeBridge.Format.INT64,
            "vsync-ratio" to MpvNativeBridge.Format.DOUBLE,
            "avsync" to MpvNativeBridge.Format.DOUBLE,
            "total-avsync-change" to MpvNativeBridge.Format.DOUBLE,
            "display-fps" to MpvNativeBridge.Format.DOUBLE,
            "estimated-display-fps" to MpvNativeBridge.Format.DOUBLE,
            "demuxer-cache-duration" to MpvNativeBridge.Format.DOUBLE,
            "cache-speed" to MpvNativeBridge.Format.INT64,
            "cache-buffering-state" to MpvNativeBridge.Format.INT64,
            "video-bitrate" to MpvNativeBridge.Format.INT64,
            "packet-video-bitrate" to MpvNativeBridge.Format.INT64,
            "audio-bitrate" to MpvNativeBridge.Format.INT64,
            "packet-audio-bitrate" to MpvNativeBridge.Format.INT64,
        )

        internal fun currentSessionTarget(phase: SessionPhase): String = when (phase) {
            is SessionPhase.Submitting -> phase.target
            is SessionPhase.AwaitingSurface -> phase.target
            is SessionPhase.Resolving -> phase.target
            is SessionPhase.Loaded -> phase.target
            is SessionPhase.Failed -> phase.target.orEmpty()
            SessionPhase.Idle -> ""
        }
    }

    override fun registerObservers() {
        bridge.observeProperty("pause", MpvNativeBridge.Format.FLAG)
        bridge.observeProperty("paused-for-cache", MpvNativeBridge.Format.FLAG)
        bridge.observeProperty("seeking", MpvNativeBridge.Format.FLAG)
        bridge.observeProperty("eof-reached", MpvNativeBridge.Format.FLAG)
        bridge.observeProperty("hwdec-current", MpvNativeBridge.Format.STRING)
        bridge.observeProperty("speed", MpvNativeBridge.Format.DOUBLE)
        bridge.observeProperty("media-title", MpvNativeBridge.Format.STRING)
        diagnosticsObserved = false
        if (store.hasDiagnosticsSubscribers) {
            setDiagnosticsObservationActive(true)
        }
    }

    @Synchronized
    fun setDiagnosticsObservationActive(active: Boolean) {
        if (diagnosticsObserved == active) return
        diagnosticsObserved = active
        if (active) {
            DIAGNOSTICS_OBSERVERS.forEach { (name, format) ->
                bridge.observeProperty(name, format)
            }
        } else {
            DIAGNOSTICS_OBSERVERS.forEach { (name, _) ->
                bridge.unobserveProperty(name)
            }
        }
    }

    override fun onEvent(event: MpvEvent) {
        when (event) {
            is MpvEvent.Lifecycle -> handleLifecycleEvent(event.id)
            is MpvEvent.EndFile -> handleEndFileEvent(event)
            is MpvEvent.StreamError -> handleStreamError(event.detail)
            is MpvEvent.LongProperty -> handleLongPropertyEvent(event)
            is MpvEvent.DoubleProperty -> handleDoublePropertyEvent(event)
            is MpvEvent.FlagProperty -> handleFlagPropertyEvent(event)
            is MpvEvent.StringProperty -> handleStringPropertyEvent(event)
            is MpvEvent.PropertyChanged -> Unit
            is MpvEvent.MissingSubtitleFont -> Unit
            is MpvEvent.Desync -> reconcileAfterEventGap(event.droppedEvents)
        }
    }

    private fun handleLifecycleEvent(id: Int) {
        when (id) {
            MpvNativeBridge.Event.FIRST_FRAME -> {
                val pos = getTimePosMs()
                SwitchTrace.log("KOTLIN_EVENT_FIRST_FRAME", "timePos=${pos}ms")
                EngineLog.i(TAG, "First frame presented at ${pos}ms")
            }
            MpvNativeBridge.Event.FILE_LOADED -> onFileLoaded()
            MpvNativeBridge.Event.END_FILE -> {
                clearBufferingFlags()
                store.update { it.copy(isPlaying = false, playbackState = PlaybackState.ENDED) }
            }
            MpvNativeBridge.Event.SHUTDOWN -> {
                clearBufferingFlags()
                store.update { it.copy(isPlaying = false, playbackState = PlaybackState.IDLE) }
            }
            MpvNativeBridge.Event.PLAYBACK_RESTART -> {
                cancelSeekBuffering()
                store.update { it.copy(playbackState = PlaybackState.READY) }
            }
        }
    }

    private fun onFileLoaded() {
        SwitchTrace.log("KOTLIN_EVENT_FILE_LOADED", "")
        clearBufferingFlags()
        lastStreamError = null
        cumulativeVoDropped = 0L
        lastRawVoDrop = 0L
        cumulativeDecDropped = 0L
        lastRawDecDrop = 0L
        store.updateDiagnostics {
            it.copy(
                droppedFrames = 0L,
                voDroppedFrames = 0L,
                decoderDroppedFrames = 0L,
                mistimedFrames = 0L,
                voDelayedFrames = 0L,
                totalAvSyncChangeSec = 0.0,
                cacheDurationSec = 0.0,
                cacheForwardBytes = 0L,
                cacheTotalBytes = 0L,
                cacheSpeedBytesPerSec = 0L,
                cacheBufferingPercent = 0,
            )
        }
        val hwdec = bridge.getPropertyString("hwdec-current") ?: "none"
        val mpvTitle = bridge.getPropertyString("media-title")?.takeIf { it.isNotBlank() }
        val isUnpaused = bridge.getBoolean("pause")?.let { !it }
        store.update { state ->
            val target = currentSessionTarget(state.session)
            val title = if (getRequestedTitle().isBlank() && mpvTitle != null) mpvTitle else state.mediaTitle
            state.copy(
                session = SessionPhase.Loaded(target),
                error = null,
                hwdecCurrent = hwdec,
                mediaTitle = title,
                playbackState = PlaybackState.READY,
                isPlaying = isUnpaused ?: state.isPlaying,
            )
        }
    }

    private fun handleEndFileEvent(event: MpvEvent.EndFile) {
        when (event.reason) {
            MpvNativeBridge.EndReason.EOF -> {
                clearBufferingFlags()
                store.update { it.copy(isPlaying = false, playbackState = PlaybackState.ENDED) }
            }
            MpvNativeBridge.EndReason.ERROR -> {
                clearBufferingFlags()
                val wasLoaded = store.current.session is SessionPhase.Loaded
                val target = currentSessionTarget(store.current.session)
                val streamDetail = lastStreamError
                lastStreamError = null
                val detailPrefix = streamDetail?.takeIf { it.isNotBlank() }?.let { "$it; " }.orEmpty()
                val cause = MpvLoadException(
                    reason = event.reason,
                    message = "${detailPrefix}mpv failed to load or play media (reason=${event.reason}, error=${event.error}, target=$target)",
                )
                val error = PlaybackErrorClassifier.fromMpvEndFileError(
                    cause = cause,
                    afterFileLoaded = wasLoaded,
                    mpvErrorCode = event.error,
                )
                val decoderInUse = store.current.hwdecCurrent
                store.update {
                    it.copy(
                        session = SessionPhase.Failed(target.ifBlank { null }, error),
                        error = error,
                        playbackState = PlaybackState.ERROR,
                        isPlaying = false,
                    )
                }
                onFact(error.toFact(decoderInUse))
            }
            MpvNativeBridge.EndReason.QUIT -> {
                clearBufferingFlags()
                store.update { it.copy(isPlaying = false, playbackState = PlaybackState.IDLE) }
            }
            MpvNativeBridge.EndReason.STOP,
            MpvNativeBridge.EndReason.REDIRECT -> Unit
        }
    }

    private fun handleStreamError(detail: String) {
        lastStreamError = detail.trim().takeIf { it.isNotEmpty() }
        val current = store.current
        if (current.session !is SessionPhase.Loaded || current.playbackState == PlaybackState.ERROR) {
            return
        }
        clearBufferingFlags()
        val target = currentSessionTarget(current.session)
        val cause = MpvLoadException(
            reason = MpvNativeBridge.EndReason.ERROR,
            message = "mpv stream error ($detail, target=$target)",
        )
        val error = PlaybackErrorClassifier.fromMpvEndFileError(
            cause = cause,
            afterFileLoaded = true,
            mpvErrorCode = 0,
        )
        val decoderInUse = current.hwdecCurrent
        store.update {
            it.copy(
                session = SessionPhase.Failed(target.ifBlank { null }, error),
                error = error,
                playbackState = PlaybackState.ERROR,
                isPlaying = false,
            )
        }
        onFact(error.toFact(decoderInUse))
    }

    private fun handleLongPropertyEvent(event: MpvEvent.LongProperty) {
        when (event.name) {
            "frame-drop-count" -> {
                cumulativeVoDropped += if (event.value >= lastRawVoDrop) (event.value - lastRawVoDrop) else event.value
                lastRawVoDrop = event.value
                store.updateDiagnostics {
                    it.copy(
                        droppedFrames = cumulativeVoDropped + cumulativeDecDropped,
                        voDroppedFrames = cumulativeVoDropped,
                    )
                }
            }
            "decoder-frame-drop-count" -> {
                cumulativeDecDropped += if (event.value >= lastRawDecDrop) (event.value - lastRawDecDrop) else event.value
                lastRawDecDrop = event.value
                store.updateDiagnostics {
                    it.copy(
                        droppedFrames = cumulativeVoDropped + cumulativeDecDropped,
                        decoderDroppedFrames = cumulativeDecDropped,
                    )
                }
            }
            "mistimed-frame-count" -> store.updateDiagnostics { it.copy(mistimedFrames = event.value) }
            "vo-delayed-frame-count" -> store.updateDiagnostics { it.copy(voDelayedFrames = event.value) }
            "cache-speed" -> {
                val bytesPerSec = event.value.coerceAtLeast(0L)
                store.updateDiagnostics { it.copy(cacheSpeedBytesPerSec = bytesPerSec) }
                if (bytesPerSec > 0L) {
                    armCacheSpeedDecay()
                } else {
                    cancelCacheSpeedDecay()
                }
            }
            "cache-buffering-state" -> {
                val percent = event.value.toInt().coerceIn(0, 100)
                var grewWithActiveSpeed = false
                store.updateDiagnostics { current ->
                    grewWithActiveSpeed =
                        percent > current.cacheBufferingPercent && current.cacheSpeedBytesPerSec > 0L
                    current.copy(cacheBufferingPercent = percent)
                }
                if (grewWithActiveSpeed) {
                    armCacheSpeedDecay()
                }
            }
            "video-bitrate" -> store.updateDiagnostics { it.copy(videoBitrate = event.value) }
            "packet-video-bitrate" -> store.updateDiagnostics {
                if (event.value > 0L && it.videoBitrate <= 0L) it.copy(videoBitrate = event.value) else it
            }
            "audio-bitrate" -> store.updateDiagnostics { it.copy(audioBitrate = event.value) }
            "packet-audio-bitrate" -> store.updateDiagnostics {
                if (event.value > 0L && it.audioBitrate <= 0L) it.copy(audioBitrate = event.value) else it
            }
        }
    }

    private fun handleDoublePropertyEvent(event: MpvEvent.DoubleProperty) {
        when (event.name) {
            "speed" -> store.update { it.copy(speed = event.value.toFloat()) }
            "estimated-vf-fps" -> store.updateDiagnostics { it.copy(fps = event.value) }
            "vsync-ratio" -> store.updateDiagnostics { it.copy(vsyncRatio = event.value) }
            "avsync" -> store.updateDiagnostics { it.copy(avSyncSec = event.value) }
            "total-avsync-change" -> store.updateDiagnostics { it.copy(totalAvSyncChangeSec = event.value) }
            "audio-delay" -> store.updateDiagnostics { it.copy(audioDelaySec = event.value) }
            "display-fps" -> store.updateDiagnostics { it.copy(displayFps = event.value) }
            "estimated-display-fps" -> store.updateDiagnostics { it.copy(estimatedDisplayFps = event.value) }
            "container-fps" -> store.updateDiagnostics { it.copy(containerFps = event.value) }
            "demuxer-cache-duration" -> updateDemuxerCacheDuration(event.value)
        }
    }

    private fun updateDemuxerCacheDuration(cacheDurationSec: Double) {
        val cacheStateJson = if (store.hasDiagnosticsSubscribers) {
            bridge.getPropertyString("demuxer-cache-state")
        } else {
            null
        }
        val fwBytes = cacheStateJson?.let { extractJsonLong(it, "fw-bytes") }
        val totalBytes = cacheStateJson?.let { extractJsonLong(it, "total-bytes") }
        var grewWithActiveSpeed = false
        store.updateDiagnostics { current ->
            val bufferGrew = cacheDurationSec > current.cacheDurationSec + CACHE_GROWTH_EPSILON_SEC ||
                (fwBytes != null && fwBytes > current.cacheForwardBytes)
            grewWithActiveSpeed = bufferGrew && current.cacheSpeedBytesPerSec > 0L
            current.copy(
                cacheDurationSec = cacheDurationSec,
                cacheForwardBytes = fwBytes ?: current.cacheForwardBytes,
                cacheTotalBytes = totalBytes ?: current.cacheTotalBytes,
            )
        }
        if (grewWithActiveSpeed) {
            armCacheSpeedDecay()
        }
    }

    private fun handleFlagPropertyEvent(event: MpvEvent.FlagProperty) {
        when (event.name) {
            "pause" -> {
                if (event.value) {
                    frameStepSuppressUntilMs = 0L
                } else if (elapsedRealtimeMs() < frameStepSuppressUntilMs) {
                    return
                }
                store.update {
                    when (it.playbackState) {
                        PlaybackState.ENDED,
                        PlaybackState.ERROR -> it
                        PlaybackState.BUFFERING -> it.copy(isPlaying = !event.value)
                        PlaybackState.IDLE,
                        PlaybackState.READY -> it.copy(
                            isPlaying = !event.value,
                            playbackState = if (!event.value) PlaybackState.READY else it.playbackState,
                        )
                    }
                }
            }
            "paused-for-cache" -> {
                if (!event.value) {
                    store.updateDiagnostics { it.copy(cacheBufferingPercent = 0) }
                }
                val shouldBuffer = synchronized(bufferingLock) {
                    isPausedForCache = event.value
                    isPausedForCache || seekBufferingActive
                }
                applyBufferingState(shouldBuffer)
            }
            "seeking" -> handleSeekingFlag(event.value)
            "eof-reached" -> handleEofReached(event.value)
        }
    }

    private fun handleStringPropertyEvent(event: MpvEvent.StringProperty) {
        when (event.name) {
            "hwdec-current" -> store.update { it.copy(hwdecCurrent = event.value) }
            "media-title" -> if (event.value.isNotBlank() && getRequestedTitle().isBlank()) {
                store.update { it.copy(mediaTitle = event.value) }
            }
        }
    }

    private fun handleEofReached(eofReached: Boolean) {
        if (eofReached) {
            if (store.current.hasActiveAbLoop) return
            val effectivePosMs = if (store.current.session is SessionPhase.Loaded) {
                bridge.getPropertyDouble("time-pos")
                    ?.let { (it * 1000.0).toLong().coerceAtLeast(0L) }
                    ?: getTimePosMs()
            } else {
                getTimePosMs()
            }
            val durationMs = store.current.durationMs
            val premature = effectivePosMs > 0L && PlaybackTimelineController.isPrematureEof(effectivePosMs, durationMs)
            clearBufferingFlags()
            store.update {
                when (it.playbackState) {
                    PlaybackState.ERROR -> it
                    else -> if (premature) {
                        EngineLog.w(
                            TAG,
                            "handleEofReached: premature EOF at ${effectivePosMs}ms / ${durationMs}ms; " +
                                "pausing instead of marking ENDED",
                        )
                        it.copy(
                            isPlaying = false,
                            playbackState = if (it.playbackState == PlaybackState.BUFFERING) {
                                PlaybackState.READY
                            } else {
                                it.playbackState
                            },
                        )
                    } else {
                        it.copy(isPlaying = false, playbackState = PlaybackState.ENDED)
                    }
                }
            }
        } else {
            store.update {
                if (it.playbackState == PlaybackState.ENDED) {
                    it.copy(playbackState = PlaybackState.READY)
                } else {
                    it
                }
            }
        }
    }

    private fun handleSeekingFlag(seeking: Boolean) {
        if (seeking) {
            val generation = synchronized(bufferingLock) {
                isSeeking = true
                seekBufferingJob?.cancel()
                seekBufferingJob = null
                ++seekGeneration
            }
            val scope = scopeProvider()
            if (seekBufferingDelayMs <= 0L || scope == null) {
                synchronized(bufferingLock) {
                    if (seekGeneration == generation && isSeeking) {
                        seekBufferingActive = true
                    }
                }
                applyBufferingState(true)
                return
            }
            val job = scope.launch {
                delay(seekBufferingDelayMs)
                val shouldActivate = synchronized(bufferingLock) {
                    if (seekGeneration == generation && isSeeking) {
                        seekBufferingActive = true
                        true
                    } else {
                        false
                    }
                }
                if (shouldActivate) {
                    applyBufferingState(true)
                }
            }
            synchronized(bufferingLock) {
                if (seekGeneration == generation && isSeeking) {
                    seekBufferingJob = job
                } else {
                    job.cancel()
                }
            }
        } else {
            val shouldBuffer = synchronized(bufferingLock) {
                isSeeking = false
                seekBufferingActive = false
                seekGeneration++
                seekBufferingJob?.cancel()
                seekBufferingJob = null
                isPausedForCache
            }
            applyBufferingState(shouldBuffer)
        }
    }

    private fun cancelSeekBuffering() {
        synchronized(bufferingLock) {
            isSeeking = false
            seekBufferingActive = false
            seekGeneration++
            seekBufferingJob?.cancel()
            seekBufferingJob = null
        }
    }

    private fun armCacheSpeedDecay() {
        val scope = scopeProvider() ?: return
        if (cacheSpeedStaleTimeoutMs <= 0L) return
        val generation = synchronized(bufferingLock) {
            cacheSpeedDecayJob?.cancel()
            cacheSpeedDecayJob = null
            ++cacheSpeedGeneration
        }
        val job = scope.launch {
            delay(cacheSpeedStaleTimeoutMs)
            val shouldClear = synchronized(bufferingLock) {
                if (cacheSpeedGeneration == generation) {
                    cacheSpeedDecayJob = null
                    true
                } else {
                    false
                }
            }
            if (shouldClear) {
                store.updateDiagnostics {
                    if (it.cacheSpeedBytesPerSec > 0L) it.copy(cacheSpeedBytesPerSec = 0L) else it
                }
            }
        }
        synchronized(bufferingLock) {
            if (cacheSpeedGeneration == generation) {
                cacheSpeedDecayJob = job
            } else {
                job.cancel()
            }
        }
    }

    private fun cancelCacheSpeedDecay() {
        synchronized(bufferingLock) {
            cacheSpeedGeneration++
            cacheSpeedDecayJob?.cancel()
            cacheSpeedDecayJob = null
        }
    }

    internal fun onLoadStarted() {
        lastStreamError = null
        clearBufferingFlags()
    }

    private fun clearBufferingFlags() {
        synchronized(bufferingLock) {
            isPausedForCache = false
            isSeeking = false
            seekBufferingActive = false
            seekGeneration++
            seekBufferingJob?.cancel()
            seekBufferingJob = null
            cacheSpeedGeneration++
            cacheSpeedDecayJob?.cancel()
            cacheSpeedDecayJob = null
        }
        store.updateDiagnostics {
            it.copy(
                cacheSpeedBytesPerSec = 0L,
                cacheBufferingPercent = 0,
            )
        }
    }

    private fun applyBufferingState(buffering: Boolean) {
        store.update {
            when (it.playbackState) {
                PlaybackState.ENDED,
                PlaybackState.ERROR -> it
                PlaybackState.IDLE,
                PlaybackState.BUFFERING,
                PlaybackState.READY -> when {
                    buffering -> it.copy(playbackState = PlaybackState.BUFFERING)
                    it.isPlaying -> it.copy(playbackState = PlaybackState.READY)
                    it.playbackState == PlaybackState.BUFFERING && it.session is SessionPhase.Loaded ->
                        it.copy(playbackState = PlaybackState.READY)
                    else -> it
                }
            }
        }
    }

    /**
     * A dropped lifecycle transition cannot be replayed, so the only recovery is to ask mpv how
     * things actually stand and move the state machine to match. Properties are always readable,
     * even for events the pipeline never observed.
     */
    private fun reconcileAfterEventGap(dropped: Int) {
        if (store.current.session !is SessionPhase.Loaded) {
            EngineLog.w(TAG, "Desync: $dropped lifecycle event(s) dropped with no loaded session")
            return
        }
        val eofReached = runCatching { bridge.getPropertyBoolean("eof-reached") }.getOrNull() == true
        val idle = runCatching { bridge.getPropertyBoolean("idle-active") }.getOrNull() == true
        val paused = runCatching { bridge.getPropertyBoolean("pause") }.getOrNull()
        EngineLog.e(
            TAG,
            "Desync: $dropped lifecycle event(s) dropped; reconciling (eof=$eofReached, " +
                "idle=$idle, pause=$paused)"
        )
        when {
            eofReached -> store.update {
                it.copy(isPlaying = false, playbackState = PlaybackState.ENDED)
            }
            idle -> store.update {
                it.copy(isPlaying = false, playbackState = PlaybackState.IDLE)
            }
            paused != null -> store.update {
                it.copy(isPlaying = !paused)
            }
        }
    }

    internal fun clearRequestedHwdec() {
        requestedHwdec = null
    }

    override fun onEngineInitialized(
        settings: dev.gyro.core.model.UserSettings,
        userOptions: Map<String, String>,
    ) = syncSpeedBaseline(userOptions, previousUserOptions = null, seedCurrentValue = true)

    override fun onConfigChanged(
        previousSettings: dev.gyro.core.model.UserSettings,
        newSettings: dev.gyro.core.model.UserSettings,
        previousUserOptions: Map<String, String>,
        newUserOptions: Map<String, String>,
    ) {
        syncSpeedBaseline(newUserOptions, previousUserOptions, seedCurrentValue = false)
        if (previousSettings.defaultHwdec != newSettings.defaultHwdec ||
            previousUserOptions["hwdec"] != newUserOptions["hwdec"]
        ) requestedHwdec = null
    }

    private fun syncSpeedBaseline(userOptions: Map<String, String>, previousUserOptions: Map<String, String>?, seedCurrentValue: Boolean) {
        val current = store.current
        val newRaw = userOptions.entries.firstOrNull { it.key.trim().equals("speed", ignoreCase = true) }?.value
        val baseline = newRaw?.trim()?.toDoubleOrNull()?.coerceIn(0.25, 4.0)?.toFloat() ?: 1.0f
        store.update { it.copy(speedBaseline = baseline, speed = if (seedCurrentValue) baseline else it.speed) }
        val removed = previousUserOptions != null && previousUserOptions.keys.any { it.trim().equals("speed", true) } && newRaw == null
        if (removed && current.speed == current.speedBaseline) setSpeed(baseline)
    }

    override fun reset() {
        cumulativeVoDropped = 0L
        lastRawVoDrop = 0L
        cumulativeDecDropped = 0L
        lastRawDecDrop = 0L
        requestedHwdec = null
        frameStepSuppressUntilMs = 0L
        diagnosticsObserved = false
        lastStreamError = null
        release()
    }

    internal fun beginFrameStep() {
        frameStepSuppressUntilMs = elapsedRealtimeMs() + FRAME_STEP_SUPPRESS_WINDOW_MS
        store.update { state ->
            if (state.isPlaying) state.copy(isPlaying = false) else state
        }
    }

    fun play() {
        frameStepSuppressUntilMs = 0L
        val currentDuration = store.current.durationMs
        val currentPos = getTimePosMs()
        val isAtEnd = store.current.playbackState == PlaybackState.ENDED ||
            (currentDuration > 0L && currentPos >= currentDuration - 500L)

        EngineLog.i(
            TAG,
            "play(): pos=${currentPos}ms, dur=${currentDuration}ms, state=${store.current.playbackState}, " +
                "ab=[${store.current.abLoopASeconds},${store.current.abLoopBSeconds}]"
        )
        if (isAtEnd) {
            EngineLog.i(TAG, "play(): video is at end, replaying from start")
            if (onReplay !== NoOpReplay) {
                onReplay()
            } else {
                bridge.command(arrayOf("seek", "0", "absolute"))
            }
            store.update { it.copy(playbackState = PlaybackState.READY) }
        }

        if (!audioFocusManager.requestPlay()) {
            EngineLog.i(TAG, "play(): playback suppressed until audio focus is granted")
            return
        }
        bridge.setPropertyBoolean("pause", false)
    }

    fun pause() {
        audioFocusManager.notifyUserPaused()
        bridge.setPropertyBoolean("pause", true)
    }

    fun togglePlayPause() {
        if (store.current.isPlaying) {
            pause()
        } else {
            play()
        }
    }

    fun setSpeed(speed: Float) {
        val clamped = speed.toDouble().coerceIn(0.25, 4.0)
        // Setting speed makes mpv rebuild its time-stretch filter, which briefly stalls A/V sync.
        // Ignore repeats so tapping the same preset (or a drag that quantizes to the current value)
        // does not trigger a needless rebuild.
        if (store.current.speed.toDouble() == clamped) return
        bridge.setPropertyDouble("speed", clamped)
    }

    fun setHwdec(mode: HwdecMode) {
        val target = HwdecValues.forMode(mode, bridge.isZeroCopySafe())
        bridge.setPropertyString("hwdec", target)
        // Request only: `hwdec-current` starts from the next decode, so the active mode must keep
        // coming from mpv (FILE_LOADED / property echo) instead of echoing the request back.
        requestedHwdec = target
        store.update { it.copy(hwdecRequested = target) }
    }

    fun abandonAudioFocus() {
        audioFocusManager.abandon()
    }

    /** Clears a sticky released state so a re-initialized engine can request focus again. */
    fun resetAudioFocus() {
        audioFocusManager.reset()
    }

    fun release() {
        cancelSeekBuffering()
        cancelCacheSpeedDecay()
        audioFocusManager.release()
    }

    private fun extractJsonLong(json: String, key: String): Long? {
        val pattern = "\"$key\":"
        val idx = json.indexOf(pattern)
        if (idx < 0) return null
        val start = idx + pattern.length
        return json.substring(start).trimStart().takeWhile { it == '-' || it.isDigit() }.toLongOrNull()
    }
}
