package dev.gyro.feature.player

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.DanmakuRepository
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
import dev.gyro.core.domain.model.PlaybackFailureReason
import dev.gyro.core.domain.model.PlaybackSessionEvent
import dev.gyro.core.domain.model.PlaybackSource
import dev.gyro.core.domain.model.PlaybackTriggerSource
import dev.gyro.core.domain.model.PlaylistStep
import dev.gyro.core.domain.model.SessionEndReason
import dev.gyro.core.domain.model.contentUri
import dev.gyro.core.domain.session.PlaybackSession
import dev.gyro.core.domain.session.Playlist
import dev.gyro.core.domain.session.PlaylistRepeatMode
import dev.gyro.core.domain.session.SleepTimerMode
import dev.gyro.core.model.CastDevice
import dev.gyro.core.model.CastSessionState
import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.DanmakuDisplaySettings
import dev.gyro.core.model.DanmakuEpisodeCandidate
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.OnlineSubtitleItem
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
import dev.gyro.engine.api.controller.RenderController
import dev.gyro.engine.model.PlaybackDiagnostics
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.RenderBackendState
import dev.gyro.feature.player.component.sheet.OnlineSubtitleUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

/** 渲染后端相关的独立 UI 状态，不与播放错误状态合并。 */
sealed interface RenderBackendNotice {
    data object None : RenderBackendNotice

    /** 自动档回退为 gpu：起播提示一次。 */
    data object FellBack : RenderBackendNotice

    /**
     * 后端创建失败：任何档位失败都要透出，否则就是黑屏且没有任何提示。
     *
     * [canSwitchToGpu] 只在显式 gpu-next 失败时为真——自动档已经把 gpu 也试过了，gpu 档本身
     * 失败更是无从切换，此时给出"切换到 gpu"只会是无效操作。
     */
    data class Failed(
        val errorCode: Int,
        val canSwitchToGpu: Boolean,
    ) : RenderBackendNotice
}

/**
 * 后端快照 → 展示状态的纯映射。
 *
 * 失败优先于回退提示：回退成功时 [RenderBackendState.failure] 为 null，两者不会同时成立。
 */
internal fun renderBackendNoticeOf(state: RenderBackendState): RenderBackendNotice {
    val failure = state.failure
    return when {
        failure != null -> RenderBackendNotice.Failed(
            errorCode = failure.errorCode,
            canSwitchToGpu = failure.attempted == RenderBackendMode.GPU_NEXT,
        )
        state.fellBack -> RenderBackendNotice.FellBack
        else -> RenderBackendNotice.None
    }
}

/**
 * UI state container and user event adapter for the Player screen.
 * Consumes [PlaybackSession] and grouped UI delegates without holding direct references to the
 * underlying engine or owning low-level playback lifecycle state machines.
 */
@HiltViewModel
class PlayerViewModel @Inject constructor(
    val session: PlaybackSession,
    private val settingsDelegate: PlayerSettingsDelegate,
    private val libraryDelegate: PlayerLibraryDelegate,
    private val captureDelegate: PlayerCaptureDelegate,
    private val playbackHistoryRepository: PlaybackHistoryRepository? = null,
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
    )

    val bundledMpvVersion: String = settingsDelegate.bundledMpvVersion

    val castDevices: StateFlow<List<CastDevice>> get() = session.cast.devices
    val isCastScanning: StateFlow<Boolean> get() = session.cast.isScanning
    val castSessionState: StateFlow<CastSessionState> get() = session.cast.sessionState

    fun startCastDiscovery() = session.cast.startDiscovery()
    fun stopCastDiscovery() = session.cast.stopDiscovery()
    fun castToDevice(device: CastDevice) = session.cast.castCurrentMedia(device)
    fun setCastVolume(volume: Int) = session.cast.setVolume(volume)
    fun toggleCastMute() = session.cast.toggleMute()
    fun disconnectCast(resumeLocal: Boolean = false) = session.cast.disconnect(resumeLocal)

    val state: StateFlow<PlaybackSnapshot> get() = session.state
    val diagnostics: StateFlow<PlaybackDiagnostics> get() = session.diagnostics
    val isPlaying: StateFlow<Boolean> get() = session.isPlaying
    val playbackState: StateFlow<PlaybackState> get() = session.playbackState
    val activeUri: StateFlow<Uri?> get() = session.currentUri
    val timePosMs: StateFlow<Long> get() = session.timePosMs
    val bufferedPosMs: StateFlow<Long> get() = session.bufferedPosMs
    val playlistManager: Playlist get() = session.playlist
    val playlistRepeatMode: StateFlow<PlaylistRepeatMode> get() = session.playlist.repeatMode
    val renderController: RenderController get() = session.render
    val failureReason: StateFlow<PlaybackFailureReason?> get() = session.failureReason
    val events: SharedFlow<PlaybackSessionEvent> get() = session.events
    val sleepTimerSecondsRemaining: StateFlow<Long> get() = session.sleepTimerSecondsRemaining
    val sleepTimerMode: StateFlow<SleepTimerMode> get() = session.sleepTimerMode
    val mpvConfOverriddenKeys: StateFlow<Set<String>> get() = session.tuning.mpvConfOverriddenKeys
    val skipProfile: StateFlow<SkipProfile?> get() = session.skip.currentProfile
    val suppressedAutoSkipKinds: StateFlow<Set<SkipSegmentKind>> get() = session.skip.suppressedAutoSkipKinds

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

    /** 渲染后端提示：唯一事实来自 [PlaybackSession.renderBackendState]，这里只做纯映射。 */
    val renderBackendNotice: StateFlow<RenderBackendNotice> = session.renderBackendState
        .map(::renderBackendNoticeOf)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            RenderBackendNotice.None,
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
        activeUriProvider = { activeUri.value },
        effectiveTitleProvider = {
            _mediaInfo.value?.title?.takeIf { it.isNotBlank() }
                ?: state.value.mediaTitle.takeIf { it.isNotBlank() }
                ?: activeUri.value?.lastPathSegment
        },
        applySubtitle = session::addExternalSubtitle,
    )
    val onlineSubtitleState: StateFlow<OnlineSubtitleUiState> get() = onlineSubtitleCoordinator.state

    private val danmakuCoordinator = DanmakuCoordinator(
        repository = libraryDelegate.danmakuRepository,
        scope = viewModelScope,
        activeUriProvider = { activeUri.value },
        effectiveTitleProvider = {
            _mediaInfo.value?.title?.takeIf { it.isNotBlank() }
                ?: state.value.mediaTitle.takeIf { it.isNotBlank() }
                ?: activeUri.value?.lastPathSegment
        },
    )
    val danmakuState: StateFlow<DanmakuUiState> get() = danmakuCoordinator.state

    private val scrubSeekCoordinator = ScrubSeekCoordinator(
        scope = viewModelScope,
        activeUriProvider = { activeUri.value },
        issueSeek = ::seekTo,
    )

    private var initializedUri: Uri? = null
    private var mediaInfoJob: Job? = null

    /**
     * 用户在失败卡片里确认：把持久化的渲染后端改成 gpu。
     * 不抢先清空失败提示，由 native 的 `RENDER_BACKEND` 结果驱动恢复。
     */
    fun switchRenderBackendToGpu() = persistSetting { setRenderBackend(RenderBackendMode.GPU) }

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
            activeUri = activeUri.value,
            mediaTitle = state.value.mediaTitle,
            addExternalSubtitle = session::addExternalSubtitle,
        )

    fun initialize(uri: Uri?) {
        if (uri == null || (initializedUri == uri && session.currentUri.value == uri)) return
        initializedUri = uri
        val source = if (playlistManager.items.value.isEmpty()) {
            PlaybackSource.Single(uri = uri, skipIfAlreadyActive = true)
        } else {
            PlaybackSource.UriItem(uri = uri, skipIfAlreadyActive = true)
        }
        session.load(source)
    }

    fun onPipDismissed() = session.handlePipDismissed()

    fun onUserExit() {
        initializedUri = null
        scrubSeekCoordinator.reset()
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

    fun togglePlayPause() = session.togglePlayPause()
    fun play() = session.play()
    fun pause() = session.pause()
    fun seekTo(positionMs: Long) = session.seekTo(positionMs)
    fun seekRelative(deltaMs: Long) = session.seekRelative(deltaMs)
    fun frameStep(forward: Boolean) = session.frameStep(forward)
    fun setSpeed(speed: Float) = session.setSpeed(speed)

    fun addExternalSubtitle(uri: Uri) {
        viewModelScope.launch { session.addExternalSubtitle(uri) }
    }

    fun addExternalAudioTrack(uri: Uri) {
        viewModelScope.launch { session.addExternalAudioTrack(uri) }
    }

    fun syncDanmakuForMedia(uri: Uri?, enabled: Boolean, config: DanmakuConfig) =
        danmakuCoordinator.syncForMedia(uri, enabled, config)

    fun setDanmakuEnabled(enabled: Boolean) {
        persistSetting { setDanmakuEnabled(enabled) }
        if (enabled) {
            danmakuCoordinator.syncForMedia(
                uri = activeUri.value,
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
                danmakuCoordinator.syncForMedia(activeUri.value, enabled = true, config = config)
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

    fun refreshMediaInfo(
        fallbackTitle: String = "",
        fallbackUri: String = "",
        fallbackSize: Long = 0L,
    ) {
        mediaInfoJob?.cancel()
        val targetUri = activeUri.value
        mediaInfoJob = viewModelScope.launch {
            val info = session.queryMediaInfo(
                fallbackTitle = fallbackTitle,
                fallbackUri = fallbackUri,
                fallbackSize = fallbackSize,
            )
            if (activeUri.value == targetUri) {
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

    fun onPreciseSeek(positionMs: Long, isScrubbing: Boolean) =
        scrubSeekCoordinator.onPreciseSeek(positionMs, isScrubbing)

    suspend fun getFilmstripThumbnail(timeMs: Long): Bitmap? =
        captureDelegate.getFilmstripThumbnail(activeUri.value, timeMs)

    /** False for network sources, where the filmstrip falls back to a time ruler. */
    fun canPreviewFrames(uri: Uri? = activeUri.value): Boolean =
        captureDelegate.canPreviewFrames(uri)

    suspend fun loadPosterBitmap(uri: Uri): Bitmap? =
        captureDelegate.loadPosterBitmap(uri)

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
