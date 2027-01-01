package dev.gyro.feature.player

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.DanmakuRepository
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.DefaultEngineCoreInfoProvider
import dev.gyro.core.data.repository.EngineCoreInfoProvider
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.OnlineSubtitleRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.ScreenshotRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleFolderCoverage
import dev.gyro.core.data.repository.SubtitleFontRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.data.repository.ThumbnailRepository
import dev.gyro.core.aisubtitle.AiSubtitleSessionController
import dev.gyro.core.playback.model.PlaybackFailureReason
import dev.gyro.core.playback.model.PlaybackSessionEvent
import dev.gyro.core.playback.model.PlaybackSource
import dev.gyro.core.playback.model.PlaybackTriggerSource
import dev.gyro.core.playback.model.PlaylistStep
import dev.gyro.core.playback.model.SessionEndReason
import dev.gyro.core.domain.model.contentUri
import dev.gyro.core.playback.session.PlaybackSession
import dev.gyro.core.playback.session.PlaylistRepeatMode
import dev.gyro.core.model.CastDevice
import dev.gyro.core.model.CastSessionState
import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.DanmakuDisplaySettings
import dev.gyro.core.model.DanmakuEpisodeCandidate
import dev.gyro.core.model.AiSubtitleSessionState
import dev.gyro.core.model.AppEdition
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.HlsResolvedVariant
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.PlaybackOrientation
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.PlayerGestureConfig
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.model.SkipProfile
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipSegmentKind
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.SubtitleFontImportResult
import dev.gyro.core.model.SubtitleStylePreset
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.engine.api.controller.RenderController
import dev.gyro.engine.model.PlaybackDiagnostics
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.RenderBackendState
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.TrackType
import dev.gyro.feature.player.component.sheet.OnlineSubtitleUiState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

/**
 * Tracks a user's manual portrait/landscape toggle across navigation re-entry (e.g. Settings).
 * Cleared automatically when the orientation policy changes or, under `BY_VIDEO`, when switching
 * to a different video URI.
 */
data class ManualOrientationOverride(
    val uri: String,
    val policy: PlaybackOrientation,
    val requestedOrientation: Int,
) {
    fun appliesTo(activeUri: String, policy: PlaybackOrientation): Boolean {
        if (this.policy != policy) return false
        return policy != PlaybackOrientation.BY_VIDEO || this.uri == activeUri
    }
}

/** Independent UI state for the render backend, not merged with playback error state. */
sealed interface RenderBackendNotice {
    data object None : RenderBackendNotice

        /**
     * Backend creation failure: both gpu and gpu-next failures must surface, otherwise it is a black screen with no hint.
     *
     * [canSwitchToGpu] is true only for an explicit gpu-next failure; a gpu tier failure has nothing to switch to,
     * so offering 'switch to gpu' would be a no-op.
     */
    data class Failed(
        val errorCode: Int,
        val canSwitchToGpu: Boolean,
    ) : RenderBackendNotice
}

/** Pure mapping from backend snapshot to display state. */
internal fun renderBackendNoticeOf(state: RenderBackendState): RenderBackendNotice {
    val failure = state.failure ?: return RenderBackendNotice.None
    return RenderBackendNotice.Failed(
        errorCode = failure.errorCode,
        canSwitchToGpu = failure.attempted == RenderBackendMode.GPU_NEXT,
    )
}

private data class PlaybackSessionExtras(
    val failureReason: PlaybackFailureReason?,
    val isRetrying: Boolean,
    val skipProfile: SkipProfile?,
    val suppressedAutoSkipKinds: Set<SkipSegmentKind>,
)

private data class PlaybackEnvironmentExtras(
    val mpvConfOverriddenKeys: Set<String>,
    val renderBackendState: RenderBackendState,
    val castSessionState: CastSessionState,
    val castDevices: List<CastDevice>,
    val isCastScanning: Boolean,
)

private data class PlaybackQueueExtras(
    val items: List<VideoMediaItem>,
    val currentIndex: Int,
    val repeatMode: PlaylistRepeatMode,
)

/**
 * UI state container and user event adapter for the Player screen.
 * Consumes [PlaybackSession] and grouped UI delegates without holding direct references to the
 * underlying engine or owning low-level playback lifecycle state machines.
 */
@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val session: PlaybackSession,
    private val settingsDelegate: PlayerSettingsDelegate,
    private val libraryDelegate: PlayerLibraryDelegate,
    private val captureDelegate: PlayerCaptureDelegate,
    private val playbackHistoryRepository: PlaybackHistoryRepository? = null,
    private val aiSubtitleController: AiSubtitleSessionController? = null,
    private val downloadRepository: DownloadRepository? = null,
    private val appEdition: AppEdition = AppEdition(),
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher? = null,
) : ViewModel() {

    internal constructor(
        session: PlaybackSession,
        settingsRepository: SettingsRepository,
        thumbnailRepository: ThumbnailRepository,
        screenshotRepository: ScreenshotRepository,
        subtitleRepository: SubtitleRepository,
        onlineSubtitleRepository: OnlineSubtitleRepository,
        customFolderRepository: CustomFolderRepository,
        subtitleFontRepository: SubtitleFontRepository,
        favoritesRepository: FavoritesRepository,
        engineCoreInfoProvider: EngineCoreInfoProvider = DefaultEngineCoreInfoProvider,
        playbackHistoryRepository: PlaybackHistoryRepository? = null,
        danmakuRepository: DanmakuRepository? = null,
        downloadRepository: DownloadRepository? = null,
        aiSubtitleController: AiSubtitleSessionController? = null,
    ) : this(
        session = session,
        settingsDelegate = PlayerSettingsDelegate(settingsRepository, engineCoreInfoProvider),
        libraryDelegate = PlayerLibraryDelegate(
            subtitleFontRepository = subtitleFontRepository,
            favoritesRepository = favoritesRepository,
            customFolderRepository = customFolderRepository,
            subtitleRepository = subtitleRepository,
            onlineSubtitleRepository = onlineSubtitleRepository,
            danmakuRepository = danmakuRepository,
        ),
        captureDelegate = PlayerCaptureDelegate(thumbnailRepository, screenshotRepository),
        playbackHistoryRepository = playbackHistoryRepository,
        downloadRepository = downloadRepository,
        aiSubtitleController = aiSubtitleController,
    )

    val bundledMpvVersion: String = settingsDelegate.bundledMpvVersion

    private val _manualOrientationOverride = MutableStateFlow<ManualOrientationOverride?>(null)
    val manualOrientationOverride: StateFlow<ManualOrientationOverride?> =
        _manualOrientationOverride.asStateFlow()

    fun setManualOrientationOverride(
        uri: String,
        policy: PlaybackOrientation,
        requestedOrientation: Int,
    ) {
        _manualOrientationOverride.value = ManualOrientationOverride(
            uri = uri,
            policy = policy,
            requestedOrientation = requestedOrientation,
        )
    }

    fun startCastDiscovery() = session.cast.startDiscovery()
    fun stopCastDiscovery() = session.cast.stopDiscovery()
    fun castToDevice(device: CastDevice) = session.cast.castCurrentMedia(device)
    fun setCastVolume(volume: Int) = session.cast.setVolume(volume)
    fun toggleCastMute() = session.cast.toggleMute()
    fun disconnectCast(resumeLocal: Boolean = false) = session.cast.disconnect(resumeLocal)

        /**
     * Session fields in [PlayerPlaybackUiState] that do not come from [PlaybackSnapshot].
     *
     * Must be declared before [playbackUiState]: property initialization runs in textual order.
     */
    private val playbackExtras: Flow<PlayerPlaybackExtras> = combine(
        combine(
            session.failureReason,
            session.isRetrying,
            session.skip.currentProfile,
            session.skip.suppressedAutoSkipKinds,
        ) { failureReason, isRetrying, skipProfile, suppressedAutoSkipKinds ->
            PlaybackSessionExtras(
                failureReason = failureReason,
                isRetrying = isRetrying,
                skipProfile = skipProfile,
                suppressedAutoSkipKinds = suppressedAutoSkipKinds,
            )
        },
        combine(
            session.tuning.mpvConfOverriddenKeys,
            session.renderBackendState,
            session.cast.sessionState,
            session.cast.devices,
            session.cast.isScanning,
        ) { keys, renderBackendState, castSessionState, castDevices, isCastScanning ->
            PlaybackEnvironmentExtras(
                mpvConfOverriddenKeys = keys,
                renderBackendState = renderBackendState,
                castSessionState = castSessionState,
                castDevices = castDevices,
                isCastScanning = isCastScanning,
            )
        },
        combine(
            session.playlist.items,
            session.playlist.currentIndex,
            session.playlist.repeatMode,
        ) { items, currentIndex, repeatMode ->
            PlaybackQueueExtras(
                items = items,
                currentIndex = currentIndex,
                repeatMode = repeatMode,
            )
        },
    ) { sessionExtras, environment, queue ->
        PlayerPlaybackExtras(
            failureReason = sessionExtras.failureReason,
            isRetrying = sessionExtras.isRetrying,
            skipProfile = sessionExtras.skipProfile,
            suppressedAutoSkipKinds = sessionExtras.suppressedAutoSkipKinds,
            mpvConfOverriddenKeys = environment.mpvConfOverriddenKeys,
            renderBackendState = environment.renderBackendState,
            castSessionState = environment.castSessionState,
            castDevices = environment.castDevices,
            isCastScanning = environment.isCastScanning,
            playlistItems = queue.items,
            playlistIndex = queue.currentIndex,
            playlistRepeatMode = queue.repeatMode,
        )
    }

        /**
     * Main screen playback state projection: folds `PlaybackSnapshot` and the session's independent slow flows into one StateFlow.
     *
     * The session is still the source of truth; this only trims and merges fields, so the UI no longer reads session internals.
     * High-frequency timeline is [timeline]; diagnostics stays separate ([diagnostics]).
     */
    val playbackUiState: StateFlow<PlayerPlaybackUiState> =
        combine(session.state, playbackExtras) { snapshot, extras ->
            snapshot.toPlayerPlaybackUiState(extras)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            PlayerPlaybackUiState(),
        )

    /** High-frequency progress clock projection (timePosMs / bufferedPosMs). */
    val timeline: StateFlow<PlayerTimelineUiState> =
        combine(session.timePosMs, session.bufferedPosMs) { timePosMs, bufferedPosMs ->
            PlayerTimelineUiState(timePosMs = timePosMs, bufferedPosMs = bufferedPosMs)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            PlayerTimelineUiState(),
        )

    /** Hot position & buffer clocks (no `WhileSubscribed` lag, zero stale frame on controls show). */
    val timePosMs: StateFlow<Long> get() = session.timePosMs
    val bufferedPosMs: StateFlow<Long> get() = session.bufferedPosMs
    fun currentTimePosMs(): Long = session.timePosMs.value

    /** Sleep timer projection: the countdown changes every second and is separate from the main projection, collected only by timer-related UI. */
    val sleepTimerUiState: StateFlow<PlayerSleepTimerUiState> =
        combine(session.sleepTimerMode, session.sleepTimerSecondsRemaining) { mode, seconds ->
            PlayerSleepTimerUiState(mode = mode, secondsRemaining = seconds)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            PlayerSleepTimerUiState(),
        )

        /**
     * Current sleep timer value. The custom timer wheel reads its initial minutes only on first composition and cannot rely
     * on the first frame after [sleepTimerUiState] subscribes, so the authoritative value is read from the session directly.
     */
    fun currentSleepTimerState(): PlayerSleepTimerUiState = PlayerSleepTimerUiState(
        mode = session.sleepTimerMode.value,
        secondsRemaining = session.sleepTimerSecondsRemaining.value,
    )

    /** Diagnostic telemetry: high-frequency and deliberately separate from the playback snapshot, passed through as-is. */
    val diagnostics: StateFlow<PlaybackDiagnostics> get() = session.diagnostics

    val renderController: RenderController get() = session.render

    val events: SharedFlow<PlaybackSessionEvent> get() = session.events

    private val downloadCoordinator = PlayerDownloadCoordinator(
        downloadRepository = downloadRepository,
        scope = viewModelScope,
        playlistItemsProvider = { session.playlist.items.value },
    )
    val downloadEvents: Flow<PlayerDownloadEvent> get() = downloadCoordinator.downloadEvents
    val hlsDownloadPicker: StateFlow<PlayerHlsDownloadPicker?> get() = downloadCoordinator.hlsDownloadPicker

    val settings: StateFlow<UserSettings> = settingsDelegate.settingsFlow(viewModelScope)
    val gestureConfig: StateFlow<PlayerGestureConfig> = settingsDelegate.gestureConfigFlow(settings, viewModelScope)

    val playlistProgress: StateFlow<Map<String, PlaybackProgress>> =
        (playbackHistoryRepository?.recentHistory ?: flowOf(emptyList()))
            .map { list -> list.associateBy { it.uriString } }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyMap(),
            )

    val subtitleFonts: StateFlow<List<SubtitleFont>> = libraryDelegate.subtitleFontsFlow(viewModelScope)
    val favoriteFolders: StateFlow<List<FavoriteNode>> = libraryDelegate.favoriteFoldersFlow(viewModelScope)
    val subtitleFolderCoverage: StateFlow<SubtitleFolderCoverage> =
        libraryDelegate.subtitleFolderCoverageFlow(session.currentUri, viewModelScope)

    private val _mediaInfo = MutableStateFlow<MediaInfo?>(null)
    val mediaInfo: StateFlow<MediaInfo?> = _mediaInfo.asStateFlow()

    private val _customShaders = MutableStateFlow<List<File>>(emptyList())
    val customShaders: StateFlow<List<File>> = _customShaders.asStateFlow()

    private val onlineSubtitleCoordinator = OnlineSubtitleCoordinator(
        repository = libraryDelegate.onlineSubtitleRepository,
        scope = viewModelScope,
        activeUriProvider = { session.currentUri.value },
        effectiveTitleProvider = {
            _mediaInfo.value?.title?.takeIf { it.isNotBlank() }
                ?: session.state.value.mediaTitle.takeIf { it.isNotBlank() }
                ?: session.currentUri.value?.lastPathSegment
        },
        durationMsProvider = { session.state.value.durationMs },
        httpHeadersProvider = { session.activeHttpHeaderFields },
        applySubtitle = { uri, title -> session.addExternalSubtitle(uri, displayTitle = title) },
    )
    val onlineSubtitleState: StateFlow<OnlineSubtitleUiState> get() = onlineSubtitleCoordinator.state

    private val danmakuCoordinator = DanmakuCoordinator(
        repository = libraryDelegate.danmakuRepository,
        scope = viewModelScope,
        activeUriProvider = { session.currentUri.value },
        effectiveTitleProvider = {
            _mediaInfo.value?.title?.takeIf { it.isNotBlank() }
                ?: session.state.value.mediaTitle.takeIf { it.isNotBlank() }
                ?: session.currentUri.value?.lastPathSegment
        },
    )
    val danmakuState: StateFlow<DanmakuUiState> get() = danmakuCoordinator.state

    private val aiSubtitleCoordinator = PlayerAiSubtitleCoordinator(
        session = session,
        settingsRepository = settingsDelegate.settingsRepository,
        settings = settings,
        aiSubtitleController = aiSubtitleController,
        aiSubtitlesEnabled = appEdition.aiSubtitlesEnabled,
        mediaTitleProvider = { _mediaInfo.value?.title },
        scope = viewModelScope,
        owner = this,
    )
    val aiSubtitleState: StateFlow<AiSubtitleSessionState> get() = aiSubtitleCoordinator.state

    private val embeddedSubtitleExporter = PlayerEmbeddedSubtitleExporter(
        session = session,
        mediaTitleProvider = { _mediaInfo.value?.title.orEmpty() },
        ioDispatcher = ioDispatcher,
    )

    /** Panel state holders: projections split per panel; the UI collects only the flow for the visible panel. */
    private val sheetStateHolder = PlayerSheetStateHolder(
        scope = viewModelScope,
        playback = playbackUiState,
        settings = settings,
        mediaInfo = mediaInfo,
        customShaders = customShaders,
        playlistProgress = playlistProgress,
        subtitleFolderCoverage = subtitleFolderCoverage,
        subtitleFonts = subtitleFonts,
        aiSubtitleState = aiSubtitleState,
        textTranslationState = aiSubtitleCoordinator.textTranslationState,
        onlineSubtitleState = onlineSubtitleState,
        danmakuState = danmakuState,
        timeline = timeline,
        sleepTimerState = sleepTimerUiState,
        mpvVersion = bundledMpvVersion,
        aiSubtitlesAvailable = appEdition.aiSubtitlesEnabled,
        isAiSubtitleConfigured = aiSubtitleCoordinator::isConfigured,
        isAiTextTranslationConfigured = aiSubtitleCoordinator::isTranslationConfigured,
        isAiTranslationLocal = aiSubtitleCoordinator::isTranslationLocal,
        aiSubtitleModelVersion = aiSubtitleCoordinator.modelVersion,
    )

    val sheetStates: PlayerSheetPanelStates get() = sheetStateHolder.states

    private var initializedUri: Uri? = null
    private var mediaInfoJob: Job? = null

        /**
     * User confirms in the failure card: persist the render backend as gpu.
     * Do not clear the failure hint preemptively; recovery is driven by native's `RENDER_BACKEND` result.
     */
    fun switchRenderBackendToGpu() = persistSetting { setRenderBackend(RenderBackendMode.GPU) }

    init {
        aiSubtitleCoordinator.startSync()
    }

    override fun onCleared() {
        aiSubtitleCoordinator.release()
    }

    fun translateSelectedSubtitleTrack() = aiSubtitleCoordinator.translateSelectedSubtitleTrack()

    fun cancelTextSubtitleTranslation() = aiSubtitleCoordinator.cancelTextSubtitleTranslation()

    fun setAiSubtitleEnabled(enabled: Boolean) = aiSubtitleCoordinator.setEnabled(enabled)

    fun setAiSubtitleOverlayVisible(visible: Boolean) {
        aiSubtitleCoordinator.updateOverlay { it.copy(visible = visible) }
    }

    fun updateAiSubtitleOverlay(
        transform: (dev.gyro.core.model.AiSubtitleOverlaySettings) -> dev.gyro.core.model.AiSubtitleOverlaySettings,
    ) = aiSubtitleCoordinator.updateOverlay(transform)

    fun setAiSubtitleAnchorFraction(fraction: Float?) {
        aiSubtitleCoordinator.updateOverlay { it.copy(anchorFraction = fraction?.coerceIn(0f, 1f)) }
    }

    fun setAiSubtitleShowBilingual(show: Boolean) = aiSubtitleCoordinator.setShowBilingual(show)

    suspend fun exportAiSubtitlesToExternalTrack(
        cacheDir: File,
        mediaTitle: String,
    ): Boolean = aiSubtitleCoordinator.exportToExternalTrack(cacheDir, mediaTitle)

    fun suggestEmbeddedSubtitleExportFilename(preferAss: Boolean): String =
        embeddedSubtitleExporter.suggestFilename(preferAss)

    suspend fun exportEmbeddedSubtitleToUri(
        context: android.content.Context,
        targetUri: Uri,
        preferAss: Boolean,
    ): EmbeddedSubtitleExportResult = embeddedSubtitleExporter.exportToUri(context, targetUri, preferAss)

    fun saveSkipCalibration(intro: SkipRange?, outro: SkipRange?) =
        session.skip.saveCalibration(intro, outro)

    fun clearSkipCalibration() = session.skip.clearCalibration()

    fun addToCollection(
        uri: String,
        title: String,
        folderId: String,
        onAdded: (folderTitle: String) -> Unit = {},
    ) {
        viewModelScope.launch {
            onAdded(libraryDelegate.addToCollection(uri, title, folderId, favoriteFolders.value))
        }
    }

    fun addToNewCollection(
        uri: String,
        title: String,
        folderName: String,
        onAdded: (folderTitle: String) -> Unit = {},
    ) {
        viewModelScope.launch {
            onAdded(libraryDelegate.addToNewCollection(uri, title, folderName))
        }
    }

    suspend fun importSubtitleFonts(uris: List<Uri>): SubtitleFontImportResult =
        libraryDelegate.importSubtitleFonts(uris).also { result ->
            if (result.importedCount > 0) {
                session.refreshSubtitleFonts()
            }
        }

    fun requestBackgroundPlayback() = session.requestOneShotBackgroundPlayback()

    fun setBackgroundAudio(enabled: Boolean) = persistSetting { setBackgroundAudio(enabled) }
    fun setScreenshotIncludeSubtitles(enabled: Boolean) = persistSetting { setScreenshotIncludeSubtitles(enabled) }
    fun setSkipIntroSeconds(seconds: Int) = persistSetting { setSkipIntroSeconds(seconds) }
    fun setSkipOutroSeconds(seconds: Int) = persistSetting { setSkipOutroSeconds(seconds) }
    fun setAutoSkipIntroOutro(enabled: Boolean) = persistSetting { setAutoSkipIntroOutro(enabled) }
    fun saveSubtitleStylePreset(preset: SubtitleStylePreset) = persistSetting { saveSubtitleStylePreset(preset) }
    fun deleteSubtitleStylePreset(presetId: String) = persistSetting { deleteSubtitleStylePreset(presetId) }

    fun setDebandStrength(strength: DebandStrength) =
        applyAndPersistSetting({ session.video.setDebandStrength(strength) }) { setDebandStrength(strength) }

    fun setDeinterlace(enabled: Boolean) =
        applyAndPersistSetting({ session.video.setDeinterlace(enabled) }) { setDeinterlace(enabled) }

    fun setNightMode(enabled: Boolean) =
        applyAndPersistSetting({ session.audio.setNightMode(enabled) }) { setNightMode(enabled) }

    fun setAudioPassthrough(enabled: Boolean) =
        applyAndPersistSetting({ session.audio.setAudioPassthrough(enabled) }) { setAudioPassthrough(enabled) }

    fun setStereoDownmix(enabled: Boolean) =
        applyAndPersistSetting({ session.audio.setStereoDownmix(enabled) }) { setStereoDownmix(enabled) }

    fun setAudioNormalizeDownmix(enabled: Boolean) =
        applyAndPersistSetting({ session.audio.setAudioNormalizeDownmix(enabled) }) {
            setAudioNormalizeDownmix(enabled)
        }

    fun setDialogueBoost(enabled: Boolean) =
        applyAndPersistSetting({ session.audio.setDialogueBoost(enabled) }) {
            setDialogueBoost(enabled)
        }

    fun setHeadphoneCrossfeed(enabled: Boolean) =
        applyAndPersistSetting({ session.audio.setHeadphoneCrossfeed(enabled) }) {
            setHeadphoneCrossfeed(enabled)
        }

    fun setAudioChannelMode(mode: dev.gyro.core.model.AudioChannelMode) =
        applyAndPersistSetting({ session.audio.setAudioChannelMode(mode) }) {
            setAudioChannelMode(mode)
        }

    fun previewEqualizerGains(gainsDb: List<Double>) = session.audio.setEqualizerGains(gainsDb)
    fun setEqualizerGains(gainsDb: List<Double>) =
        applyAndPersistSetting({ session.audio.setEqualizerGains(gainsDb) }) { setEqualizerGains(gainsDb) }

    fun previewSubtitleScale(scale: Double) = session.tuning.setSubtitleScale(scale)
    fun setSubtitleScale(scale: Double) =
        applyAndPersistSetting({ session.tuning.setSubtitleScale(scale) }) { setSubtitleScale(scale) }

    fun previewSubtitlePosition(percent: Long) = session.tuning.setSubtitlePosition(percent)
    fun setSubtitlePosition(percent: Long) =
        applyAndPersistSetting({ session.tuning.setSubtitlePosition(percent) }) { setSubtitlePositionPercent(percent) }

    fun previewSecondarySubPosition(percent: Long) = session.tuning.setSecondarySubPosition(percent)
    fun setSecondarySubPosition(percent: Long) =
        applyAndPersistSetting({ session.tuning.setSecondarySubPosition(percent) }) {
            setSecondarySubtitlePositionPercent(percent)
        }

    fun setSubAssOverride(mode: SubAssOverrideMode) =
        applyAndPersistSetting({ session.tuning.setSubAssOverride(mode) }) { setSubAssOverride(mode) }

    fun setSubtitleFontFamily(family: String) =
        applyAndPersistSetting({ session.tuning.setSubtitleFont(family) }) { setSubtitleFontFamily(family) }

    fun setSubtitleCodepage(codepage: String) =
        applyAndPersistSetting({ session.tuning.setSubtitleCodepage(codepage) }) { setSubtitleCodepage(codepage) }

    fun setSubtitleColor(colorHex: String) =
        applyAndPersistSetting({ session.tuning.setSubtitleColor(colorHex) }) { setSubtitleColor(colorHex) }

    fun previewSubtitleBorderSize(size: Double) = session.tuning.setSubtitleBorderSize(size)
    fun setSubtitleBorderSize(size: Double) =
        applyAndPersistSetting({ session.tuning.setSubtitleBorderSize(size) }) { setSubtitleBorderSize(size) }

    fun setSubtitleBackColor(colorHex: String) =
        applyAndPersistSetting({ session.tuning.setSubtitleBackColor(colorHex) }) { setSubtitleBackColor(colorHex) }

    fun applySubtitleStylePreset(preset: SubtitleStylePreset) = applyAndPersistSetting(
        applyToSession = {
            session.tuning.setSubtitleScale(preset.scale)
            session.tuning.setSubtitlePosition(preset.positionPercent)
            preset.colorHex.trim().takeIf { it.isNotEmpty() }?.let(session.tuning::setSubtitleColor)
            session.tuning.setSubtitleBorderSize(preset.borderSize)
            preset.backColorHex.trim().takeIf { it.isNotEmpty() }?.let(session.tuning::setSubtitleBackColor)
        },
        persist = { applySubtitleStylePreset(preset) },
    )

    suspend fun authorizeSubtitleFolderAndLoad(treeUri: Uri): Int =
        libraryDelegate.authorizeSubtitleFolderAndLoad(
            treeUri = treeUri,
            activeUri = session.currentUri.value,
            mediaTitle = session.state.value.mediaTitle,
            addExternalSubtitle = session::addExternalSubtitle,
        )

    fun initialize(uri: Uri?) {
        if (uri == null || (initializedUri == uri && session.currentUri.value == uri)) return
        initializedUri = uri
        val source = if (session.playlist.items.value.isEmpty()) {
            PlaybackSource.Single(uri = uri, skipIfAlreadyActive = true)
        } else {
            PlaybackSource.UriItem(uri = uri, skipIfAlreadyActive = true)
        }
        session.load(source)
    }

    fun onPipDismissed() = session.handlePipDismissed()

    fun onUserExit() {
        initializedUri = null
        onlineSubtitleCoordinator.reset()
        session.endSession(SessionEndReason.USER_EXIT)
    }

    fun prepareOnlineSubtitleSearch() = onlineSubtitleCoordinator.prepareSearch()
    fun searchOnlineSubtitles(query: String) = onlineSubtitleCoordinator.search(query)
    fun downloadAndApplyOnlineSubtitle(item: OnlineSubtitleItem) = onlineSubtitleCoordinator.downloadAndApply(item)
    fun resetOnlineSubtitleState() = onlineSubtitleCoordinator.reset()

    fun openUri(
        uri: Uri,
        displayTitle: String? = null,
        initialWidth: Int = 0,
        initialHeight: Int = 0,
    ): Job? = session.load(
        PlaybackSource.UriItem(
            uri = uri,
            displayTitle = displayTitle,
            initialWidth = initialWidth,
            initialHeight = initialHeight,
        )
    )

    fun playMediaItem(item: VideoMediaItem): Job? = openUri(
        uri = item.contentUri,
        displayTitle = item.displayName,
        initialWidth = item.width,
        initialHeight = item.height,
    )

    fun setPlaylistAndPlay(items: List<VideoMediaItem>, item: VideoMediaItem): Job? =
        session.load(PlaybackSource.FromPlaylist(playlist = items, targetItem = item))

    fun setSingleAndPlay(uri: Uri, displayName: String? = null): Job? =
        session.load(PlaybackSource.Single(uri = uri, displayTitle = displayName))

    fun playNext(): Boolean = session.navigate(PlaylistStep.Next)
    fun playPrevious(): Boolean = session.navigate(PlaylistStep.Previous)
    fun playAtIndex(
        index: Int,
        source: PlaybackTriggerSource = PlaybackTriggerSource.USER_PLAYLIST_CLICK,
    ): Boolean = session.navigate(PlaylistStep.AtIndex(index), triggerSource = source)

    fun movePlaylistItem(fromIndex: Int, toIndex: Int): Boolean = session.queue.moveItem(fromIndex, toIndex)
    fun removePlaylistItem(index: Int): Boolean = session.queue.removeAt(index)

    /** Queue a downloadable playlist entry (direct HTTP(S) file or playable remote reference). */
    fun downloadPlaylistItem(index: Int) = downloadCoordinator.downloadPlaylistItem(index)

    fun dismissHlsDownloadPicker() = downloadCoordinator.dismissHlsDownloadPicker()

    fun selectHlsDownloadVariant(variant: HlsResolvedVariant) =
        downloadCoordinator.selectHlsDownloadVariant(variant)

    fun downloadCurrentItem() = downloadPlaylistItem(session.playlist.currentIndex.value)

    fun togglePlayPause() = session.togglePlayPause()
    fun play() = session.play()
    fun pause() = session.pause()

    fun setScrubbing(active: Boolean) {
        aiSubtitleCoordinator.setScrubbing(active)
    }

    fun seekTo(positionMs: Long) {
        session.seekTo(positionMs)
        aiSubtitleCoordinator.onSeek(positionMs)
    }

    fun seekRelative(deltaMs: Long) {
        session.seekRelative(deltaMs)
        aiSubtitleCoordinator.onSeekRelative(deltaMs)
    }
    fun frameStep(forward: Boolean) = session.frameStep(forward)
    fun setSpeed(speed: Float) = session.setSpeed(speed)

    // ---- ViewModel entry points for session commands (the UI no longer holds session references directly) ----

    fun setHwdec(mode: HwdecMode) = session.setHwdec(mode)
    fun setResizeMode(mode: ResizeMode) = session.setResizeMode(mode)
    fun selectTrack(type: TrackType, id: Int) = session.selectTrack(type, id)
    fun selectSecondarySubtitle(id: Int) = session.selectSecondarySubtitle(id)
    fun selectEdition(id: Int) = session.selectEdition(id)
    fun seekToChapter(index: Int) {
        session.seekToChapter(index)
        aiSubtitleCoordinator.onSeekToChapter {
            playbackUiState.value.snapshot.chapters.getOrNull(index)?.timeMs
        }
    }

    fun clearShaders() = session.clearShaders()
    fun setBrightness(value: Int) = session.video.setBrightness(value)
    fun setContrast(value: Int) = session.video.setContrast(value)
    fun setSaturation(value: Int) = session.video.setSaturation(value)
    fun resetColors() = session.video.resetColors()

    fun setSoftwareVolume(gain: Double) = session.audio.setSoftwareVolume(gain)
    fun resetSoftwareGain() = session.audio.resetSoftwareGain()

    fun setSubtitleDelay(delaySec: Double) = session.tuning.setSubtitleDelay(delaySec)
    fun setSecondarySubDelay(delaySec: Double) = session.tuning.setSecondarySubDelay(delaySec)
    fun setAudioDelay(delaySec: Double) = session.tuning.setAudioDelay(delaySec)

    fun setSleepTimer(minutes: Int) = session.setSleepTimer(minutes)
    fun setSleepTimerEndOfEpisode() = session.setSleepTimerEndOfEpisode()
    fun setPlaylistRepeatMode(mode: PlaylistRepeatMode) = session.setPlaylistRepeatMode(mode)
    fun toggleVideoHFlip() = session.setVideoHFlip(!session.state.value.videoHFlip)

    fun setSkipCalibrationOpen(open: Boolean) = session.skip.setCalibrationOpen(open)
    fun performSkip(kind: SkipSegmentKind, endMs: Long) = session.skip.performSkip(kind, endMs)
    fun suppressAutoSkipForCurrentItem(kind: SkipSegmentKind) =
        session.skip.suppressAutoSkipForCurrentItem(kind)
    fun undoAutoSkip(kind: SkipSegmentKind, fromPositionMs: Long) =
        session.skip.undoAutoSkip(kind, fromPositionMs)

    fun addExternalSubtitle(uri: Uri) {
        viewModelScope.launch { session.addExternalSubtitle(uri) }
    }

    suspend fun addExternalSubtitleAndReport(uri: Uri): Boolean =
        session.addExternalSubtitle(uri)

    fun addExternalAudioTrack(uri: Uri) {
        viewModelScope.launch { session.addExternalAudioTrack(uri) }
    }

    fun syncDanmakuForMedia(uri: Uri?, enabled: Boolean, config: DanmakuConfig) =
        danmakuCoordinator.syncForMedia(uri, enabled, config)

    fun setDanmakuEnabled(enabled: Boolean) {
        persistSetting { setDanmakuEnabled(enabled) }
        if (enabled) {
            danmakuCoordinator.syncForMedia(
                uri = session.currentUri.value,
                enabled = true,
                config = settings.value.danmakuConfig,
            )
        }
    }

    fun setDanmakuConfig(config: DanmakuConfig) {
        persistSetting { setDanmakuConfig(config) }
        if (settings.value.danmakuEnabled) {
            val query = danmakuState.value.lastQuery
            if (query.isNotBlank()) {
                danmakuCoordinator.search(query, config)
            } else {
                danmakuCoordinator.syncForMedia(session.currentUri.value, enabled = true, config = config)
            }
        }
    }

    fun updateDanmakuDisplay(transform: (DanmakuDisplaySettings) -> DanmakuDisplaySettings) =
        persistSetting { updateDanmakuDisplay(transform) }

    fun searchDanmaku(query: String) =
        danmakuCoordinator.search(query, settings.value.danmakuConfig)

    fun selectDanmakuCandidate(candidate: DanmakuEpisodeCandidate) =
        danmakuCoordinator.selectCandidate(candidate, settings.value.danmakuConfig)

    fun loadDanmakuXml(uri: Uri) {
        if (!settings.value.danmakuEnabled) {
            persistSetting { setDanmakuEnabled(true) }
        }
        danmakuCoordinator.loadXmlUri(uri)
    }

    suspend fun loadDanmakuXmlAndReport(uri: Uri): Int {
        if (!settings.value.danmakuEnabled) {
            persistSetting { setDanmakuEnabled(true) }
        }
        return danmakuCoordinator.loadXmlUriAndReport(uri)
    }

    fun setDanmakuTimeOffset(offsetMs: Long) =
        danmakuCoordinator.setTimeOffset(offsetMs)

    fun adjustDanmakuTimeOffset(deltaMs: Long) =
        danmakuCoordinator.adjustTimeOffset(deltaMs)

    fun resetDanmakuTimeOffset() =
        danmakuCoordinator.resetTimeOffset()

    fun clearDanmakuBinding() =
        danmakuCoordinator.clearBindingAndReload(settings.value.danmakuConfig)

    fun setVideoRotation(degrees: Int) = session.setVideoRotation(degrees)
    fun setVideoHFlip(enabled: Boolean) = session.setVideoHFlip(enabled)
    fun setAmbientMode(enabled: Boolean) {
        persistSetting { setAmbientMode(enabled) }
    }

    fun refreshMediaInfo(
        fallbackTitle: String = "",
        fallbackUri: String = "",
        fallbackSize: Long = 0L,
    ) {
        mediaInfoJob?.cancel()
        val targetUri = session.currentUri.value
        mediaInfoJob = viewModelScope.launch {
            val info = session.queryMediaInfo(
                fallbackTitle = fallbackTitle,
                fallbackUri = fallbackUri,
                fallbackSize = fallbackSize,
            )
            if (session.currentUri.value == targetUri) {
                _mediaInfo.value = info
            }
        }
    }

    fun refreshCustomShaders() {
        viewModelScope.launch { _customShaders.value = session.listCustomShaders() }
    }

    fun toggleCustomShaderFile(file: File, onAutoSwitchedToHwPlus: () -> Unit = {}) {
        val wasActive = file.absolutePath in session.state.value.shaderState.activePaths
        session.toggleShader(file.absolutePath)
        if (!wasActive) {
            viewModelScope.launch { switchToHwCopyIfNeeded(listOf(file), onAutoSwitchedToHwPlus) }
        }
    }

    fun importCustomShaders(uris: List<Uri>, onAutoSwitchedToHwPlus: () -> Unit = {}) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val imported = session.importCustomShaders(uris)
            refreshCustomShaders()
            switchToHwCopyIfNeeded(imported, onAutoSwitchedToHwPlus)
        }
    }

    fun deleteCustomShaderFile(file: File) {
        viewModelScope.launch {
            session.deleteCustomShader(file)
            refreshCustomShaders()
        }
    }

    fun setAbLoopA(seconds: Double): Boolean = session.setAbLoopA(seconds)
    fun setAbLoopB(seconds: Double): Boolean = session.setAbLoopB(seconds)
    fun clearAbLoop() = session.clearAbLoop()

    /** Cleans up session-scoped temporary controls when leaving the player page. Reads authoritative session values directly, not subscription-gated UI projections. */
    fun resetTransientControlsOnExit() {
        val playback = session.state.value
        if (playback.abLoopASeconds >= 0.0 || playback.abLoopBSeconds >= 0.0) {
            clearAbLoop()
        }
        if ("speed" !in session.tuning.mpvConfOverriddenKeys.value && playback.speed != 1.0f) {
            setSpeed(1.0f)
        }
    }

    val resolvedMediaUri: StateFlow<Uri?> get() = session.resolvedMediaUri

    private fun thumbnailSourceUri(canonicalUri: Uri? = session.currentUri.value): Uri? =
        if (canonicalUri == null || canonicalUri == session.currentUri.value) {
            session.resolvedMediaUri.value ?: canonicalUri
        } else {
            canonicalUri
        }

    fun peekFilmstripThumbnail(timeMs: Long): Bitmap? =
        captureDelegate.peekFilmstripThumbnail(thumbnailSourceUri(), timeMs)

    suspend fun getFilmstripThumbnail(timeMs: Long): Bitmap? =
        captureDelegate.getFilmstripThumbnail(thumbnailSourceUri(), timeMs)

    /** False for network sources without a local offline copy, where the filmstrip falls back to a time ruler. */
    fun canPreviewFrames(uri: Uri? = session.currentUri.value): Boolean =
        captureDelegate.canPreviewFrames(thumbnailSourceUri(uri))

    suspend fun loadPosterBitmap(uri: Uri): Bitmap? =
        captureDelegate.loadPosterBitmap(thumbnailSourceUri(uri) ?: uri)

    suspend fun saveScreenshot(bitmap: Bitmap, mediaTitle: String, positionMs: Long): Boolean =
        captureDelegate.saveScreenshot(bitmap, mediaTitle, positionMs)

    suspend fun captureNativeScreenshot(mediaTitle: String, positionMs: Long): Boolean =
        captureDelegate.captureNativeScreenshot(
            session = session,
            includeSubtitles = settings.value.screenshotIncludeSubtitles,
            mediaTitle = mediaTitle,
            positionMs = positionMs,
        )

    private inline fun persistSetting(crossinline persist: suspend SettingsRepository.() -> Unit) {
        viewModelScope.launch { settingsDelegate.settingsRepository.persist() }
    }

    private inline fun applyAndPersistSetting(
        applyToSession: () -> Unit,
        crossinline persist: suspend SettingsRepository.() -> Unit,
    ) {
        applyToSession()
        persistSetting(persist)
    }

    private suspend fun switchToHwCopyIfNeeded(
        files: List<File>,
        onAutoSwitchedToHwPlus: () -> Unit,
    ) {
        if (files.any { session.shaderRequiresCopyBack(it) } &&
            session.state.value.hwdecMode == HwdecMode.HARDWARE_DIRECT
        ) {
            session.setHwdec(HwdecMode.HARDWARE_COPY)
            onAutoSwitchedToHwPlus()
        }
    }
}
