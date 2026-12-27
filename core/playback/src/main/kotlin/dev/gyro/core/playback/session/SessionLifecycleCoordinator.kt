package dev.gyro.core.playback.session

import android.net.Uri
import dev.gyro.core.data.repository.MpvConfigRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.playback.model.PlaybackSource
import dev.gyro.core.domain.model.contentUri
import dev.gyro.core.playback.service.PlaybackServiceLauncher
import dev.gyro.core.playback.usecase.SavePlaybackProgressUseCase
import dev.gyro.engine.api.PlayerEngine
import dev.gyro.engine.model.PlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

private const val AUTO_ADVANCE_DELAY_MS = 500L
private const val CHECKPOINT_INTERVAL_MS = 10_000L
private const val CHECKPOINT_MIN_DELTA_MS = 5_000L

/**
 * Coordinates background observers (settings/mpv.conf sync, engine facts, auto-advance,
 * playback checkpoints) and app background/foreground/PiP lifecycle transitions for
 * [DefaultPlaybackSession].
 */
internal class SessionLifecycleCoordinator(
    private val engine: PlayerEngine,
    private val settingsRepository: SettingsRepository,
    private val mpvConfigRepository: MpvConfigRepository,
    private val serviceLauncher: PlaybackServiceLauncher,
    private val saveProgressUseCase: SavePlaybackProgressUseCase,
    private val sessionStateHolder: PlaybackSessionStateHolder,
    private val playlistStateHolder: PlaylistStateHolder,
    private val loadOrchestrator: MediaLoadOrchestrator,
    private val scope: CoroutineScope,
) {
    private val backgroundJob = AtomicReference<Job?>(null)
    private val oneShotBackgroundRequested = AtomicBoolean(false)

    @Volatile
    private var localRepeatModeOverridden = false

    fun start(onAutoAdvanceLoad: (PlaybackSource) -> Unit) {
        observeSettingsAndConfig()
        observeEngineFactsAndSnapshots()
        observePlaybackEndedForAutoAdvance(onAutoAdvanceLoad)
        observePlayPauseAndCheckpoints()
    }

    fun markRepeatModeOverridden() {
        localRepeatModeOverridden = true
    }

    fun requestOneShotBackgroundPlayback() {
        oneShotBackgroundRequested.set(true)
    }

    fun handleAppBackground(isPip: Boolean): Job? {
        if (isPip || !sessionStateHolder.sessionActive.value) {
            return null
        }
        val oneShot = oneShotBackgroundRequested.getAndSet(false)
        saveProgressUseCase()
        engine.render.detachSurface()
        backgroundJob.getAndSet(null)?.cancel()
        val capturedGen = sessionStateHolder.currentLoadGeneration()
        val job = scope.launch {
            val backgroundAudioEnabled = oneShot || settingsRepository.settings.first().backgroundAudio
            if (!sessionStateHolder.sessionActive.value ||
                sessionStateHolder.currentLoadGeneration() != capturedGen
            ) {
                return@launch
            }
            if (backgroundAudioEnabled) {
                engine.setBackgroundPlaybackAllowed(true)
            } else {
                engine.setBackgroundPlaybackAllowed(false)
                engine.pause()
            }
        }
        backgroundJob.getAndSet(job)?.cancel()
        return job
    }

    fun handleAppForeground() {
        oneShotBackgroundRequested.set(false)
        cancelBackgroundTransition()
    }

    fun handlePipDismissed(onReset: () -> Unit) {
        if (!sessionStateHolder.sessionActive.value) {
            return
        }
        cancelBackgroundTransition()
        onReset()
        saveProgressUseCase()
        engine.render.detachSurface()
        engine.setBackgroundPlaybackAllowed(false)
        engine.pause()
    }

    fun cancelBackgroundTransition() {
        backgroundJob.getAndSet(null)?.cancel()
    }

    private fun observeSettingsAndConfig() {
        scope.launch {
            var previousDefaultHwdec: String? = null
            var previousRepeatMode: String? = null
            combine(
                settingsRepository.settings,
                mpvConfigRepository.parsedOptions,
            ) { settings, options ->
                settings to options
            }.collect { (settings, options) ->
                syncRepeatMode(settings.playlistRepeatMode, previousRepeatMode)
                previousRepeatMode = settings.playlistRepeatMode

                val defaultHwdecChanged =
                    previousDefaultHwdec != null && previousDefaultHwdec != settings.defaultHwdec
                previousDefaultHwdec = settings.defaultHwdec
                val effectiveSettings = if (defaultHwdecChanged) {
                    sessionStateHolder.onDefaultHwdecChanged(settings.defaultHwdecMode)
                    settings
                } else {
                    sessionStateHolder.updateDefaultHwdecMode(settings.defaultHwdecMode)
                    val effectiveHwdec = sessionStateHolder.resolveEffectiveHwdecKey(settings.defaultHwdec)
                    if (effectiveHwdec == settings.defaultHwdec) {
                        settings
                    } else {
                        settings.copy(defaultHwdec = effectiveHwdec)
                    }
                }
                engine.configure(userOptions = options, settings = effectiveSettings)
            }
        }
    }

    private fun syncRepeatMode(modeName: String, previousRepeatMode: String?) {
        if (modeName.isBlank()) return
        val shouldApplyInitial = previousRepeatMode == null && !localRepeatModeOverridden
        val changed = previousRepeatMode != null && previousRepeatMode != modeName
        if (!shouldApplyInitial && !changed) return
        PlaylistRepeatMode.entries
            .firstOrNull { it.name == modeName }
            ?.let(playlistStateHolder::setRepeatMode)
    }

    private fun observeEngineFactsAndSnapshots() {
        // Eagerly observe engine facts synchronously before any load() can emit.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            engine.facts.collect { fact ->
                sessionStateHolder.onEngineFact(
                    fact = fact,
                    snapshot = engine.state.value,
                    currentTimePosMs = engine.readCurrentPositionMs(),
                    reloadUri = loadOrchestrator::reloadUriForRecovery,
                    reloadRawTarget = loadOrchestrator::reloadRawTargetForRecovery,
                    scope = scope,
                )
            }
        }

        scope.launch {
            engine.state.collect { snapshot ->
                sessionStateHolder.onEngineSnapshot(snapshot)
            }
        }
    }

    private fun observePlaybackEndedForAutoAdvance(onAutoAdvanceLoad: (PlaybackSource) -> Unit) {
        scope.launch {
            var advanceJob: Job? = null
            engine.playbackState.collect { state ->
                if (!sessionStateHolder.sessionActive.value || state != PlaybackState.ENDED) return@collect
                saveProgressUseCase()
                if (sessionStateHolder.consumeEndOfEpisodeSleepTimer()) {
                    advanceJob?.cancel()
                    return@collect
                }
                if (!playlistStateHolder.hasAutoAdvanceTarget) {
                    sessionStateHolder.cancelSleepTimer()
                    return@collect
                }
                val endedIndex = playlistStateHolder.currentIndex.value
                advanceJob?.cancel()
                advanceJob = launch {
                    delay(AUTO_ADVANCE_DELAY_MS)
                    if (!sessionStateHolder.sessionActive.value ||
                        engine.isPlaying.value ||
                        playlistStateHolder.currentIndex.value != endedIndex ||
                        !playlistStateHolder.hasAutoAdvanceTarget
                    ) {
                        return@launch
                    }
                    val next = playlistStateHolder.autoAdvance() ?: return@launch
                    val isRepeatingSameItem =
                        playlistStateHolder.repeatMode.value == PlaylistRepeatMode.LOOP_ONE ||
                            next.contentUri == engine.currentUri.value
                    onAutoAdvanceLoad(
                        PlaybackSource.UriItem(
                            uri = next.contentUri,
                            displayTitle = next.displayName,
                            initialWidth = next.width,
                            initialHeight = next.height,
                            startPositionOverrideMs = if (isRepeatingSameItem) 0L else null,
                        )
                    )
                }
            }
        }
    }

    private fun observePlayPauseAndCheckpoints() {
        scope.launch {
            var wasPlaying = engine.isPlaying.value
            engine.isPlaying.collect { playing ->
                if (!sessionStateHolder.sessionActive.value) {
                    wasPlaying = playing
                    return@collect
                }
                if (wasPlaying && !playing) {
                    saveProgressUseCase()
                } else if (!wasPlaying && playing) {
                    serviceLauncher.start()
                }
                wasPlaying = playing
            }
        }

        scope.launch {
            engine.isPlaying.collectLatest { playing ->
                if (!playing) return@collectLatest
                var lastCheckpointUri: Uri? = null
                var lastCheckpointPosMs = 0L
                while (isActive) {
                    delay(CHECKPOINT_INTERVAL_MS)
                    if (!sessionStateHolder.sessionActive.value) return@collectLatest
                    val snapshot = engine.state.value
                    val uri = snapshot.currentUri ?: continue
                    val dur = snapshot.durationMs
                    val pos = engine.readCurrentPositionMs()
                    if (dur > 0L && (uri != lastCheckpointUri || abs(pos - lastCheckpointPosMs) >= CHECKPOINT_MIN_DELTA_MS)) {
                        saveProgressUseCase()
                        lastCheckpointUri = uri
                        lastCheckpointPosMs = pos
                    }
                }
            }
        }
    }
}
