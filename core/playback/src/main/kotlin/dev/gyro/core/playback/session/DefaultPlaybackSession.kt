package dev.gyro.core.playback.session

import android.net.Uri
import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.ExternalSubtitleStore
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.MpvConfigRepository
import dev.gyro.core.data.repository.NoOpExternalSubtitleStore
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SkipProfileRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.data.repository.ThumbnailRepository
import dev.gyro.core.playback.cast.CastController
import dev.gyro.core.playback.cast.DefaultCastController
import dev.gyro.core.playback.model.PlaybackFailureReason
import dev.gyro.core.playback.model.PlaybackSessionEvent
import dev.gyro.core.playback.model.PlaybackSessionInfo
import dev.gyro.core.playback.model.PlaybackSource
import dev.gyro.core.playback.model.PlaybackTriggerSource
import dev.gyro.core.playback.model.PlaylistStep
import dev.gyro.core.playback.model.SessionEndReason
import dev.gyro.core.domain.model.contentUri
import dev.gyro.core.playback.service.PlaybackServiceLauncher
import dev.gyro.core.domain.usecase.BrowseRemoteDirectoryUseCase
import dev.gyro.core.playback.usecase.SavePlaybackProgressUseCase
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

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
    private val downloadRepository: DownloadRepository? = null,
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
        downloadRepository: DownloadRepository,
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
        downloadRepository = downloadRepository,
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

    private val trackPreferenceHolder = SessionTrackPreferenceHolder()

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
        downloadRepository = downloadRepository,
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

    private val castBridge = SessionCastBridge(
        castController = castController,
        engine = engine,
        sessionStateHolder = sessionStateHolder,
        scope = scope,
    )

    private val lifecycleCoordinator = SessionLifecycleCoordinator(
        engine = engine,
        settingsRepository = settingsRepository,
        mpvConfigRepository = mpvConfigRepository,
        serviceLauncher = serviceLauncher,
        saveProgressUseCase = saveProgressUseCase,
        sessionStateHolder = sessionStateHolder,
        playlistStateHolder = playlistStateHolder,
        loadOrchestrator = loadOrchestrator,
        scope = scope,
    )

    private val downloadCoordinator = downloadRepository?.let { repository ->
        SessionDownloadCoordinator(
            sessionActive = sessionStateHolder.sessionActive,
            currentUri = engine.currentUri,
            downloadRepository = repository,
            scope = scope,
        )
    }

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
        castBridge.attachLocalHost()
        lifecycleCoordinator.start(::load)
        downloadCoordinator?.start()
    }

    override val state: StateFlow<PlaybackSnapshot> get() = castBridge.state
    override val diagnostics: StateFlow<PlaybackDiagnostics> get() = engine.diagnostics
    override val renderBackendState: StateFlow<RenderBackendState> get() = engine.renderBackendState
    override val isPlaying: StateFlow<Boolean> get() = castBridge.isPlaying
    override val playbackState: StateFlow<PlaybackState> get() = castBridge.playbackState
    override val currentUri: StateFlow<Uri?> get() = engine.currentUri
    override val resolvedMediaUri: StateFlow<Uri?> get() = sessionStateHolder.resolvedMediaUri
    override val timePosMs: StateFlow<Long> get() = castBridge.timePosMs
    override val bufferedPosMs: StateFlow<Long> get() = engine.bufferedPosMs
    override fun readCurrentPositionMs(): Long = castBridge.readCurrentPositionMs()
    override val playlist: Playlist get() = playlistStateHolder
    override val queue: QueueController get() = playlistStateHolder
    override val skip: SessionSkipController get() = skipCoordinator
    override val cast: CastController get() = castBridge.controller
    override val render: RenderController get() = engine.render
    override val video: VideoController get() = engine.video
    override val audio: AudioController get() = engine.audio
    override val tuning: TuningController get() = engine.tuning
    override val failureReason: StateFlow<PlaybackFailureReason?> get() = sessionStateHolder.failureReason
    override val isRetrying: StateFlow<Boolean> get() = sessionStateHolder.isRetrying
    override val events: SharedFlow<PlaybackSessionEvent> get() = sessionStateHolder.events
    override val sleepTimerSecondsRemaining: StateFlow<Long> get() = sessionStateHolder.sleepTimerSecondsRemaining
    override val sleepTimerMode: StateFlow<SleepTimerMode> get() = sessionStateHolder.sleepTimerMode

    override fun load(source: PlaybackSource): Job? {
        val targetUri = when (source) {
            is PlaybackSource.FromPlaylist -> source.targetItem.contentUri
            is PlaybackSource.Single -> source.uri
            is PlaybackSource.UriItem -> source.uri
        }
        castBridge.disconnectIfUriChanged(targetUri)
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

    override fun requestOneShotBackgroundPlayback() =
        lifecycleCoordinator.requestOneShotBackgroundPlayback()

    override fun handleAppBackground(isPip: Boolean): Job? =
        lifecycleCoordinator.handleAppBackground(isPip)

    override fun handleAppForeground() =
        lifecycleCoordinator.handleAppForeground()

    override fun handlePipDismissed() {
        lifecycleCoordinator.handlePipDismissed {
            trackPreferenceHolder.clear()
            skipCoordinator.reset()
        }
    }

    override fun endSession(reason: SessionEndReason) {
        val wasCasting = castBridge.disconnectOnSessionEnd()
        val result = sessionStateHolder.endSession()
        if (!result.ended) {
            if (wasCasting && reason.shouldStopService) {
                serviceLauncher.stop()
            }
            return
        }
        lifecycleCoordinator.cancelBackgroundTransition()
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
        lifecycleCoordinator.markRepeatModeOverridden()
        playlistStateHolder.setRepeatMode(mode)
        scope.launch {
            settingsRepository.setPlaylistRepeatMode(mode.name)
        }
    }

    override fun play() {
        if (castBridge.isConnected) castBridge.controller.play() else engine.play()
    }

    override fun pause() {
        if (castBridge.isConnected) castBridge.controller.pause() else engine.pause()
    }

    override fun togglePlayPause() {
        if (castBridge.isConnected) castBridge.controller.togglePlayPause() else engine.togglePlayPause()
    }

    override fun seekTo(positionMs: Long) {
        if (castBridge.isConnected) castBridge.controller.seekTo(positionMs) else engine.seekTo(positionMs)
    }

    override fun seekRelative(offsetMs: Long) {
        if (castBridge.isConnected) castBridge.controller.seekRelative(offsetMs) else engine.seekRelative(offsetMs)
    }
    override fun frameStep(forward: Boolean) = engine.frameStep(forward)
    override fun seekToChapter(index: Int) = engine.seekToChapter(index)
    override fun setSpeed(speed: Float) = engine.setSpeed(speed)

    override fun setAbLoopA(seconds: Double): Boolean =
        applyAbLoopBound(seconds = seconds, isSettingA = true)

    override fun setAbLoopB(seconds: Double): Boolean =
        applyAbLoopBound(seconds = seconds, isSettingA = false)

    override fun warmUp() {
        scope.launch { engine.preloadLibraries() }
    }

    private fun applyAbLoopBound(seconds: Double, isSettingA: Boolean): Boolean {
        val snapshot = engine.state.value
        val otherSeconds = if (isSettingA) snapshot.abLoopBSeconds else snapshot.abLoopASeconds
        if (otherSeconds < 0.0) {
            if (isSettingA) engine.setAbLoopA(seconds) else engine.setAbLoopB(seconds)
            return true
        }
        // mpv only loops when A < B; when falling outside the other end, swap and enforce a minimum valid range.
        val a = minOf(seconds, otherSeconds)
        val b = maxOf(seconds, otherSeconds)
        if (b - a < MIN_AB_LOOP_DURATION_SECONDS) {
            sessionStateHolder.emitEvent(
                PlaybackSessionEvent.AbLoopIntervalTooShort(MIN_AB_LOOP_DURATION_SECONDS)
            )
            return false
        }
        engine.setAbLoopA(a)
        engine.setAbLoopB(b)
        if (engine.readCurrentPositionMs() >= (b * 1000.0).toLong() - 200L) {
            engine.seekTo((a * 1000.0).toLong())
        }
        return true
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
    override fun extractSubtitleTrackToSrt(uri: Uri, subtitleOrdinal: Int, outSrtPath: String): Int =
        engine.extractSubtitleTrackToSrt(uri, subtitleOrdinal, outSrtPath)
    override fun selectEdition(id: Int) = engine.trackManager.selectEdition(id)
    override val activeHttpHeaderFields: String? get() = engine.activeHttpHeaderFields
    override fun clearMissingSubtitleFonts() = engine.trackManager.clearMissingSubtitleFonts()
    override fun refreshSubtitleFonts() = engine.refreshSubtitleFonts()

    override suspend fun addExternalSubtitle(uri: Uri, displayTitle: String?): Boolean {
        val expectedMedia = currentUri.value
        val persisted = externalSubtitleStore.importFromUri(uri, displayTitle = displayTitle)
        val persistedFile = persisted?.let(externalSubtitleStore::resolveFile)
        if (persisted != null && persistedFile != null && expectedMedia != null) {
            if (currentUri.value != expectedMedia) return false
            val existing = state.value.tracks.firstOrNull { track ->
                track.type == dev.gyro.engine.model.TrackType.SUBTITLE &&
                    track.isExternal &&
                    track.externalFilename == persistedFile.absolutePath
            }
            if (existing != null) {
                engine.trackManager.selectTrack(dev.gyro.engine.model.TrackType.SUBTITLE, existing.id)
            } else {
                engine.trackManager.addSubtitle(
                    path = persistedFile.absolutePath,
                    select = true,
                    title = persisted.title,
                )
            }
            externalSubtitleHolder.addForUri(expectedMedia, persisted)
            return true
        }
        if (externalSubtitleStore !== NoOpExternalSubtitleStore) return false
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
