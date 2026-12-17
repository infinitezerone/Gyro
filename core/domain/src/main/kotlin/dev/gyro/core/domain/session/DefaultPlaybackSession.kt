package dev.gyro.core.domain.session

import android.net.Uri
import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.data.repository.ExternalSubtitleStore
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.MpvConfigRepository
import dev.gyro.core.data.repository.NoOpExternalSubtitleStore
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SkipProfileRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.data.repository.ThumbnailRepository
import dev.gyro.core.domain.cast.CastController
import dev.gyro.core.domain.cast.DefaultCastController
import dev.gyro.core.domain.model.PlaybackFailureReason
import dev.gyro.core.domain.model.PlaybackSessionEvent
import dev.gyro.core.domain.model.PlaybackSessionInfo
import dev.gyro.core.domain.model.PlaybackSource
import dev.gyro.core.domain.model.PlaybackTriggerSource
import dev.gyro.core.domain.model.PlaylistStep
import dev.gyro.core.domain.model.SessionEndReason
import dev.gyro.core.domain.model.contentUri
import dev.gyro.core.domain.service.PlaybackServiceLauncher
import dev.gyro.core.domain.usecase.BrowseRemoteDirectoryUseCase
import dev.gyro.core.domain.usecase.SavePlaybackProgressUseCase
import dev.gyro.core.model.CastSessionState
import dev.gyro.core.model.CastTransportState
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.MIN_AB_LOOP_DURATION_SECONDS
import dev.gyro.engine.api.PlayerEngine
import dev.gyro.engine.model.RenderBackendState
import dev.gyro.engine.api.controller.AudioController
import dev.gyro.engine.api.controller.RenderController
import dev.gyro.engine.api.controller.TuningController
import dev.gyro.engine.api.controller.VideoController
import dev.gyro.engine.model.PlaybackDiagnostics
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.TrackType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

private const val AUTO_ADVANCE_DELAY_MS = 500L
private const val CHECKPOINT_INTERVAL_MS = 10_000L
private const val CHECKPOINT_MIN_DELTA_MS = 5_000L

/**
 * Singleton aggregate root for the active playback session, owning [PlayerEngine] coordination,
 * media loading, background/PiP transitions, playlist stepping, and eager fact monitoring.
 */
@Singleton
class DefaultPlaybackSession internal constructor(
    private val engine: PlayerEngine,
    private val mediaRepository: MediaRepository,
    private val historyRepository: PlaybackHistoryRepository,
    private val settingsRepository: SettingsRepository,
    private val mpvConfigRepository: MpvConfigRepository,
    private val subtitleRepository: SubtitleRepository,
    private val thumbnailRepository: ThumbnailRepository,
    private val serviceLauncher: PlaybackServiceLauncher,
    private val saveProgressUseCase: SavePlaybackProgressUseCase,
    @ApplicationScope private val scope: CoroutineScope,
    private val sessionStateHolder: PlaybackSessionStateHolder = PlaybackSessionStateHolder(),
    private val playlistStateHolder: PlaylistStateHolder = PlaylistStateHolder(),
    private val skipProfileRepository: SkipProfileRepository = NoOpSkipProfileRepository,
    private val browseRemoteDirectory: BrowseRemoteDirectoryUseCase? = null,
    private val externalSubtitleStore: ExternalSubtitleStore = NoOpExternalSubtitleStore,
    private val externalSubtitleHolder: SessionExternalSubtitleHolder = SessionExternalSubtitleHolder(),
    private val castController: DefaultCastController? = null,
) : PlaybackSession {

    @Inject
    constructor(
        engine: PlayerEngine,
        mediaRepository: MediaRepository,
        historyRepository: PlaybackHistoryRepository,
        settingsRepository: SettingsRepository,
        mpvConfigRepository: MpvConfigRepository,
        subtitleRepository: SubtitleRepository,
        thumbnailRepository: ThumbnailRepository,
        serviceLauncher: PlaybackServiceLauncher,
        saveProgressUseCase: SavePlaybackProgressUseCase,
        skipProfileRepository: SkipProfileRepository,
        browseRemoteDirectory: BrowseRemoteDirectoryUseCase,
        externalSubtitleStore: ExternalSubtitleStore,
        externalSubtitleHolder: SessionExternalSubtitleHolder,
        castController: DefaultCastController,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        engine = engine,
        mediaRepository = mediaRepository,
        historyRepository = historyRepository,
        settingsRepository = settingsRepository,
        mpvConfigRepository = mpvConfigRepository,
        subtitleRepository = subtitleRepository,
        thumbnailRepository = thumbnailRepository,
        serviceLauncher = serviceLauncher,
        saveProgressUseCase = saveProgressUseCase,
        scope = scope,
        sessionStateHolder = PlaybackSessionStateHolder(),
        playlistStateHolder = PlaylistStateHolder(),
        skipProfileRepository = skipProfileRepository,
        browseRemoteDirectory = browseRemoteDirectory,
        externalSubtitleStore = externalSubtitleStore,
        externalSubtitleHolder = externalSubtitleHolder,
        castController = castController,
    )

    constructor(
        engine: PlayerEngine,
        mediaRepository: MediaRepository,
        historyRepository: PlaybackHistoryRepository,
        settingsRepository: SettingsRepository,
        mpvConfigRepository: MpvConfigRepository,
        subtitleRepository: SubtitleRepository,
        thumbnailRepository: ThumbnailRepository,
        serviceLauncher: PlaybackServiceLauncher,
        saveProgressUseCase: SavePlaybackProgressUseCase,
        scope: CoroutineScope,
    ) : this(
        engine = engine,
        mediaRepository = mediaRepository,
        historyRepository = historyRepository,
        settingsRepository = settingsRepository,
        mpvConfigRepository = mpvConfigRepository,
        subtitleRepository = subtitleRepository,
        thumbnailRepository = thumbnailRepository,
        serviceLauncher = serviceLauncher,
        saveProgressUseCase = saveProgressUseCase,
        skipProfileRepository = NoOpSkipProfileRepository,
        scope = scope,
    )

    private val backgroundJob = AtomicReference<Job?>(null)
    private val oneShotBackgroundRequested = AtomicBoolean(false)
    private val trackPreferenceHolder = SessionTrackPreferenceHolder()
    @Volatile
    private var localRepeatModeOverridden = false

    private val loadOrchestrator = MediaLoadOrchestrator(
        engine = engine,
        mediaRepository = mediaRepository,
        historyRepository = historyRepository,
        settingsRepository = settingsRepository,
        subtitleRepository = subtitleRepository,
        serviceLauncher = serviceLauncher,
        saveProgressUseCase = saveProgressUseCase,
        sessionStateHolder = sessionStateHolder,
        playlistStateHolder = playlistStateHolder,
        trackPreferenceHolder = trackPreferenceHolder,
        scope = scope,
        browseRemoteDirectory = browseRemoteDirectory,
        externalSubtitleStore = externalSubtitleStore,
        externalSubtitleHolder = externalSubtitleHolder,
    )

    private val skipCoordinator = SessionSkipCoordinator(
        engine = engine,
        settingsRepository = settingsRepository,
        skipProfileRepository = skipProfileRepository,
        sessionStateHolder = sessionStateHolder,
        playlistStateHolder = playlistStateHolder,
        scope = scope,
        onSkipToNext = { navigate(PlaylistStep.Next) },
        onAutoSkipped = { kind, fromMs, toMs ->
            sessionStateHolder.emitEvent(PlaybackSessionEvent.AutoSkipped(kind, fromMs, toMs))
        },
    )

    override val sessionInfo: StateFlow<PlaybackSessionInfo> = combine(
        sessionStateHolder.sessionActive,
        engine.currentUri,
    ) { active, uri ->
        PlaybackSessionInfo(isActive = active, activeUri = uri)
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = PlaybackSessionInfo(
            isActive = sessionStateHolder.sessionActive.value,
            activeUri = engine.currentUri.value,
        ),
    )

    init {
        castController?.attachLocalHost(
            object : DefaultCastController.LocalPlaybackHost {
                override fun snapshot(): DefaultCastController.LocalMediaSnapshot {
                    val uri = engine.currentUri.value
                    val snap = engine.state.value
                    return DefaultCastController.LocalMediaSnapshot(
                        currentUri = uri,
                        mediaTitle = snap.mediaTitle,
                        timePosMs = engine.timePosMs.value,
                        durationMs = snap.durationMs,
                        tracks = snap.tracks,
                        httpHeaders = uri?.let { sessionStateHolder.getSessionHeaders(it.toString()) }.orEmpty(),
                    )
                }

                override fun pauseLocal() = engine.pause()

                override fun onCastDisconnected(mediaUri: String?, positionMs: Long, resumeLocal: Boolean) {
                    if (mediaUri != null && positionMs > 0L && engine.currentUri.value?.toString() == mediaUri) {
                        engine.seekTo(positionMs)
                    }
                    if (resumeLocal) {
                        engine.play()
                    }
                }
            }
        )

        scope.launch {
            var previousDefaultHwdec: String? = null
            var previousRepeatMode: String? = null
            combine(
                settingsRepository.settings,
                mpvConfigRepository.parsedOptions,
            ) { settings, options ->
                settings to options
            }.collect { (settings, options) ->
                if (settings.playlistRepeatMode.isNotBlank() &&
                    ((previousRepeatMode == null && !localRepeatModeOverridden) ||
                        (previousRepeatMode != null && previousRepeatMode != settings.playlistRepeatMode))
                ) {
                    PlaylistRepeatMode.entries
                        .firstOrNull { it.name == settings.playlistRepeatMode }
                        ?.let(playlistStateHolder::setRepeatMode)
                }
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

        // Eagerly observe engine facts synchronously before any load() can emit.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            engine.facts.collect { fact ->
                sessionStateHolder.onEngineFact(
                    fact = fact,
                    snapshot = engine.state.value,
                    currentTimePosMs = engine.timePosMs.value,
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

        // Auto-advance when video ends, or clear sleep timer when queue finishes.
        scope.launch {
            var advanceJob: Job? = null
            engine.playbackState.collect { state ->
                if (!sessionStateHolder.sessionActive.value) return@collect
                if (state == PlaybackState.ENDED) {
                    saveProgressUseCase()
                    if (sessionStateHolder.consumeEndOfEpisodeSleepTimer()) {
                        advanceJob?.cancel()
                        return@collect
                    }
                    if (playlistStateHolder.hasAutoAdvanceTarget) {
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
                            load(
                                PlaybackSource.UriItem(
                                    uri = next.contentUri,
                                    displayTitle = next.displayName,
                                    initialWidth = next.width,
                                    initialHeight = next.height,
                                    startPositionOverrideMs = if (isRepeatingSameItem) 0L else null,
                                )
                            )
                        }
                    } else {
                        // 播放列表全部结束且无后续自动连播目标时，主动清空未耗尽的定时器，避免后台空转残留
                        sessionStateHolder.cancelSleepTimer()
                    }
                }
            }
        }

        // Persist progress on playing -> paused, and re-ensure service on paused -> playing.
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

        // Periodic 10s checkpoint while playing.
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
                    val pos = engine.timePosMs.value
                    if (dur > 0L && (uri != lastCheckpointUri || abs(pos - lastCheckpointPosMs) >= CHECKPOINT_MIN_DELTA_MS)) {
                        saveProgressUseCase()
                        lastCheckpointUri = uri
                        lastCheckpointPosMs = pos
                    }
                }
            }
        }
    }

    override val state: StateFlow<PlaybackSnapshot> = if (castController == null) {
        engine.state
    } else {
        combine(engine.state, castController.sessionState) { snapshot, castState ->
            projectCastSnapshot(snapshot, castState)
        }.stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = projectCastSnapshot(engine.state.value, castController.sessionState.value),
        )
    }
    override val diagnostics: StateFlow<PlaybackDiagnostics> get() = engine.diagnostics
    override val renderBackendState: StateFlow<RenderBackendState> get() = engine.renderBackendState

    override val isPlaying: StateFlow<Boolean> = if (castController == null) {
        engine.isPlaying
    } else {
        combine(engine.isPlaying, castController.sessionState) { localPlaying, castState ->
            when (castState) {
                is CastSessionState.Connected -> castState.transportState == CastTransportState.PLAYING
                is CastSessionState.Connecting -> false
                else -> localPlaying
            }
        }.stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = engine.isPlaying.value,
        )
    }
    override val playbackState: StateFlow<PlaybackState> = if (castController == null) {
        engine.playbackState
    } else {
        combine(engine.playbackState, castController.sessionState) { localState, castState ->
            when (castState) {
                is CastSessionState.Connected -> mapCastTransportToPlaybackState(castState.transportState)
                is CastSessionState.Connecting -> PlaybackState.BUFFERING
                else -> localState
            }
        }.stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = engine.playbackState.value,
        )
    }
    override val currentUri: StateFlow<Uri?> get() = engine.currentUri
    override val timePosMs: StateFlow<Long> = if (castController == null) {
        engine.timePosMs
    } else {
        combine(engine.timePosMs, castController.sessionState) { localPos, castState ->
            (castState as? CastSessionState.Connected)?.positionMs ?: localPos
        }.stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = engine.timePosMs.value,
        )
    }
    override val bufferedPosMs: StateFlow<Long> get() = engine.bufferedPosMs
    override val playlist: Playlist get() = playlistStateHolder
    override val queue: QueueController get() = playlistStateHolder
    override val skip: SessionSkipController get() = skipCoordinator
    override val cast: CastController get() = castController ?: CastController.NoOp
    override val render: RenderController get() = engine.render
    override val video: VideoController get() = engine.video
    override val audio: AudioController get() = engine.audio
    override val tuning: TuningController get() = engine.tuning
    override val failureReason: StateFlow<PlaybackFailureReason?> get() = sessionStateHolder.failureReason
    override val events: SharedFlow<PlaybackSessionEvent> get() = sessionStateHolder.events
    override val sleepTimerSecondsRemaining: StateFlow<Long> get() = sessionStateHolder.sleepTimerSecondsRemaining
    override val sleepTimerMode: StateFlow<SleepTimerMode> get() = sessionStateHolder.sleepTimerMode

    override fun load(source: PlaybackSource): Job? {
        val targetUri = when (source) {
            is PlaybackSource.FromPlaylist -> source.targetItem.contentUri
            is PlaybackSource.Single -> source.uri
            is PlaybackSource.UriItem -> source.uri
        }
        castController?.let { controller ->
            val currentCast = controller.sessionState.value
            val activeCastUri = (currentCast as? CastSessionState.Connected)?.mediaUri
            if (currentCast !is CastSessionState.Disconnected && activeCastUri != targetUri.toString()) {
                controller.disconnect(resumeLocal = false)
            }
        }
        return loadOrchestrator.load(source)
    }

    override fun navigate(step: PlaylistStep, triggerSource: PlaybackTriggerSource?): Boolean {
        val fromIndex = playlistStateHolder.currentIndex.value
        if (step is PlaylistStep.AtIndex && triggerSource != null) {
            sessionStateHolder.emitEvent(
                PlaybackSessionEvent.SwitchInitiated(
                    fromIndex = fromIndex,
                    toIndex = step.index,
                    source = triggerSource,
                )
            )
        }

        val target = when (step) {
            PlaylistStep.Next -> playlistStateHolder.playNext()
            PlaylistStep.Previous -> playlistStateHolder.playPrevious()
            is PlaylistStep.AtIndex -> playlistStateHolder.playAtIndex(step.index)
        } ?: return false

        load(
            PlaybackSource.UriItem(
                uri = target.contentUri,
                displayTitle = target.displayName,
                initialWidth = target.width,
                initialHeight = target.height,
            )
        )

        if (step is PlaylistStep.AtIndex && triggerSource != null) {
            sessionStateHolder.emitEvent(
                PlaybackSessionEvent.SwitchCompleted(
                    index = step.index,
                    uri = target.contentUri,
                )
            )
        }
        return true
    }

    override fun requestOneShotBackgroundPlayback() {
        oneShotBackgroundRequested.set(true)
    }

    override fun handleAppBackground(isPip: Boolean): Job? {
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

    override fun handleAppForeground() {
        oneShotBackgroundRequested.set(false)
        backgroundJob.getAndSet(null)?.cancel()
    }

    override fun handlePipDismissed() {
        if (!sessionStateHolder.sessionActive.value) {
            return
        }
        backgroundJob.getAndSet(null)?.cancel()
        trackPreferenceHolder.clear()
        skipCoordinator.reset()
        saveProgressUseCase()
        engine.render.detachSurface()
        engine.setBackgroundPlaybackAllowed(false)
        engine.pause()
    }

    override fun endSession(reason: SessionEndReason) {
        val cast = castController
        val wasCasting = if (cast != null && cast.sessionState.value !is CastSessionState.Disconnected) {
            cast.disconnect(resumeLocal = false)
            true
        } else {
            false
        }
        val result = sessionStateHolder.endSession()
        if (!result.ended) {
            if (wasCasting && reason.shouldStopService) {
                serviceLauncher.stop()
            }
            return
        }
        backgroundJob.getAndSet(null)?.cancel()
        trackPreferenceHolder.clear()
        skipCoordinator.reset()
        saveProgressUseCase()
        externalSubtitleHolder.clear()
        playlistStateHolder.clear()
        if (result.restoreHwdec != null) {
            engine.setHwdec(result.restoreHwdec)
        }
        engine.stop()
        thumbnailRepository.release()
        if (reason.shouldStopService) {
            serviceLauncher.stop()
        }
    }

    override fun setSleepTimer(minutes: Int) {
        sessionStateHolder.setSleepTimer(minutes = minutes, scope = scope) {
            engine.pause()
        }
    }

    override fun setSleepTimerEndOfEpisode() {
        sessionStateHolder.setSleepTimerEndOfEpisode()
    }

    override fun setPlaylistRepeatMode(mode: PlaylistRepeatMode) {
        localRepeatModeOverridden = true
        playlistStateHolder.setRepeatMode(mode)
        scope.launch {
            settingsRepository.setPlaylistRepeatMode(mode.name)
        }
    }

    override fun play() {
        if (castController?.isConnected == true) castController.play() else engine.play()
    }

    override fun pause() {
        if (castController?.isConnected == true) castController.pause() else engine.pause()
    }

    override fun togglePlayPause() {
        if (castController?.isConnected == true) castController.togglePlayPause() else engine.togglePlayPause()
    }

    override fun seekTo(positionMs: Long) {
        if (castController?.isConnected == true) castController.seekTo(positionMs) else engine.seekTo(positionMs)
    }

    override fun seekRelative(offsetMs: Long) {
        if (castController?.isConnected == true) castController.seekRelative(offsetMs) else engine.seekRelative(offsetMs)
    }
    override fun frameStep(forward: Boolean) = engine.frameStep(forward)
    override fun seekToChapter(index: Int) = engine.seekToChapter(index)
    override fun setSpeed(speed: Float) = engine.setSpeed(speed)

    override fun setAbLoopA(seconds: Double): Boolean {
        // mpv 只在 A < B 时才会循环。把 A 放到已有 B 之后时交换两点，而不是留下无效区间。
        // 同时强制保障 A 和 B 之间拥有最小区间（>= MIN_AB_LOOP_DURATION_SECONDS），防止微小/零区间导致解码器死循环。
        val bSeconds = engine.state.value.abLoopBSeconds
        if (bSeconds >= 0.0) {
            val (a, b) = if (seconds > bSeconds) bSeconds to seconds else seconds to bSeconds
            if (b - a < MIN_AB_LOOP_DURATION_SECONDS) {
                sessionStateHolder.emitEvent(PlaybackSessionEvent.AbLoopIntervalTooShort(MIN_AB_LOOP_DURATION_SECONDS))
                return false
            }
            engine.setAbLoopA(a)
            engine.setAbLoopB(b)
            if (engine.timePosMs.value >= (b * 1000.0).toLong() - 200L) {
                engine.seekTo((a * 1000.0).toLong())
            }
        } else {
            engine.setAbLoopA(seconds)
        }
        return true
    }

    override fun setAbLoopB(seconds: Double): Boolean {
        // B 落在 A 之前时同样交换，保证区间始终有效，且两点间隔不低于最小限度。
        val aSeconds = engine.state.value.abLoopASeconds
        if (aSeconds >= 0.0) {
            val (a, b) = if (seconds < aSeconds) seconds to aSeconds else aSeconds to seconds
            if (b - a < MIN_AB_LOOP_DURATION_SECONDS) {
                sessionStateHolder.emitEvent(PlaybackSessionEvent.AbLoopIntervalTooShort(MIN_AB_LOOP_DURATION_SECONDS))
                return false
            }
            engine.setAbLoopA(a)
            engine.setAbLoopB(b)
            if (engine.timePosMs.value >= (b * 1000.0).toLong() - 200L) {
                engine.seekTo((a * 1000.0).toLong())
            }
        } else {
            engine.setAbLoopB(seconds)
        }
        return true
    }

    override fun warmUp() {
        scope.launch { engine.preloadLibraries() }
    }

    private fun projectCastSnapshot(
        snapshot: PlaybackSnapshot,
        castState: CastSessionState,
    ): PlaybackSnapshot = when (castState) {
        is CastSessionState.Connected -> snapshot.copy(
            isPlaying = castState.transportState == CastTransportState.PLAYING,
            playbackState = mapCastTransportToPlaybackState(castState.transportState),
            durationMs = castState.durationMs.takeIf { it > 0L } ?: snapshot.durationMs,
            mediaTitle = castState.mediaTitle.ifBlank { snapshot.mediaTitle },
        )
        is CastSessionState.Connecting -> snapshot.copy(
            isPlaying = false,
            playbackState = PlaybackState.BUFFERING,
            mediaTitle = castState.mediaTitle.ifBlank { snapshot.mediaTitle },
        )
        else -> snapshot
    }

    private fun mapCastTransportToPlaybackState(transportState: CastTransportState): PlaybackState =
        when (transportState) {
            CastTransportState.TRANSITIONING,
            CastTransportState.IDLE,
            -> PlaybackState.BUFFERING
            CastTransportState.STOPPED,
            CastTransportState.NO_MEDIA,
            -> PlaybackState.ENDED
            CastTransportState.PLAYING,
            CastTransportState.PAUSED,
            -> PlaybackState.READY
        }

    override fun clearAbLoop() = engine.clearAbLoop()

    override fun setHwdec(mode: HwdecMode) {
        sessionStateHolder.onExplicitHwdecSelected(mode)
        engine.setHwdec(mode)
    }

    override fun selectTrack(type: TrackType, id: Int) {
        trackPreferenceHolder.recordSelection(
            type = type,
            id = id,
            tracks = engine.state.value.tracks,
            uriKey = engine.currentUri.value?.toString(),
        )
        engine.trackManager.selectTrack(type, id)
    }
    override fun selectSecondarySubtitle(id: Int) = engine.trackManager.selectSecondarySubtitle(id)
    override fun selectEdition(id: Int) = engine.trackManager.selectEdition(id)

    override suspend fun addExternalSubtitle(uri: Uri): Boolean {
        val expectedMedia = currentUri.value
        val persisted = externalSubtitleStore.importFromUri(uri)
        val persistedFile = persisted?.let(externalSubtitleStore::resolveFile)
        if (persisted != null && persistedFile != null && expectedMedia != null) {
            if (currentUri.value != expectedMedia) return false
            engine.trackManager.addSubtitle(
                path = persistedFile.absolutePath,
                select = true,
                title = persisted.title,
            )
            externalSubtitleHolder.addForUri(expectedMedia, persisted)
            return true
        }
        return subtitleRepository.openSubtitle(uri) { target ->
            if (currentUri.value != expectedMedia) {
                false
            } else {
                engine.trackManager.addSubtitle(target)
                true
            }
        }
    }

    override suspend fun addExternalAudioTrack(uri: Uri): Boolean {
        val expectedMedia = currentUri.value
        return subtitleRepository.openAudioTrack(uri) { target ->
            if (currentUri.value != expectedMedia) {
                false
            } else {
                engine.trackManager.addAudioTrack(target)
                true
            }
        }
    }

    override fun setShaders(paths: List<String>) = engine.shaders.setShaders(paths)
    override fun toggleShader(path: String) = engine.shaders.toggleShader(path)
    override fun clearShaders() = engine.shaders.clearShaders()
    override suspend fun listCustomShaders(): List<File> = engine.shaders.listCustomShaders()
    override suspend fun importCustomShaders(uris: List<Uri>): List<File> =
        engine.shaders.importCustomShaders(uris)
    override suspend fun deleteCustomShader(file: File): Boolean =
        engine.shaders.deleteCustomShader(file)
    override suspend fun shaderRequiresCopyBack(file: File): Boolean =
        engine.shaders.shaderRequiresCopyBack(file)

    override fun setResizeMode(mode: ResizeMode) = engine.geometry.setResizeMode(mode)
    override fun setVideoRotation(degrees: Int) = engine.geometry.setVideoRotation(degrees)
    override fun setVideoHFlip(enabled: Boolean) = engine.geometry.setVideoHFlip(enabled)

    override suspend fun queryMediaInfo(
        fallbackTitle: String,
        fallbackUri: String,
        fallbackSize: Long,
    ): MediaInfo = engine.queryMediaInfo(
        fallbackTitle = fallbackTitle,
        fallbackUri = fallbackUri,
        fallbackSize = fallbackSize,
    )

    override suspend fun captureScreenshot(
        includeSubtitles: Boolean,
    ): android.graphics.Bitmap? = engine.captureScreenshot(includeSubtitles)
}
