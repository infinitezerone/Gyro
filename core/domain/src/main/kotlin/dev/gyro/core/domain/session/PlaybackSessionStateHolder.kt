package dev.gyro.core.domain.session

import android.net.Uri
import dev.gyro.core.domain.model.PlaybackFailureReason
import dev.gyro.core.domain.model.PlaybackSessionEvent
import dev.gyro.core.model.HwdecMode
import dev.gyro.engine.api.PlayerEngine
import dev.gyro.engine.api.media.MediaItem
import dev.gyro.engine.model.PlaybackError
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.SessionPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

private const val AUTO_ADVANCE_DELAY_MS = 500L
private const val CHECKPOINT_INTERVAL_MS = 10_000L
private const val CHECKPOINT_MIN_DELTA_MS = 5_000L

/**
 * Single source of truth for the application-scoped playback session lifecycle:
 * - In-flight media load coordination and monotonic generation cancellation
 * - Session-bounded background monitoring (10s / pause checkpoints and `ENDED` auto-advance)
 * - Hardware-decode auto-fallback state machine and failure classification
 * - Session-scoped sleep timer countdown (survives UI/Activity lifecycle changes)
 *
 * All mutation and monitoring entry points are `internal` to `:core:domain` so external layers
 * only transition session state through domain UseCases or [PlaybackSession].
 */
@Singleton
class PlaybackSessionStateHolder @Inject constructor() {
    private val _sessionActive = MutableStateFlow(false)
    val sessionActive: StateFlow<Boolean> = _sessionActive.asStateFlow()

    private val _events = MutableSharedFlow<PlaybackSessionEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<PlaybackSessionEvent> = _events.asSharedFlow()

    private val _failureReason = MutableStateFlow<PlaybackFailureReason?>(null)
    val failureReason: StateFlow<PlaybackFailureReason?> = _failureReason.asStateFlow()

    private val _sleepTimerSecondsRemaining = MutableStateFlow(0L)
    val sleepTimerSecondsRemaining: StateFlow<Long> = _sleepTimerSecondsRemaining.asStateFlow()

    private val lock = Any()
    private var activeLoadJob: Job? = null
    private var trackingJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var pendingLoadUri: Uri? = null
    private var loadGeneration: Long = 0L

    private var lastHandledError: PlaybackError? = null

    /** Decoder forced on the engine: either a runtime user choice or a recovery decision. */
    private var hwdecOverride: HwdecMode? = null

    /** True when [hwdecOverride] came from [recoveryPolicy] rather than from the user. */
    private var overrideFromRecovery: Boolean = false

    /** Source the current recovery override belongs to; a new source drops it. */
    private var degradedSourceKey: String? = null

    /** The only place that decides whether a failing playback gets another attempt. */
    private val recoveryPolicy = PlaybackRecoveryPolicy()

    @Volatile
    internal var latestDefaultHwdecMode: HwdecMode = HwdecMode.HARDWARE_DIRECT
        private set

    internal fun emitEvent(event: PlaybackSessionEvent) {
        _events.tryEmit(event)
    }

    internal fun updateDefaultHwdecMode(mode: HwdecMode) {
        latestDefaultHwdecMode = mode
    }

    internal fun resolveEffectiveHwdecKey(configuredDefaultHwdec: String): String = synchronized(lock) {
        hwdecOverride?.persistedKey ?: configuredDefaultHwdec
    }

    internal fun onDefaultHwdecChanged(newDefaultMode: HwdecMode) {
        synchronized(lock) {
            latestDefaultHwdecMode = newDefaultMode
            hwdecOverride = null
            overrideFromRecovery = false
            degradedSourceKey = null
            recoveryPolicy.onSourceChanged(null)
        }
    }

    internal fun onExplicitHwdecSelected(mode: HwdecMode) {
        synchronized(lock) {
            hwdecOverride = mode
            overrideFromRecovery = false
        }
    }

    internal fun prepareNewLoad(
        preserveHwdecOverride: Boolean,
        defaultHwdecMode: HwdecMode,
        setEngineHwdec: (HwdecMode) -> Unit,
    ) {
        latestDefaultHwdecMode = defaultHwdecMode
        if (preserveHwdecOverride) return
        val shouldRestore = synchronized(lock) {
            _failureReason.value = null
            val hadOverride = hwdecOverride != null
            if (hadOverride) {
                hwdecOverride = null
                overrideFromRecovery = false
                degradedSourceKey = null
            }
            recoveryPolicy.onSourceChanged(null)
            hadOverride
        }
        if (shouldRestore) {
            setEngineHwdec(defaultHwdecMode)
        }
    }

    internal fun setSessionActive(active: Boolean) {
        val jobToCancel: Job?
        val monitorToCancel: Job?
        val sleepToCancel: Job?
        synchronized(lock) {
            _sessionActive.value = active
            if (!active) {
                loadGeneration++
                pendingLoadUri = null
                jobToCancel = activeLoadJob
                activeLoadJob = null
                monitorToCancel = trackingJob
                trackingJob = null
                sleepToCancel = sleepTimerJob
                sleepTimerJob = null
                _sleepTimerSecondsRemaining.value = 0L
                clearFailureStateLocked()
            } else {
                jobToCancel = null
                monitorToCancel = null
                sleepToCancel = null
            }
        }
        jobToCancel?.cancel()
        monitorToCancel?.cancel()
        sleepToCancel?.cancel()
    }

    internal fun cancelSleepTimer() {
        val previousJob: Job?
        synchronized(lock) {
            previousJob = sleepTimerJob
            sleepTimerJob = null
            _sleepTimerSecondsRemaining.value = 0L
        }
        previousJob?.cancel()
    }

    internal fun setSleepTimer(
        minutes: Int,
        scope: CoroutineScope,
        onExpire: () -> Unit,
    ) {
        if (minutes <= 0) {
            cancelSleepTimer()
            return
        }
        val previousJob: Job?
        synchronized(lock) {
            previousJob = sleepTimerJob
            _sleepTimerSecondsRemaining.value = minutes * 60L
            val newJob = scope.launch {
                while (_sleepTimerSecondsRemaining.value > 0L) {
                    delay(1_000L)
                    val remaining = (_sleepTimerSecondsRemaining.value - 1L).coerceAtLeast(0L)
                    _sleepTimerSecondsRemaining.value = remaining
                }
                onExpire()
            }
            sleepTimerJob = newJob
        }
        previousJob?.cancel()
    }

    /**
     * Ensures the session-bounded monitor is running while the session is active, automatically
     * persisting pause / 10s heartbeat checkpoints, auto-advancing on [PlaybackState.ENDED],
     * and classifying failures / falling back from hardware to software decoding independently of UI.
     */
    internal fun ensureSessionMonitor(
        scope: CoroutineScope,
        engine: PlayerEngine,
        playlist: Playlist,
        defaultHwdecFlow: Flow<HwdecMode>,
        onSaveProgress: () -> Unit,
        onAutoAdvanceNext: () -> Unit,
        onReloadUri: (Uri, Long, String?, Int, Int) -> Unit,
        onReloadRawTarget: (MediaItem) -> Unit,
        onEnsureServiceRunning: () -> Unit = {},
    ) {
        synchronized(lock) {
            if (!_sessionActive.value || trackingJob?.isActive == true) return
            trackingJob = scope.launch {
                var advanceJob: Job? = null

                // 1. Track configured default decoder mode while the session is active
                launch {
                    defaultHwdecFlow.collect { mode ->
                        latestDefaultHwdecMode = mode
                    }
                }

                // 2. Auto-advance when video ends, or clear sleep timer when queue finishes
                launch {
                    engine.playbackState.collect { state ->
                        if (state == PlaybackState.ENDED) {
                            if (playlist.hasAutoAdvanceTarget) {
                                val endedIndex = playlist.currentIndex.value
                                advanceJob?.cancel()
                                advanceJob = launch {
                                    delay(AUTO_ADVANCE_DELAY_MS)
                                    if (!_sessionActive.value ||
                                        engine.isPlaying.value ||
                                        playlist.currentIndex.value != endedIndex ||
                                        !playlist.hasAutoAdvanceTarget
                                    ) {
                                        return@launch
                                    }
                                    onAutoAdvanceNext()
                                }
                            } else {
                                // 播放列表全部结束且无后续自动连播目标时，主动清空未耗尽的定时器，避免后台空转残留
                                cancelSleepTimer()
                            }
                        }
                    }
                }

                // 3. Persist progress immediately when playback transitions from playing to paused,
                // and re-ensure the playback service is started when resuming from pause
                launch {
                    var wasPlaying = engine.isPlaying.value
                    engine.isPlaying.collect { playing ->
                        if (wasPlaying && !playing) {
                            onSaveProgress()
                        } else if (!wasPlaying && playing) {
                            onEnsureServiceRunning()
                        }
                        wasPlaying = playing
                    }
                }

                // 4. Periodic 10s checkpoint while playing (handles both forward playback and backward seeks)
                launch {
                    engine.isPlaying.collectLatest { playing ->
                        if (!playing) return@collectLatest
                        var lastCheckpointUri: Uri? = null
                        var lastCheckpointPosMs = 0L
                        while (isActive) {
                            delay(CHECKPOINT_INTERVAL_MS)
                            val snapshot = engine.state.value
                            val uri = snapshot.currentUri ?: continue
                            val dur = snapshot.durationMs
                            val pos = engine.timePosMs.value
                            if (dur > 0L && (uri != lastCheckpointUri || abs(pos - lastCheckpointPosMs) >= CHECKPOINT_MIN_DELTA_MS)) {
                                onSaveProgress()
                                lastCheckpointUri = uri
                                lastCheckpointPosMs = pos
                            }
                        }
                    }
                }

                // 5. Facts in, decisions out: error verdicts and recovery signals both go through
                // PlaybackRecoveryPolicy, so retry behaviour lives in exactly one place.
                launch {
                    engine.state.collect { snapshot ->
                        onEngineSnapshot(
                            snapshot = snapshot,
                            defaultHwdecMode = latestDefaultHwdecMode,
                            currentTimePosMs = engine.timePosMs.value,
                            setEngineHwdec = engine::setHwdec,
                            reloadUri = onReloadUri,
                            reloadRawTarget = onReloadRawTarget,
                        )
                    }
                }

                launch {
                    engine.degradationSignals.collect { signal ->
                        val snapshot = engine.state.value
                        val sourceKey = snapshot.currentUri?.toString()
                        val action = synchronized(lock) {
                            if (!_sessionActive.value) return@collect
                            recoveryPolicy.onSourceChanged(sourceKey)
                            recoveryPolicy.decideOnSignal(
                                signal = signal,
                                failedSourceLabel = snapshot.hwdecCurrent.ifBlank {
                                    snapshot.hwdecRequested
                                },
                            )
                        }
                        applyRecovery(
                            action = action,
                            snapshot = snapshot,
                            sourceKey = sourceKey,
                            currentTimePosMs = engine.timePosMs.value,
                            failedTarget = null,
                            setEngineHwdec = engine::setHwdec,
                            reloadUri = onReloadUri,
                            reloadRawTarget = onReloadRawTarget,
                        )
                    }
                }
            }
        }
    }

    internal fun onEngineSnapshot(
        snapshot: PlaybackSnapshot,
        defaultHwdecMode: HwdecMode,
        currentTimePosMs: Long,
        setEngineHwdec: (HwdecMode) -> Unit,
        reloadUri: (Uri, Long, String?, Int, Int) -> Unit,
        reloadRawTarget: (MediaItem) -> Unit,
    ) {
        val failedTarget = (snapshot.session as? SessionPhase.Failed)?.target?.takeIf { it.isNotBlank() }
        val currentKey = snapshot.currentUri?.toString()?.takeIf { it.isNotBlank() } ?: failedTarget

        var shouldRestoreHwdec = false
        var actionError: PlaybackError? = null
        synchronized(lock) {
            if (!_sessionActive.value) return

            // Carrying a recovery override into a different source would silently cripple it.
            if (currentKey != null && overrideFromRecovery && currentKey != degradedSourceKey) {
                hwdecOverride = null
                overrideFromRecovery = false
                degradedSourceKey = null
                shouldRestoreHwdec = true
            }

            if (snapshot.playbackState != PlaybackState.ERROR || snapshot.error == null) {
                lastHandledError = null
                _failureReason.value = null
            } else {
                val error = snapshot.error
                // Identity, not equality: the watcher reports a fresh instance per verdict.
                if (error != null && error !== lastHandledError) {
                    lastHandledError = error
                    actionError = error
                }
            }
        }

        recoveryPolicy.onSourceChanged(currentKey)
        if (shouldRestoreHwdec) setEngineHwdec(defaultHwdecMode)

        val error = actionError ?: return
        // The engine reports facts; this is the only place that turns them into an action.
        val action = when (error) {
            is PlaybackError.NoProgress -> recoveryPolicy.decide(
                trigger = error.trigger,
                hwdecInUse = error.hwdecInUse,
                failedSourceLabel = error.hwdecInUse.ifBlank { snapshot.hwdecRequested },
            )

            is PlaybackError.PlaybackFailed -> recoveryPolicy.decideOnDecoderError(
                hwdecInUse = snapshot.hwdecCurrent,
                failedSourceLabel = snapshot.hwdecCurrent.ifBlank { defaultHwdecMode.persistedKey },
            )

            is PlaybackError.SourcePermissionDenied ->
                PlaybackRecoveryPolicy.Action.Fail(
                    PlaybackFailureReason.PermissionDenied(snapshot.currentUri ?: Uri.EMPTY)
                )

            is PlaybackError.SourceUnreadable ->
                PlaybackRecoveryPolicy.Action.Fail(
                    PlaybackFailureReason.FileNotFound(snapshot.currentUri ?: Uri.EMPTY)
                )

            is PlaybackError.Unknown -> PlaybackRecoveryPolicy.Action.Fail(PlaybackFailureReason.Unknown)
        }
        applyRecovery(
            action = action,
            snapshot = snapshot,
            sourceKey = currentKey,
            currentTimePosMs = currentTimePosMs,
            failedTarget = failedTarget,
            setEngineHwdec = setEngineHwdec,
            reloadUri = reloadUri,
            reloadRawTarget = reloadRawTarget,
        )
    }

    /**
     * Carries out a [PlaybackRecoveryPolicy] decision.
     *
     * The retry path is identical whether the trigger was a deadline or a native signal, which is
     * the point of routing both through one policy: one reload implementation, one budget.
     */
    private fun applyRecovery(
        action: PlaybackRecoveryPolicy.Action,
        snapshot: PlaybackSnapshot,
        sourceKey: String?,
        currentTimePosMs: Long,
        failedTarget: String?,
        setEngineHwdec: (HwdecMode) -> Unit,
        reloadUri: (Uri, Long, String?, Int, Int) -> Unit,
        reloadRawTarget: (MediaItem) -> Unit,
    ) {
        when (action) {
            is PlaybackRecoveryPolicy.Action.Fail -> {
                synchronized(lock) { _failureReason.value = action.reason }
                _events.tryEmit(PlaybackSessionEvent.ErrorOccurred(action.reason))
                // No data at all means the native core itself stopped answering: every later load
                // in this process would queue behind the same blocked call. Tell the app layer so it
                // can end the process instead of leaving a shell that cannot play anything.
                if (action.reason == PlaybackFailureReason.PlayerUnresponsive) {
                    _events.tryEmit(PlaybackSessionEvent.EngineUnrecoverable)
                }
            }

            is PlaybackRecoveryPolicy.Action.ReloadWith -> {
                val from = HwdecMode.fromRuntimeValue(snapshot.hwdecCurrent)
                    ?: synchronized(lock) { hwdecOverride }
                    ?: latestDefaultHwdecMode
                synchronized(lock) {
                    hwdecOverride = action.hwdec
                    overrideFromRecovery = true
                    degradedSourceKey = sourceKey
                    _failureReason.value = null
                }
                setEngineHwdec(action.hwdec)
                _events.tryEmit(
                    PlaybackSessionEvent.HwdecAutoFallback(from = from, to = action.hwdec)
                )
                val resumePosMs = currentTimePosMs.coerceAtLeast(0L)
                val title = snapshot.mediaTitle.ifBlank { null }
                val targetUri = snapshot.currentUri
                if (targetUri != null) {
                    reloadUri(
                        targetUri,
                        resumePosMs,
                        title,
                        snapshot.videoDimensions.width,
                        snapshot.videoDimensions.height,
                    )
                } else if (failedTarget != null) {
                    reloadRawTarget(
                        MediaItem(
                            target = failedTarget,
                            title = title,
                            startPositionMs = resumePosMs,
                            initialDurationMs = snapshot.durationMs,
                            initialWidth = snapshot.videoDimensions.width,
                            initialHeight = snapshot.videoDimensions.height,
                        )
                    )
                }
            }
        }
    }

    /**
     * Marks the session active, cancels any previous in-flight load, and launches [block]
     * bound to a monotonically increasing generation token so stale completions cannot overwrite
     * newer loads or resurrect a terminated session.
     */
    internal fun launchLoad(
        uri: Uri,
        scope: CoroutineScope,
        block: suspend (isCurrentLoad: () -> Boolean) -> Unit,
    ): Job {
        val previousJob: Job?
        val newJob: Job
        synchronized(lock) {
            _sessionActive.value = true
            previousJob = activeLoadJob
            val token = ++loadGeneration
            pendingLoadUri = uri
            val isCurrent: () -> Boolean = {
                synchronized(lock) { _sessionActive.value && loadGeneration == token }
            }
            newJob = scope.launch {
                try {
                    block(isCurrent)
                } finally {
                    synchronized(lock) {
                        if (loadGeneration == token) {
                            pendingLoadUri = null
                            if (activeLoadJob === this.coroutineContext[Job]) {
                                activeLoadJob = null
                            }
                        }
                    }
                }
            }
            activeLoadJob = newJob
        }
        previousJob?.cancel()
        return newJob
    }

    /**
     * Returns true when [uri] is either currently being loaded in an active session, or is
     * already loaded in the active engine session (including [PlaybackState.PAUSED]).
     */
    internal fun isSessionHandlingUri(
        uri: Uri,
        currentEngineUri: Uri?,
        playbackState: PlaybackState,
    ): Boolean {
        synchronized(lock) {
            if (!_sessionActive.value) return false
            if (pendingLoadUri == uri && activeLoadJob?.isActive == true) return true
        }
        return currentEngineUri == uri &&
            playbackState != PlaybackState.IDLE &&
            playbackState != PlaybackState.ERROR
    }

    /**
     * Atomically transitions the session from active to inactive and cancels any in-flight load.
     * Returns the configured default [HwdecMode] to restore if an auto-fallback override was
     * active when the session ended, or null if no override was active.
     */
    internal fun consumeAutoFallbackOnEnd(): HwdecMode? = synchronized(lock) {
        if (overrideFromRecovery) latestDefaultHwdecMode else null
    }

    /**
     * Atomically transitions the session from active to inactive and cancels any in-flight load.
     * Returns true if the session transitioned from active to inactive; false if already inactive.
     */
    internal fun endSession(): Boolean {
        val jobToCancel: Job?
        val monitorToCancel: Job?
        val sleepToCancel: Job?
        synchronized(lock) {
            if (!_sessionActive.compareAndSet(expect = true, update = false)) {
                return false
            }
            loadGeneration++
            pendingLoadUri = null
            jobToCancel = activeLoadJob
            activeLoadJob = null
            monitorToCancel = trackingJob
            trackingJob = null
            sleepToCancel = sleepTimerJob
            sleepTimerJob = null
            _sleepTimerSecondsRemaining.value = 0L
            clearFailureStateLocked()
        }
        jobToCancel?.cancel()
        monitorToCancel?.cancel()
        sleepToCancel?.cancel()
        return true
    }

    private fun clearFailureStateLocked() {
        lastHandledError = null
        hwdecOverride = null
        overrideFromRecovery = false
        degradedSourceKey = null
        recoveryPolicy.onSourceChanged(null)
        _failureReason.value = null
    }
}
