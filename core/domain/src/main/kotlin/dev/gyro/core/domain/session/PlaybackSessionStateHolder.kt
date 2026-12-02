package dev.gyro.core.domain.session

import android.net.Uri
import dev.gyro.core.domain.model.PlaybackFailureReason
import dev.gyro.core.domain.model.PlaybackSessionEvent
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.engine.api.media.MediaItem
import dev.gyro.engine.model.PlaybackFact
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.SessionPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Single source of truth for the application-scoped playback session state:
 * - In-flight media load coordination and monotonic generation cancellation
 * - Hardware-decode auto-fallback state machine and failure classification
 * - Session-scoped sleep timer countdown (survives UI/Activity lifecycle changes)
 *
 * All mutation entry points are `internal` to `:core:domain` so external layers
 * only transition session state through [DefaultPlaybackSession] / [PlaybackSession].
 */
internal class PlaybackSessionStateHolder {
    private val _sessionActive = MutableStateFlow(false)
    val sessionActive: StateFlow<Boolean> = _sessionActive.asStateFlow()

    private val _events = MutableSharedFlow<PlaybackSessionEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<PlaybackSessionEvent> = _events.asSharedFlow()

    private val _failureReason = MutableStateFlow<PlaybackFailureReason?>(null)
    val failureReason: StateFlow<PlaybackFailureReason?> = _failureReason.asStateFlow()

    private val _sleepTimerSecondsRemaining = MutableStateFlow(0L)
    val sleepTimerSecondsRemaining: StateFlow<Long> = _sleepTimerSecondsRemaining.asStateFlow()

    private val _sleepTimerMode = MutableStateFlow<SleepTimerMode>(SleepTimerMode.Off)
    val sleepTimerMode: StateFlow<SleepTimerMode> = _sleepTimerMode.asStateFlow()

    private val lock = Any()
    private var activeLoadJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var networkRetryJob: Job? = null
    private var pendingLoadUri: Uri? = null
    private var loadGeneration: Long = 0L

    /**
     * Headers each URI was last opened with, kept for the process lifetime so a reload of the same
     * source keeps its auth across non-singleton UseCase instances. Credentials stay in memory.
     */
    private val sessionHeaders = ConcurrentHashMap<String, Map<String, String>>()

    internal fun rememberSessionHeaders(uriKey: String, headers: Map<String, String>) {
        if (headers.isNotEmpty()) {
            sessionHeaders[uriKey] = headers
        }
    }

    internal fun getSessionHeaders(uriKey: String): Map<String, String> =
        sessionHeaders[uriKey].orEmpty()

    internal fun currentLoadGeneration(): Long = synchronized(lock) { loadGeneration }

    /** Decoder forced on the engine, and who forced it; null when the configuration decides. */
    private var hwdecOverride: HwdecOverride? = null

    /** What the recovery policy may still spend on the current source. */
    private val recoveryBudget = RecoveryBudget()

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
        hwdecOverride?.mode?.persistedKey ?: configuredDefaultHwdec
    }

    internal fun onDefaultHwdecChanged(newDefaultMode: HwdecMode) {
        synchronized(lock) {
            latestDefaultHwdecMode = newDefaultMode
            hwdecOverride = null
            recoveryBudget.onSourceChanged(null)
        }
    }

    internal fun onExplicitHwdecSelected(mode: HwdecMode) {
        synchronized(lock) {
            hwdecOverride = HwdecOverride.User(mode)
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
            val hadRecovery = when (hwdecOverride) {
                null, is HwdecOverride.User -> false
                is HwdecOverride.Recovery -> {
                    hwdecOverride = null
                    true
                }
            }
            recoveryBudget.onSourceChanged(null)
            hadRecovery
        }
        if (shouldRestore) {
            setEngineHwdec(defaultHwdecMode)
        }
    }

    internal fun setSessionActive(active: Boolean) {
        val jobToCancel: Job?
        val sleepToCancel: Job?
        val retryToCancel: Job?
        synchronized(lock) {
            _sessionActive.value = active
            if (!active) {
                loadGeneration++
                pendingLoadUri = null
                jobToCancel = activeLoadJob
                activeLoadJob = null
                sleepToCancel = sleepTimerJob
                sleepTimerJob = null
                retryToCancel = networkRetryJob
                networkRetryJob = null
                _sleepTimerSecondsRemaining.value = 0L
                _sleepTimerMode.value = SleepTimerMode.Off
                clearFailureStateLocked()
            } else {
                jobToCancel = null
                sleepToCancel = null
                retryToCancel = null
            }
        }
        jobToCancel?.cancel()
        sleepToCancel?.cancel()
        retryToCancel?.cancel()
    }

    internal fun cancelSleepTimer() {
        val previousJob: Job?
        synchronized(lock) {
            previousJob = sleepTimerJob
            sleepTimerJob = null
            _sleepTimerSecondsRemaining.value = 0L
            _sleepTimerMode.value = SleepTimerMode.Off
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
            val initialSeconds = minutes * 60L
            _sleepTimerSecondsRemaining.value = initialSeconds
            _sleepTimerMode.value = SleepTimerMode.AfterDuration(initialSeconds)
            val newJob = scope.launch {
                while (_sleepTimerSecondsRemaining.value > 0L) {
                    delay(1_000L)
                    val remaining = (_sleepTimerSecondsRemaining.value - 1L).coerceAtLeast(0L)
                    _sleepTimerSecondsRemaining.value = remaining
                    _sleepTimerMode.value = if (remaining > 0L) {
                        SleepTimerMode.AfterDuration(remaining)
                    } else {
                        SleepTimerMode.Off
                    }
                }
                onExpire()
            }
            sleepTimerJob = newJob
        }
        previousJob?.cancel()
    }

    internal fun setSleepTimerEndOfEpisode() {
        val previousJob: Job?
        synchronized(lock) {
            previousJob = sleepTimerJob
            sleepTimerJob = null
            _sleepTimerSecondsRemaining.value = 0L
            _sleepTimerMode.value = SleepTimerMode.EndOfCurrentEpisode
        }
        previousJob?.cancel()
    }

    internal fun consumeEndOfEpisodeSleepTimer(): Boolean = synchronized(lock) {
        if (_sleepTimerMode.value is SleepTimerMode.EndOfCurrentEpisode) {
            _sleepTimerMode.value = SleepTimerMode.Off
            true
        } else {
            false
        }
    }

    /**
     * Maintains the state derived from the engine snapshot.
     *
     * Deliberately decision-free: whether a failure earns another attempt is decided in
     * [onEngineFact], from the fact channel. This only keeps the recovery override scoped to the
     * source it was made for and clears stale failure text.
     */
    internal fun onEngineSnapshot(
        snapshot: PlaybackSnapshot,
        setEngineHwdec: (HwdecMode) -> Unit = {},
        defaultHwdecMode: HwdecMode = latestDefaultHwdecMode,
    ) {
        val failedTarget = (snapshot.session as? SessionPhase.Failed)?.target?.takeIf { it.isNotBlank() }
        val currentKey = snapshot.currentUri?.toString()?.takeIf { it.isNotBlank() } ?: failedTarget

        var shouldRestoreHwdec = false
        synchronized(lock) {
            if (!_sessionActive.value) return

            // Carrying a recovery override into a different source would silently cripple it.
            val override = hwdecOverride
            if (override is HwdecOverride.Recovery && currentKey != null && currentKey != override.sourceKey) {
                hwdecOverride = null
                shouldRestoreHwdec = true
            }
            if (snapshot.playbackState != PlaybackState.ERROR || snapshot.error == null) {
                _failureReason.value = null
            }
            recoveryBudget.onSourceChanged(currentKey)
        }
        if (shouldRestoreHwdec) setEngineHwdec(defaultHwdecMode)
    }

    /**
     * Turns one fact into an action.
     *
     * This is the only place that decides to retry, degrade or give up; the engine never does.
     */
    internal fun onEngineFact(
        fact: PlaybackFact,
        snapshot: PlaybackSnapshot,
        currentTimePosMs: Long,
        setEngineHwdec: (HwdecMode) -> Unit,
        reloadUri: (Uri, Long, String?, Int, Int) -> Unit,
        reloadRawTarget: (dev.gyro.engine.api.media.MediaItem) -> Unit,
        scope: CoroutineScope? = null,
    ) {
        val failedTarget = (snapshot.session as? SessionPhase.Failed)?.target?.takeIf { it.isNotBlank() }
        val currentKey = snapshot.currentUri?.toString()?.takeIf { it.isNotBlank() } ?: failedTarget
        val isNetworkSource = currentKey != null && PlaybackProgress.isNetworkStreamUri(currentKey)

        val action = synchronized(lock) {
            if (!_sessionActive.value) return
            recoveryBudget.onSourceChanged(currentKey)
            // A source that could not be opened is reported with the URI this layer owns; there is
            // nothing for the policy to decide about it.
            if (fact is PlaybackFact.SourceUnavailable) {
                PlaybackRecoveryPolicy.Action.Fail(
                    if (fact.permissionDenied) {
                        PlaybackFailureReason.PermissionDenied(snapshot.currentUri ?: Uri.EMPTY)
                    } else {
                        PlaybackFailureReason.FileNotFound(snapshot.currentUri ?: Uri.EMPTY)
                    }
                )
            } else {
                recoveryPolicy.decide(
                    fact = fact,
                    budget = recoveryBudget,
                    configuredHwdec = latestDefaultHwdecMode.persistedKey,
                    failedSourceLabel = fact.decoderInUse.ifBlank { snapshot.hwdecRequested },
                    isNetworkSource = isNetworkSource,
                )
            }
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
            scope = scope,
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
        reloadRawTarget: (dev.gyro.engine.api.media.MediaItem) -> Unit,
        scope: CoroutineScope?,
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
                    ?: synchronized(lock) { hwdecOverride?.mode }
                    ?: latestDefaultHwdecMode
                synchronized(lock) {
                    hwdecOverride = HwdecOverride.Recovery(action.hwdec, sourceKey)
                    _failureReason.value = null
                }
                setEngineHwdec(action.hwdec)
                _events.tryEmit(
                    PlaybackSessionEvent.HwdecAutoFallback(from = from, to = action.hwdec)
                )
                dispatchReload(snapshot, currentTimePosMs, failedTarget, reloadUri, reloadRawTarget)
            }

            is PlaybackRecoveryPolicy.Action.RetryAfterDelay -> {
                val resumePosMs = currentTimePosMs.coerceAtLeast(0L)
                if (scope == null) {
                    synchronized(lock) { _failureReason.value = null }
                    dispatchReload(snapshot, resumePosMs, failedTarget, reloadUri, reloadRawTarget)
                    return
                }
                val previousRetry: Job?
                synchronized(lock) {
                    _failureReason.value = null
                    previousRetry = networkRetryJob
                    val expectedGen = loadGeneration
                    networkRetryJob = scope.launch {
                        delay(action.delayMs)
                        val stillValid = synchronized(lock) {
                            _sessionActive.value && loadGeneration == expectedGen
                        }
                        if (!stillValid) return@launch
                        dispatchReload(snapshot, resumePosMs, failedTarget, reloadUri, reloadRawTarget)
                    }
                }
                previousRetry?.cancel()
            }

            PlaybackRecoveryPolicy.Action.Ignore -> Unit
        }
    }

    private fun dispatchReload(
        snapshot: PlaybackSnapshot,
        currentTimePosMs: Long,
        failedTarget: String?,
        reloadUri: (Uri, Long, String?, Int, Int) -> Unit,
        reloadRawTarget: (dev.gyro.engine.api.media.MediaItem) -> Unit,
    ) {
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
        val previousRetry: Job?
        val newJob: Job
        synchronized(lock) {
            _sessionActive.value = true
            previousJob = activeLoadJob
            previousRetry = networkRetryJob
            networkRetryJob = null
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
        previousRetry?.cancel()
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
        // Treat ERROR on the active session's current URI as still handled for `skipIfAlreadyActive`
        // (used by PlayerScreen initialization) so a failed external intent is not loaded twice.
        // Explicit retries and new external intents pass `skipIfAlreadyActive = false`.
        return currentEngineUri == uri &&
            playbackState != PlaybackState.IDLE
    }

    internal data class EndSessionResult(
        val ended: Boolean,
        val restoreHwdec: HwdecMode?,
    )

    /**
     * Atomically transitions the session from active to inactive, cancels any in-flight load,
     * and returns the configured default [HwdecMode] to restore if an override was active.
     */
    internal fun endSession(): EndSessionResult {
        val jobToCancel: Job?
        val sleepToCancel: Job?
        val retryToCancel: Job?
        val restoreHwdec: HwdecMode?
        synchronized(lock) {
            if (!_sessionActive.compareAndSet(expect = true, update = false)) {
                return EndSessionResult(ended = false, restoreHwdec = null)
            }
            restoreHwdec = when (hwdecOverride) {
                null -> null
                is HwdecOverride.Recovery, is HwdecOverride.User -> latestDefaultHwdecMode
            }
            loadGeneration++
            pendingLoadUri = null
            jobToCancel = activeLoadJob
            activeLoadJob = null
            sleepToCancel = sleepTimerJob
            sleepTimerJob = null
            retryToCancel = networkRetryJob
            networkRetryJob = null
            _sleepTimerSecondsRemaining.value = 0L
            _sleepTimerMode.value = SleepTimerMode.Off
            clearFailureStateLocked()
        }
        jobToCancel?.cancel()
        sleepToCancel?.cancel()
        retryToCancel?.cancel()
        return EndSessionResult(ended = true, restoreHwdec = restoreHwdec)
    }

    private fun clearFailureStateLocked() {
        hwdecOverride = null
        recoveryBudget.onSourceChanged(null)
        _failureReason.value = null
    }

    /**
     * Who forced a decoder on the engine, and for which source.
     *
     * Two facts share one field on purpose: only a recovery override is scoped to a source and
     * must be dropped when the user opens something else, while a user's explicit choice survives
     * until they change it. Keeping them as separate flags let the two disagree.
     */
    private sealed interface HwdecOverride {
        val mode: HwdecMode

        data class User(override val mode: HwdecMode) : HwdecOverride

        data class Recovery(override val mode: HwdecMode, val sourceKey: String?) : HwdecOverride
    }
}
