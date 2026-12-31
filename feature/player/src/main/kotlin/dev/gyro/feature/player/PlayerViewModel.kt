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
import dev.gyro.core.model.HlsProbeResult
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
import dev.gyro.core.model.StreamUrlParser
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.common.subtitle.SubtitleQueryParser
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.VideoFileTypes
import dev.gyro.engine.api.controller.RenderController
import dev.gyro.engine.model.PlaybackDiagnostics
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.RenderBackendState
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.SubtitleTrackKind
import dev.gyro.engine.model.TrackType
import dev.gyro.feature.player.component.sheet.OnlineSubtitleUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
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

/** 渲染后端相关的独立 UI 状态，不与播放错误状态合并。 */
sealed interface RenderBackendNotice {
    data object None : RenderBackendNotice

    /**
     * 后端创建失败：gpu 或 gpu-next 失败都要透出，否则就是黑屏且没有任何提示。
     *
     * [canSwitchToGpu] 只在显式 gpu-next 失败时为真；gpu 档自身失败无从切换，
     * 此时给出"切换到 gpu"只会是无效操作。
     */
    data class Failed(
        val errorCode: Int,
        val canSwitchToGpu: Boolean,
    ) : RenderBackendNotice
}

/** 后端快照 → 展示状态的纯映射。 */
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
     * [PlayerPlaybackUiState] 中不来自 [PlaybackSnapshot] 的会话字段。
     *
     * 必须声明在 [playbackUiState] 之前：属性初始化按文本顺序执行。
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
     * 主屏播放状态投影：把 `PlaybackSnapshot` 与 session 的独立慢流收成一个 StateFlow。
     *
     * 真相源仍是 session；这里做的是字段裁剪 + 合并，UI 不再直接读 session 内部结构。
     * 高频时间轴见 [timeline]；诊断遥测保持独立（[diagnostics]）。
     */
    val playbackUiState: StateFlow<PlayerPlaybackUiState> =
        combine(session.state, playbackExtras) { snapshot, extras ->
            snapshot.toPlayerPlaybackUiState(extras)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            PlayerPlaybackUiState(),
        )

    /** 高频进度时钟投影（timePosMs / bufferedPosMs）。 */
    val timeline: StateFlow<PlayerTimelineUiState> =
        combine(session.timePosMs, session.bufferedPosMs) { timePosMs, bufferedPosMs ->
            PlayerTimelineUiState(timePosMs = timePosMs, bufferedPosMs = bufferedPosMs)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            PlayerTimelineUiState(),
        )

    /**
     * 当前播放位置（毫秒）。给只在点击/首次组合时同步取值的 UI 用：直接读会话权威值，
     * 不受 [timeline] 的 `WhileSubscribed` 订阅状态影响。
     */
    fun currentTimePosMs(): Long = session.timePosMs.value

    /**
     * 睡眠定时器投影：倒计时每秒变化，与主投影分开，只让定时器相关 UI 采集。
     */
    val sleepTimerUiState: StateFlow<PlayerSleepTimerUiState> =
        combine(session.sleepTimerMode, session.sleepTimerSecondsRemaining) { mode, seconds ->
            PlayerSleepTimerUiState(mode = mode, secondsRemaining = seconds)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            PlayerSleepTimerUiState(),
        )

    /**
     * 睡眠定时器的当前值。自定义定时滚轮只在首次组合时读取初始分钟数，不能依赖
     * [sleepTimerUiState] 订阅后的首帧，因此这里直接从会话取权威值。
     */
    fun currentSleepTimerState(): PlayerSleepTimerUiState = PlayerSleepTimerUiState(
        mode = session.sleepTimerMode.value,
        secondsRemaining = session.sleepTimerSecondsRemaining.value,
    )

    /** 诊断遥测：高频且刻意独立于播放快照，原样透出。 */
    val diagnostics: StateFlow<PlaybackDiagnostics> get() = session.diagnostics

    val renderController: RenderController get() = session.render

    val events: SharedFlow<PlaybackSessionEvent> get() = session.events

    private val _downloadEvents = Channel<PlayerDownloadEvent>(Channel.BUFFERED)
    val downloadEvents: Flow<PlayerDownloadEvent> = _downloadEvents.receiveAsFlow()

    private val _hlsDownloadPicker = MutableStateFlow<PlayerHlsDownloadPicker?>(null)
    val hlsDownloadPicker: StateFlow<PlayerHlsDownloadPicker?> = _hlsDownloadPicker
    private var hlsProbeJob: Job? = null

    val settings: StateFlow<UserSettings> = settingsDelegate.settingsFlow(viewModelScope)
    val aiSubtitleState: StateFlow<AiSubtitleSessionState> =
        aiSubtitleController?.state ?: MutableStateFlow(AiSubtitleSessionState.Idle)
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

    private val aiSubtitleModelVersion: StateFlow<Int> =
        aiSubtitleController?.let { controller ->
            combine(
                controller.modelStates,
                controller.translationModelStates,
                controller.sileroVadInstalled,
            ) { asr, tr, vadInstalled ->
                (asr.hashCode() * 31 + tr.hashCode()) * 31 + vadInstalled.hashCode()
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
        } ?: MutableStateFlow(0)

    /** 面板状态持有者：按面板拆分投影，UI 只采集当前可见面板对应的 flow。 */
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
        textTranslationState = aiSubtitleController?.textTranslationState
            ?: MutableStateFlow(dev.gyro.core.aisubtitle.TextSubtitleTranslationState.Idle),
        onlineSubtitleState = onlineSubtitleState,
        danmakuState = danmakuState,
        timeline = timeline,
        sleepTimerState = sleepTimerUiState,
        mpvVersion = bundledMpvVersion,
        aiSubtitlesAvailable = appEdition.aiSubtitlesEnabled,
        isAiSubtitleConfigured = { aiSettings -> aiSubtitleController?.isConfigured(aiSettings) == true },
        isAiTextTranslationConfigured = { aiSettings -> aiSubtitleController?.isTranslationConfigured(aiSettings) == true },
        isAiTranslationLocal = { aiSettings ->
            aiSubtitleController?.resolveTextTranslationEngine(aiSettings)?.backendKind ==
                dev.gyro.core.model.AiSubtitleBackendKind.ON_DEVICE_LOCAL
        },
        aiSubtitleModelVersion = aiSubtitleModelVersion,
    )

    val sheetStates: PlayerSheetPanelStates get() = sheetStateHolder.states

    private var initializedUri: Uri? = null
    private var mediaInfoJob: Job? = null

    /**
     * 用户在失败卡片里确认：把持久化的渲染后端改成 gpu。
     * 不抢先清空失败提示，由 native 的 `RENDER_BACKEND` 结果驱动恢复。
     */
    fun switchRenderBackendToGpu() = persistSetting { setRenderBackend(RenderBackendMode.GPU) }

    init {
        if (appEdition.aiSubtitlesEnabled && aiSubtitleController != null) {
            viewModelScope.launch {
                session.currentUri
                    .drop(1)
                    .collect {
                        aiSubtitleController.cancelTextSubtitleTranslation()
                    }
            }
            @OptIn(ExperimentalCoroutinesApi::class)
            viewModelScope.launch {
                val playbackGate = AiSubtitlePlaybackGate()
                var lastDispatchedActive = false
                settings
                    .map { it.aiSubtitle }
                    .distinctUntilChanged()
                    .flatMapLatest { aiSettings ->
                        // Avoid collecting high-frequency timePosMs when AI subtitles are disabled.
                        if (!aiSettings.enabled) {
                            combine(
                                session.currentUri,
                                session.state.map { snapshot ->
                                    AiSubtitleIdleState(
                                        mediaTitle = snapshot.mediaTitle,
                                        audioTrackIndex = snapshot.tracks.firstOrNull {
                                            it.type == TrackType.AUDIO && it.isSelected
                                        }?.id,
                                        hasTracks = snapshot.tracks.isNotEmpty(),
                                        playbackState = snapshot.playbackState,
                                    )
                                }.distinctUntilChanged(),
                            ) { uri, idle ->
                                AiSubtitleSyncInput(
                                    mediaUri = uri?.toString(),
                                    mediaTitle = idle.mediaTitle,
                                    audioTrackIndex = idle.audioTrackIndex,
                                    hasTracks = idle.hasTracks,
                                    positionMs = session.timePosMs.value,
                                    playbackState = idle.playbackState,
                                    settings = aiSettings,
                                )
                            }
                        } else {
                            combine(
                                session.currentUri,
                                session.state,
                                session.timePosMs,
                            ) { uri, snapshot, timePosMs ->
                                AiSubtitleSyncInput(
                                    mediaUri = uri?.toString(),
                                    mediaTitle = snapshot.mediaTitle,
                                    audioTrackIndex = snapshot.tracks.firstOrNull {
                                        it.type == TrackType.AUDIO && it.isSelected
                                    }?.id,
                                    hasTracks = snapshot.tracks.isNotEmpty(),
                                    positionMs = timePosMs,
                                    playbackState = snapshot.playbackState,
                                    settings = aiSettings,
                                )
                            }
                        }
                    }
                    .collect { input ->
                    val currentUri = input.mediaUri
                    if (input.playbackState == PlaybackState.ENDED) {
                        playbackGate.onUpdate(currentUri, input.playbackState, input.hasTracks)
                        lastDispatchedActive = false
                        aiSubtitleController.pause()
                        return@collect
                    }
                    val isActivePlayback = playbackGate.onUpdate(
                        uri = currentUri,
                        playbackState = input.playbackState,
                        hasTracks = input.hasTracks,
                    )
                    val shouldSync = isActivePlayback ||
                        lastDispatchedActive ||
                        !input.settings.enabled ||
                        input.playbackState == PlaybackState.IDLE ||
                        input.playbackState == PlaybackState.ERROR ||
                        currentUri.isNullOrBlank()
                    if (shouldSync) {
                        lastDispatchedActive = isActivePlayback && input.settings.enabled
                        aiSubtitleController.syncPlayback(
                            mediaUri = currentUri,
                            audioTrackIndex = input.audioTrackIndex,
                            positionMs = input.positionMs,
                            isActivePlayback = isActivePlayback,
                            settings = input.settings,
                            owner = this@PlayerViewModel,
                        )
                    }
                }
            }
        }
    }

    private data class AiSubtitleIdleState(
        val mediaTitle: String,
        val audioTrackIndex: Int?,
        val hasTracks: Boolean,
        val playbackState: PlaybackState,
    )

    private data class AiSubtitleSyncInput(
        val mediaUri: String?,
        val mediaTitle: String?,
        val audioTrackIndex: Int?,
        val hasTracks: Boolean,
        val positionMs: Long,
        val playbackState: PlaybackState,
        val settings: dev.gyro.core.model.AiSubtitleSettings,
    )

    override fun onCleared() {
        aiSubtitleController?.cancelTextSubtitleTranslation()
        aiSubtitleController?.stop(owner = this)
    }

    fun translateSelectedSubtitleTrack() {
        val controller = aiSubtitleController?.takeIf { appEdition.aiSubtitlesEnabled } ?: return
        val startUri = session.currentUri.value ?: return
        val tracks = session.state.value.tracks
        val primaryTrack = tracks.firstOrNull {
            it.type == TrackType.SUBTITLE && it.isSelected && it.subtitleKind != SubtitleTrackKind.BITMAP
        } ?: return

        val externalFile = resolveReadableExternalSubtitleFile(primaryTrack)
        val embeddedOrdinal = if (externalFile == null) findEmbeddedTextSubtitleOrdinal(tracks, primaryTrack.id) else -1
        if (externalFile == null && embeddedOrdinal < 0) return

        val trackTitle = primaryTrack.title?.takeIf { it.isNotBlank() }
            ?: primaryTrack.lang?.uppercase()
            ?: "Sub #${primaryTrack.id}"
        val preferAss = externalFile == null && primaryTrack.subtitleKind == SubtitleTrackKind.TEXT_STYLED
        val mediaTitle = _mediaInfo.value?.title?.takeIf { it.isNotBlank() }
            ?: session.state.value.mediaTitle.takeIf { it.isNotBlank() }

        controller.startTextSubtitleTranslation(
            sourceFile = externalFile,
            extractEmbedded = if (externalFile == null) {
                { outFile -> session.extractSubtitleTrackToSrt(startUri, embeddedOrdinal, outFile.absolutePath) }
            } else {
                null
            },
            sourceFormatHint = externalFile?.extension ?: if (preferAss) "ass" else "srt",
            trackTitle = trackTitle,
            settings = settings.value.aiSubtitle,
            mediaTitle = mediaTitle,
            preferAssExtraction = preferAss,
            onCompleted = { outputFile, displayTitle ->
                if (session.currentUri.value == startUri) {
                    session.addExternalSubtitle(Uri.fromFile(outputFile), displayTitle = displayTitle)
                }
            },
        )
    }

    private fun resolveReadableExternalSubtitleFile(track: dev.gyro.engine.model.TrackInfo): File? =
        track.externalFilename
            ?.takeIf { track.isExternal && it.isNotBlank() }
            ?.let(::File)
            ?.takeIf { it.isFile && it.canRead() }

    private fun findEmbeddedTextSubtitleOrdinal(
        tracks: List<dev.gyro.engine.model.TrackInfo>,
        trackId: Int,
    ): Int = tracks.filter {
        it.type == TrackType.SUBTITLE && !it.isExternal && it.subtitleKind != SubtitleTrackKind.BITMAP
    }.indexOfFirst { it.id == trackId }

    fun cancelTextSubtitleTranslation() {
        aiSubtitleController?.cancelTextSubtitleTranslation()
    }

    fun setAiSubtitleEnabled(enabled: Boolean) {
        if (!appEdition.aiSubtitlesEnabled) return
        viewModelScope.launch {
            settingsDelegate.settingsRepository.setAiSubtitleEnabled(enabled)
        }
    }

    fun setAiSubtitleOverlayVisible(visible: Boolean) {
        updateAiSubtitleOverlay { it.copy(visible = visible) }
    }

    fun updateAiSubtitleOverlay(
        transform: (dev.gyro.core.model.AiSubtitleOverlaySettings) -> dev.gyro.core.model.AiSubtitleOverlaySettings,
    ) {
        if (!appEdition.aiSubtitlesEnabled) return
        viewModelScope.launch {
            settingsDelegate.settingsRepository.updateAiSubtitleSettings { current ->
                current.copy(overlay = transform(current.overlay))
            }
        }
    }

    fun setAiSubtitleAnchorFraction(fraction: Float?) {
        updateAiSubtitleOverlay { it.copy(anchorFraction = fraction?.coerceIn(0f, 1f)) }
    }

    fun setAiSubtitleShowBilingual(show: Boolean) {
        if (!appEdition.aiSubtitlesEnabled) return
        viewModelScope.launch {
            settingsDelegate.settingsRepository.updateAiSubtitleSettings { it.copy(showBilingual = show) }
        }
    }

    suspend fun exportAiSubtitlesToExternalTrack(
        cacheDir: File,
        mediaTitle: String,
    ): Boolean {
        val srt = aiSubtitleController?.exportSrt(
            bilingual = settings.value.aiSubtitle.showBilingual,
        ).orEmpty()
        if (srt.isBlank()) return false

        val safeName = mediaTitle
            .trim()
            .ifBlank { "ai_subtitles" }
            .replace(Regex("""[\\/:*?"<>|]+"""), "_")
            .take(64)
        val outDir = File(cacheDir, "ai_subtitles").apply { mkdirs() }
        val tempFile = File(outDir, "$safeName.ai.srt")
        return try {
            tempFile.writeText(srt, Charsets.UTF_8)
            session.addExternalSubtitle(Uri.fromFile(tempFile))
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    sealed interface EmbeddedSubtitleExportResult {
        data class Success(val cueCount: Int) : EmbeddedSubtitleExportResult
        data object Failed : EmbeddedSubtitleExportResult
    }

    fun suggestEmbeddedSubtitleExportFilename(preferAss: Boolean): String {
        val snapshot = session.state.value
        val primaryTrack = snapshot.tracks.firstOrNull {
            it.type == TrackType.SUBTITLE && it.isSelected && !it.isExternal && it.subtitleKind != SubtitleTrackKind.BITMAP
        }
        val mediaTitle = _mediaInfo.value?.title?.takeIf { it.isNotBlank() }
            ?: snapshot.mediaTitle
        val ext = if (preferAss && primaryTrack?.subtitleKind == SubtitleTrackKind.TEXT_STYLED) {
            "ass"
        } else {
            "srt"
        }
        return buildEmbeddedSubtitleExportFilename(
            mediaTitle = mediaTitle,
            trackLang = primaryTrack?.lang,
            trackTitle = primaryTrack?.title,
            extension = ext,
        )
    }

    suspend fun exportEmbeddedSubtitleToUri(
        context: android.content.Context,
        targetUri: Uri,
        preferAss: Boolean,
    ): EmbeddedSubtitleExportResult {
        val startUri = session.currentUri.value ?: return EmbeddedSubtitleExportResult.Failed
        if (startUri.scheme?.lowercase() !in setOf(null, "file", "content")) {
            return EmbeddedSubtitleExportResult.Failed
        }
        val tracks = session.state.value.tracks
        val primaryTrack = tracks.firstOrNull {
            it.type == TrackType.SUBTITLE && it.isSelected && !it.isExternal && it.subtitleKind != SubtitleTrackKind.BITMAP
        } ?: return EmbeddedSubtitleExportResult.Failed

        val embeddedOrdinal = findEmbeddedTextSubtitleOrdinal(tracks, primaryTrack.id)
        if (embeddedOrdinal < 0) return EmbeddedSubtitleExportResult.Failed

        val ext = if (preferAss && primaryTrack.subtitleKind == SubtitleTrackKind.TEXT_STYLED) "ass" else "srt"
        val block: suspend () -> EmbeddedSubtitleExportResult = {
            writeExtractedSubtitleToUri(context, startUri, embeddedOrdinal, ext, targetUri)
        }
        return if (ioDispatcher != null) {
            kotlinx.coroutines.withContext(ioDispatcher) { block() }
        } else {
            block()
        }
    }

    private suspend fun writeExtractedSubtitleToUri(
        context: android.content.Context,
        startUri: Uri,
        embeddedOrdinal: Int,
        ext: String,
        targetUri: Uri,
    ): EmbeddedSubtitleExportResult {
        val exportDir = File(context.cacheDir, "sub_export").apply { mkdirs() }
        val tempFile = File(exportDir, "export_${System.currentTimeMillis()}.$ext")
        return try {
            val cueCount = session.extractSubtitleTrackToSrt(startUri, embeddedOrdinal, tempFile.absolutePath)
            if (cueCount <= 0 || !tempFile.isFile || tempFile.length() == 0L) {
                EmbeddedSubtitleExportResult.Failed
            } else {
                val copied = context.contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                    tempFile.inputStream().use { input -> input.copyTo(out) }
                    true
                } ?: false
                if (copied) EmbeddedSubtitleExportResult.Success(cueCount) else EmbeddedSubtitleExportResult.Failed
            }
        } catch (_: Throwable) {
            EmbeddedSubtitleExportResult.Failed
        } finally {
            runCatching { tempFile.delete() }
        }
    }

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
    fun downloadPlaylistItem(index: Int) {
        val repository = downloadRepository ?: return
        val item = session.playlist.items.value.getOrNull(index) ?: return
        if (!isDownloadablePlaybackItem(item)) return
        if (StreamUrlParser.isHlsPlaylistUrl(item.uriString)) {
            startHlsDownloadProbe(repository, item)
            return
        }
        viewModelScope.launch {
            val result = runCatching { enqueuePlaylistItemDownload(repository, item) }
            if (result.isSuccess) {
                _downloadEvents.send(PlayerDownloadEvent.Queued)
            } else {
                _downloadEvents.send(PlayerDownloadEvent.Failed)
            }
        }
    }

    fun dismissHlsDownloadPicker() {
        hlsProbeJob?.cancel()
        hlsProbeJob = null
        _hlsDownloadPicker.value = null
    }

    fun selectHlsDownloadVariant(variant: HlsResolvedVariant) {
        val repository = downloadRepository ?: return
        val item = _hlsDownloadPicker.value?.item ?: return
        _hlsDownloadPicker.value = null
        viewModelScope.launch {
            try {
                repository.enqueueHlsUrl(
                    url = item.uriString,
                    variantUrl = variant.variant.url,
                    displayName = item.displayName,
                    estimatedBytes = variant.estimatedBytes ?: -1L,
                    headers = item.httpHeaders,
                )
                _downloadEvents.send(PlayerDownloadEvent.Queued)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                _downloadEvents.send(PlayerDownloadEvent.Failed)
            }
        }
    }

    private fun startHlsDownloadProbe(repository: DownloadRepository, item: VideoMediaItem) {
        hlsProbeJob?.cancel()
        _hlsDownloadPicker.value = PlayerHlsDownloadPicker.Probing(item)
        hlsProbeJob = viewModelScope.launch {
            try {
                when (val probe = repository.probeHlsUrl(item.uriString, item.httpHeaders)) {
                    is HlsProbeResult.ReadySingle -> {
                        _hlsDownloadPicker.value = null
                        repository.enqueueHlsUrl(
                            url = item.uriString,
                            variantUrl = probe.targetUrl,
                            displayName = item.displayName,
                            estimatedBytes = probe.estimatedBytes ?: -1L,
                            headers = item.httpHeaders,
                        )
                        _downloadEvents.send(PlayerDownloadEvent.Queued)
                    }
                    is HlsProbeResult.ReadyMaster -> {
                        _hlsDownloadPicker.value = PlayerHlsDownloadPicker.Ready(item, probe.variants)
                    }
                    HlsProbeResult.LiveNotSupported -> {
                        _hlsDownloadPicker.value = null
                        _downloadEvents.send(PlayerDownloadEvent.LiveUnsupported)
                    }
                    is HlsProbeResult.UnsupportedEncryption -> {
                        _hlsDownloadPicker.value = null
                        _downloadEvents.send(PlayerDownloadEvent.UnsupportedEncryption(probe.method))
                    }
                    is HlsProbeResult.Failed -> {
                        _hlsDownloadPicker.value = null
                        _downloadEvents.send(PlayerDownloadEvent.ProbeFailed)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                _hlsDownloadPicker.value = null
                _downloadEvents.send(PlayerDownloadEvent.Failed)
            }
        }
    }

    fun downloadCurrentItem() = downloadPlaylistItem(session.playlist.currentIndex.value)

    private suspend fun enqueuePlaylistItemDownload(
        repository: DownloadRepository,
        item: VideoMediaItem,
    ) {
        val uri = item.uriString
        if (StreamUrlParser.isDirectFileDownloadUrl(uri)) {
            repository.enqueueUrl(
                url = uri,
                displayName = item.displayName,
                totalBytes = item.sizeBytes.takeIf { it > 0L } ?: -1L,
                headers = item.httpHeaders,
            )
            return
        }
        val type = RemoteUri.type(uri) ?: error("Unsupported playlist download URI")
        val sourceId = RemoteUri.sourceId(uri) ?: error("Missing remote source id")
        val path = RemoteUri.path(uri) ?: error("Missing remote path")
        require(VideoFileTypes.isPlayableVideo(path.substringAfterLast('/'))) {
            "Not a playable remote video"
        }
        repository.enqueue(
            sourceId = sourceId,
            sourceType = type,
            path = path,
            totalBytes = item.sizeBytes.takeIf { it > 0L } ?: -1L,
        )
    }

    fun togglePlayPause() = session.togglePlayPause()
    fun play() = session.play()
    fun pause() = session.pause()

    fun setScrubbing(active: Boolean) {
        aiSubtitleController?.setScrubbing(active)
    }

    fun seekTo(positionMs: Long) {
        session.seekTo(positionMs)
        aiSubtitleController?.onSeek(positionMs)
    }

    fun seekRelative(deltaMs: Long) {
        session.seekRelative(deltaMs)
        aiSubtitleController?.let { controller ->
            val targetMs = (session.timePosMs.value + deltaMs).coerceAtLeast(0L)
            controller.onSeek(targetMs)
        }
    }
    fun frameStep(forward: Boolean) = session.frameStep(forward)
    fun setSpeed(speed: Float) = session.setSpeed(speed)

    // ---- session 命令的 ViewModel 入口（UI 不再直接持有 session 引用） ----

    fun setHwdec(mode: HwdecMode) = session.setHwdec(mode)
    fun setResizeMode(mode: ResizeMode) = session.setResizeMode(mode)
    fun selectTrack(type: TrackType, id: Int) = session.selectTrack(type, id)
    fun selectSecondarySubtitle(id: Int) = session.selectSecondarySubtitle(id)
    fun selectEdition(id: Int) = session.selectEdition(id)
    fun seekToChapter(index: Int) {
        session.seekToChapter(index)
        aiSubtitleController?.let { controller ->
            val chapterTimeMs = playbackUiState.value.snapshot.chapters.getOrNull(index)?.timeMs
            if (chapterTimeMs != null) {
                controller.onSeek(chapterTimeMs)
            } else {
                controller.setScrubbing(true)
            }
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

    /**
     * 离开播放页时清理会话级临时控制。直接读会话权威值，不经过按订阅启停的 UI 投影。
     */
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

/**
 * 过滤切集瞬间的陈旧 READY 状态与尚无 track-list 的过渡帧，
 * 避免 AI 字幕会话在切集时被连续拆建多次。
 */
internal class AiSubtitlePlaybackGate {
    private var lastUri: String? = null
    private var readyUri: String? = null

    fun onUpdate(
        uri: String?,
        playbackState: PlaybackState,
        hasTracks: Boolean,
    ): Boolean {
        if (uri.isNullOrBlank() ||
            playbackState == PlaybackState.IDLE ||
            playbackState == PlaybackState.ERROR ||
            playbackState == PlaybackState.ENDED
        ) {
            readyUri = null
            lastUri = uri
            return false
        }

        if (uri != lastUri) {
            lastUri = uri
            readyUri = null
            return false
        }

        if (readyUri != uri && playbackState == PlaybackState.READY && hasTracks) {
            readyUri = uri
        }
        return readyUri != null && readyUri == uri
    }
}

sealed interface PlayerDownloadEvent {
    data object Queued : PlayerDownloadEvent
    data object LiveUnsupported : PlayerDownloadEvent
    data class UnsupportedEncryption(val method: String) : PlayerDownloadEvent
    data object ProbeFailed : PlayerDownloadEvent
    data object Failed : PlayerDownloadEvent
}

sealed interface PlayerHlsDownloadPicker {
    val item: VideoMediaItem

    data class Probing(override val item: VideoMediaItem) : PlayerHlsDownloadPicker
    data class Ready(
        override val item: VideoMediaItem,
        val variants: List<HlsResolvedVariant>,
    ) : PlayerHlsDownloadPicker
}

internal fun buildEmbeddedSubtitleExportFilename(
    mediaTitle: String,
    trackLang: String?,
    trackTitle: String?,
    extension: String,
): String {
    val sanitizedBase = SubtitleQueryParser.stripVideoExtension(mediaTitle)
        .replace(Regex("""[\\/:*?"<>|]+"""), "_")
        .trim()
        .ifBlank { "subtitle" }
        .take(64)
    val rawSuffix = trackLang?.trim()?.takeIf { it.isNotBlank() }?.lowercase()
        ?: trackTitle?.trim()?.takeIf { it.isNotBlank() }?.take(24)
    val sanitizedSuffix = rawSuffix
        ?.replace(Regex("""[\\/:*?"<>|]+"""), "_")
        ?.trim()
        ?.takeIf { it.isNotBlank() }
    val cleanExt = extension.trimStart('.').ifBlank { "srt" }
    return if (sanitizedSuffix != null) {
        "$sanitizedBase.$sanitizedSuffix.$cleanExt"
    } else {
        "$sanitizedBase.$cleanExt"
    }
}
