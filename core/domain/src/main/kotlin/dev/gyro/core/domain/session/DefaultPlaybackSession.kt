package dev.gyro.core.domain.session

import android.net.Uri
import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.MpvConfigRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.data.repository.ThumbnailRepository
import dev.gyro.core.domain.model.PlaybackFailureReason
import dev.gyro.core.domain.model.PlaybackSessionEvent
import dev.gyro.core.domain.model.PlaybackSessionInfo
import dev.gyro.core.domain.model.PlaybackSource
import dev.gyro.core.domain.model.PlaybackTriggerSource
import dev.gyro.core.domain.model.PlaylistStep
import dev.gyro.core.domain.model.SessionEndReason
import dev.gyro.core.domain.model.contentUri
import dev.gyro.core.domain.service.PlaybackServiceLauncher
import dev.gyro.core.domain.usecase.SavePlaybackProgressUseCase
import dev.gyro.core.model.GlslShader
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.MIN_AB_LOOP_DURATION_SECONDS
import dev.gyro.engine.api.PlayerEngine
import dev.gyro.engine.api.controller.AudioController
import dev.gyro.engine.api.controller.RenderController
import dev.gyro.engine.api.controller.TuningController
import dev.gyro.engine.api.controller.VideoController
import dev.gyro.engine.api.media.MediaItem
import dev.gyro.engine.model.PlaybackDiagnostics
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.SessionPhase
import dev.gyro.engine.model.TrackType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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
    )

    private val backgroundJob = AtomicReference<Job?>(null)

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
        scope.launch {
            var previousDefaultHwdec: String? = null
            combine(
                settingsRepository.settings,
                mpvConfigRepository.parsedOptions,
            ) { settings, options ->
                settings to options
            }.collect { (settings, options) ->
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
                    setEngineHwdec = engine::setHwdec,
                    reloadUri = ::reloadUriForRecovery,
                    reloadRawTarget = ::reloadRawTargetForRecovery,
                )
            }
        }

        scope.launch {
            engine.state.collect { snapshot ->
                sessionStateHolder.onEngineSnapshot(snapshot, engine::setHwdec)
            }
        }

        // Auto-advance when video ends, or clear sleep timer when queue finishes.
        scope.launch {
            var advanceJob: Job? = null
            engine.playbackState.collect { state ->
                if (!sessionStateHolder.sessionActive.value) return@collect
                if (state == PlaybackState.ENDED) {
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
                            load(
                                PlaybackSource.UriItem(
                                    uri = next.contentUri,
                                    displayTitle = next.displayName,
                                    initialWidth = next.width,
                                    initialHeight = next.height,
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

    override val state: StateFlow<PlaybackSnapshot> get() = engine.state
    override val diagnostics: StateFlow<PlaybackDiagnostics> get() = engine.diagnostics
    override val isPlaying: StateFlow<Boolean> get() = engine.isPlaying
    override val playbackState: StateFlow<PlaybackState> get() = engine.playbackState
    override val currentUri: StateFlow<Uri?> get() = engine.currentUri
    override val timePosMs: StateFlow<Long> get() = engine.timePosMs
    override val bufferedPosMs: StateFlow<Long> get() = engine.bufferedPosMs
    override val playlist: Playlist get() = playlistStateHolder
    override val render: RenderController get() = engine.render
    override val video: VideoController get() = engine.video
    override val audio: AudioController get() = engine.audio
    override val tuning: TuningController get() = engine.tuning
    override val failureReason: StateFlow<PlaybackFailureReason?> get() = sessionStateHolder.failureReason
    override val events: SharedFlow<PlaybackSessionEvent> get() = sessionStateHolder.events
    override val sleepTimerSecondsRemaining: StateFlow<Long> get() = sessionStateHolder.sleepTimerSecondsRemaining

    override fun load(source: PlaybackSource): Job? {
        val targetUri = when (source) {
            is PlaybackSource.FromPlaylist -> source.targetItem.contentUri
            is PlaybackSource.Single -> source.uri
            is PlaybackSource.UriItem -> source.uri
        }

        val skipIfAlreadyActive = when (source) {
            is PlaybackSource.FromPlaylist -> false
            is PlaybackSource.Single -> source.skipIfAlreadyActive
            is PlaybackSource.UriItem -> source.skipIfAlreadyActive
        }

        val currentEngineUri = engine.currentUri.value
        val state = engine.playbackState.value
        val alreadyActive = sessionStateHolder.isSessionHandlingUri(
            uri = targetUri,
            currentEngineUri = currentEngineUri,
            playbackState = state,
        )

        if (skipIfAlreadyActive && alreadyActive) {
            if (source is PlaybackSource.Single) {
                val existingItems = playlistStateHolder.items.value
                val inPlaylist = existingItems.any { it.uriString == targetUri.toString() }
                if (!inPlaylist) {
                    val title = source.displayTitle?.takeIf { it.isNotBlank() }
                        ?: engine.state.value.mediaTitle.ifBlank { targetUri.lastPathSegment ?: "Video" }
                    playlistStateHolder.setSingle(targetUri, title)
                }
            }
            sessionStateHolder.setSessionActive(true)
            serviceLauncher.start()
            return null
        }

        if (currentEngineUri != null && currentEngineUri != targetUri) {
            saveProgressUseCase()
        }

        val preserveHwdecOverride = (source as? PlaybackSource.UriItem)?.preserveHwdecOverride == true
        val startPosOverrideMs = when (source) {
            is PlaybackSource.FromPlaylist -> source.startPositionOverrideMs
            is PlaybackSource.Single -> source.startPositionOverrideMs
            is PlaybackSource.UriItem -> source.startPositionOverrideMs
        }
        val httpHeaders = when (source) {
            is PlaybackSource.FromPlaylist -> source.httpHeaders
            is PlaybackSource.Single -> source.httpHeaders
            is PlaybackSource.UriItem -> source.httpHeaders
        }
        if (httpHeaders.isNotEmpty()) {
            sessionStateHolder.rememberSessionHeaders(targetUri.toString(), httpHeaders)
        }
        val externalSubtitles = when (source) {
            is PlaybackSource.FromPlaylist -> source.externalSubtitles
            is PlaybackSource.Single -> source.externalSubtitles
            is PlaybackSource.UriItem -> emptyList()
        }
        if (!preserveHwdecOverride) {
            engine.geometry.resetZoomAndPan()
        }

        val knownTitle: String?
        val resolvedWidth: Int
        val resolvedHeight: Int
        when (source) {
            is PlaybackSource.FromPlaylist -> {
                val startIdx = source.playlist
                    .indexOfFirst { it.id == source.targetItem.id || it.uriString == source.targetItem.uriString }
                    .coerceAtLeast(0)
                playlistStateHolder.setPlaylist(source.playlist, startIdx)
                knownTitle = source.targetItem.displayName.takeIf { it.isNotBlank() }
                resolvedWidth = source.targetItem.width
                resolvedHeight = source.targetItem.height
            }
            is PlaybackSource.Single -> {
                knownTitle = source.displayTitle?.takeIf { it.isNotBlank() }
                playlistStateHolder.setSingle(targetUri, knownTitle ?: "")
                resolvedWidth = 0
                resolvedHeight = 0
            }
            is PlaybackSource.UriItem -> {
                val matched = playlistStateHolder.items.value.firstOrNull { it.uriString == targetUri.toString() }
                knownTitle = source.displayTitle?.takeIf { it.isNotBlank() }
                    ?: matched?.displayName?.takeIf { it.isNotBlank() }
                resolvedWidth = if (source.initialWidth > 0) source.initialWidth else (matched?.width ?: 0)
                resolvedHeight = if (source.initialHeight > 0) source.initialHeight else (matched?.height ?: 0)
            }
        }

        val job = sessionStateHolder.launchLoad(
            uri = targetUri,
            scope = scope,
        ) { isCurrentLoad ->
            val settings = settingsRepository.settings.first()
            currentCoroutineContext().ensureActive()
            if (!isCurrentLoad()) return@launchLoad

            sessionStateHolder.prepareNewLoad(
                preserveHwdecOverride = preserveHwdecOverride,
                defaultHwdecMode = settings.defaultHwdecMode,
                setEngineHwdec = engine::setHwdec,
            )

            val resolvedTitle = knownTitle ?: mediaRepository.getDisplayName(targetUri)
            currentCoroutineContext().ensureActive()
            if (!isCurrentLoad()) return@launchLoad

            val progress = if (startPosOverrideMs != null) {
                null
            } else {
                historyRepository.getProgress(targetUri)
            }
            val startPos = startPosOverrideMs?.coerceAtLeast(0L)
                ?: if (settings.autoResume && progress != null && !progress.isCompleted && progress.positionMs >= 2000L) {
                    progress.positionMs
                } else {
                    0L
                }
            val initialDuration = progress?.durationMs
                ?: if (startPosOverrideMs != null) engine.state.value.durationMs else 0L
            val effectiveWidth = if (resolvedWidth > 0) resolvedWidth else (progress?.videoWidth ?: 0)
            val effectiveHeight = if (resolvedHeight > 0) resolvedHeight else (progress?.videoHeight ?: 0)
            val effectiveHeaders = when {
                httpHeaders.isNotEmpty() -> httpHeaders
                (source as? PlaybackSource.Single)?.httpHeadersExplicit == true -> emptyMap()
                else -> progress?.httpHeaders.orEmpty()
                    .ifEmpty { sessionStateHolder.getSessionHeaders(targetUri.toString()) }
            }
            if (effectiveHeaders.isNotEmpty()) {
                sessionStateHolder.rememberSessionHeaders(targetUri.toString(), effectiveHeaders)
            }
            currentCoroutineContext().ensureActive()
            if (!isCurrentLoad()) return@launchLoad

            if (source is PlaybackSource.Single && knownTitle == null) {
                playlistStateHolder.setSingle(targetUri, resolvedTitle ?: targetUri.lastPathSegment ?: "Video")
            }
            engine.load(
                uri = targetUri,
                startPositionMs = startPos,
                displayTitle = resolvedTitle,
                initialDurationMs = initialDuration,
                initialWidth = effectiveWidth,
                initialHeight = effectiveHeight,
                httpHeaders = effectiveHeaders,
            )

            progress?.perFileState?.takeIf { !it.isDefault }?.let { savedState ->
                if (isCurrentLoad() && awaitLoadSettled(targetUri, isCurrentLoad)) {
                    engine.tuning.setSubtitleDelay(savedState.subtitleDelaySec)
                    engine.tuning.setAudioDelay(savedState.audioDelaySec)
                    if (savedState.speed != 1.0f) engine.setSpeed(savedState.speed)
                    if (savedState.abLoopASeconds >= 0.0) engine.setAbLoopA(savedState.abLoopASeconds)
                    if (savedState.abLoopBSeconds >= 0.0) engine.setAbLoopB(savedState.abLoopBSeconds)
                }
            }

            if ((settings.subAutoLoad || externalSubtitles.isNotEmpty()) && isCurrentLoad()) {
                if (awaitLoadSettled(targetUri, isCurrentLoad)) {
                    suspend fun mountSubtitle(subUri: Uri, select: Boolean, title: String?) {
                        currentCoroutineContext().ensureActive()
                        if (!isCurrentLoad()) return
                        subtitleRepository.openSubtitle(subUri) { subTarget ->
                            if (!isCurrentLoad() || engine.currentUri.value != targetUri) {
                                false
                            } else {
                                engine.trackManager.addSubtitle(
                                    path = subTarget,
                                    select = select,
                                    title = title,
                                )
                                true
                            }
                        }
                    }

                    if (settings.subAutoLoad) {
                        val subUris = subtitleRepository.findCompanionSubtitles(targetUri, resolvedTitle)
                        for (subUri in subUris) {
                            if (!isCurrentLoad()) break
                            mountSubtitle(subUri, select = true, title = null)
                        }
                    }
                    val orderedSubs = externalSubtitles.filter { !it.select } + externalSubtitles.filter { it.select }
                    for (sub in orderedSubs) {
                        if (!isCurrentLoad()) break
                        mountSubtitle(sub.uri, select = sub.select, title = sub.title)
                    }
                }
            }
        }
        serviceLauncher.start()
        return job
    }

    private suspend fun awaitLoadSettled(targetUri: Uri, isCurrentLoad: () -> Boolean): Boolean {
        val loadedSnapshot = engine.state.first {
            !isCurrentLoad() ||
                (it.currentUri == targetUri &&
                    (it.session is SessionPhase.Loaded || it.session is SessionPhase.Failed))
        }
        currentCoroutineContext().ensureActive()
        return isCurrentLoad() && loadedSnapshot.session is SessionPhase.Loaded
    }

    private fun reloadUriForRecovery(
        uri: Uri,
        resumePosMs: Long,
        title: String?,
        width: Int,
        height: Int,
    ) {
        load(
            PlaybackSource.UriItem(
                uri = uri,
                displayTitle = title,
                initialWidth = width,
                initialHeight = height,
                skipIfAlreadyActive = false,
                startPositionOverrideMs = resumePosMs,
                preserveHwdecOverride = true,
            )
        )
    }

    private fun reloadRawTargetForRecovery(rawItem: MediaItem) {
        val reloadTarget = rawItem.uri ?: Uri.parse(rawItem.target)
        sessionStateHolder.launchLoad(uri = reloadTarget, scope = scope) { isCurrent ->
            if (!isCurrent()) return@launchLoad
            engine.load(rawItem)
        }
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

    override fun handleAppBackground(isPip: Boolean): Job? {
        if (isPip || !sessionStateHolder.sessionActive.value) {
            return null
        }
        saveProgressUseCase()
        engine.render.detachSurface()
        backgroundJob.getAndSet(null)?.cancel()
        val capturedGen = sessionStateHolder.currentLoadGeneration()
        val job = scope.launch {
            val backgroundAudioEnabled = settingsRepository.settings.first().backgroundAudio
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
        backgroundJob.getAndSet(null)?.cancel()
    }

    override fun handlePipDismissed() {
        if (!sessionStateHolder.sessionActive.value) {
            return
        }
        backgroundJob.getAndSet(null)?.cancel()
        saveProgressUseCase()
        engine.render.detachSurface()
        engine.setBackgroundPlaybackAllowed(false)
        engine.pause()
    }

    override fun endSession(reason: SessionEndReason) {
        val result = sessionStateHolder.endSession()
        if (!result.ended) {
            return
        }
        backgroundJob.getAndSet(null)?.cancel()
        saveProgressUseCase()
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

    override fun setPlaylistRepeatMode(mode: PlaylistRepeatMode) {
        playlistStateHolder.setRepeatMode(mode)
    }

    override fun play() = engine.play()
    override fun pause() = engine.pause()
    override fun togglePlayPause() = engine.togglePlayPause()
    override fun seekTo(positionMs: Long) = engine.seekTo(positionMs)
    override fun seekRelative(offsetMs: Long) = engine.seekRelative(offsetMs)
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

    override fun clearAbLoop() = engine.clearAbLoop()

    override fun setHwdec(mode: HwdecMode) {
        sessionStateHolder.onExplicitHwdecSelected(mode)
        engine.setHwdec(mode)
    }

    override fun selectTrack(type: TrackType, id: Int) = engine.trackManager.selectTrack(type, id)
    override fun selectSecondarySubtitle(id: Int) = engine.trackManager.selectSecondarySubtitle(id)

    override suspend fun addExternalSubtitle(uri: Uri): Boolean {
        val expectedMedia = currentUri.value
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

    override fun setShader(shader: GlslShader, customPath: String?, customName: String?) =
        engine.shaders.setShader(shader, customPath, customName)

    override fun clearShader() = engine.shaders.clearShader()
    override suspend fun listCustomShaders(): List<File> = engine.shaders.listCustomShaders()
    override suspend fun importAndSetCustomShader(uri: Uri): Result<String> =
        engine.shaders.importAndSetCustomShader(uri)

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
}
