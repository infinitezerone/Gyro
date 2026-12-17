package dev.gyro.feature.player

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.CustomFolderRepository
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
import dev.gyro.core.domain.cast.CastController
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
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.OnlineSubtitleSearchResult
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.PlayerGestureConfig
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.model.SkipProfile
import dev.gyro.core.model.SkipRange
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject
import kotlin.math.abs

/**
 * UI state container and user event adapter for the Player screen.
 * Consumes solely the application-scoped [PlaybackSession] contract and repositories without
 * holding direct references to the underlying engine or owning playback lifecycle state machines.
 */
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
 * 做成顶层纯函数是为了让 3 档 × 4 结果的组合可以直接表驱动测试，不必构造 ViewModel。
 */
internal fun renderBackendNoticeOf(state: RenderBackendState): RenderBackendNotice {
    // 跨模块的 public 属性不能智能转换，先落到局部变量。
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

@HiltViewModel
class PlayerViewModel internal constructor(
    val session: PlaybackSession,
    private val settingsRepository: SettingsRepository,
    private val thumbnailRepository: ThumbnailRepository,
    private val screenshotRepository: ScreenshotRepository,
    private val subtitleRepository: SubtitleRepository,
    private val onlineSubtitleRepository: OnlineSubtitleRepository,
    private val customFolderRepository: CustomFolderRepository,
    private val subtitleFontRepository: SubtitleFontRepository,
    private val favoritesRepository: FavoritesRepository,
    engineCoreInfoProvider: EngineCoreInfoProvider = DefaultEngineCoreInfoProvider,
    private val playbackHistoryRepository: PlaybackHistoryRepository? = null,
    private val castController: CastController = NoOpCastController,
) : ViewModel() {

    @Inject
    constructor(
        session: PlaybackSession,
        settingsRepository: SettingsRepository,
        thumbnailRepository: ThumbnailRepository,
        screenshotRepository: ScreenshotRepository,
        subtitleRepository: SubtitleRepository,
        onlineSubtitleRepository: OnlineSubtitleRepository,
        customFolderRepository: CustomFolderRepository,
        subtitleFontRepository: SubtitleFontRepository,
        favoritesRepository: FavoritesRepository,
        playbackHistoryRepository: PlaybackHistoryRepository,
        engineCoreInfoProvider: EngineCoreInfoProvider,
        castController: CastController,
    ) : this(
        session,
        settingsRepository,
        thumbnailRepository,
        screenshotRepository,
        subtitleRepository,
        onlineSubtitleRepository,
        customFolderRepository,
        subtitleFontRepository,
        favoritesRepository,
        engineCoreInfoProvider,
        playbackHistoryRepository,
        castController,
    )

    val bundledMpvVersion: String = engineCoreInfoProvider.engineCoreInfo.value.mpvVersion

    val castDevices: StateFlow<List<CastDevice>> get() = castController.devices
    val isCastScanning: StateFlow<Boolean> get() = castController.isScanning
    val castSessionState: StateFlow<CastSessionState> get() = castController.sessionState

    fun startCastDiscovery() = castController.startDiscovery()
    fun stopCastDiscovery() = castController.stopDiscovery()
    fun castToDevice(device: CastDevice) = castController.castCurrentMedia(device)
    fun setCastVolume(volume: Int) = castController.setVolume(volume)
    fun toggleCastMute() = castController.toggleMute()
    fun disconnectCast(resumeLocal: Boolean = false) = castController.disconnect(resumeLocal)

    val state: StateFlow<PlaybackSnapshot> get() = session.state
    val diagnostics: StateFlow<PlaybackDiagnostics> get() = session.diagnostics

    val playlistProgress: StateFlow<Map<String, PlaybackProgress>> =
        (playbackHistoryRepository?.recentHistory ?: flowOf(emptyList()))
            .map { list -> list.associateBy { it.uriString } }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyMap(),
            )

    /**
     * 用户在失败卡片里确认：把持久化的渲染后端改成 gpu。
     *
     * 这里不抢先清空失败提示：清空必须由 native 的创建结果驱动（`RENDER_BACKEND` 事件）。
     * 抢清会在"卡片消失"与"画面恢复"之间留出空窗，露出被它压住的误报播放错误卡片。
     */
    fun switchRenderBackendToGpu() {
        viewModelScope.launch {
            settingsRepository.setRenderBackend(RenderBackendMode.GPU)
        }
    }
    val isPlaying: StateFlow<Boolean> get() = session.isPlaying
    val playbackState: StateFlow<PlaybackState> get() = session.playbackState
    val activeUri: StateFlow<Uri?> get() = session.currentUri
    val timePosMs: StateFlow<Long> get() = session.timePosMs
    val bufferedPosMs: StateFlow<Long> get() = session.bufferedPosMs
    val playlistManager: Playlist get() = session.playlist
    val playlistRepeatMode: StateFlow<PlaylistRepeatMode> get() = session.playlist.repeatMode
    val renderController: RenderController get() = session.render
    val failureReason: StateFlow<PlaybackFailureReason?> get() = session.failureReason
    val sleepTimerSecondsRemaining: StateFlow<Long> get() = session.sleepTimerSecondsRemaining
    val sleepTimerMode: StateFlow<SleepTimerMode> get() = session.sleepTimerMode
    val mpvConfOverriddenKeys: StateFlow<Set<String>> get() = session.tuning.mpvConfOverriddenKeys

    val settings: StateFlow<UserSettings> = settingsRepository.settings
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            settingsRepository.currentSettings ?: UserSettings(),
        )

    /** 渲染后端提示：唯一事实来自 [PlaybackSession.renderBackendState]，这里只做纯映射。 */
    val renderBackendNotice: StateFlow<RenderBackendNotice> = session.renderBackendState
        .map(::renderBackendNoticeOf)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            RenderBackendNotice.None,
        )

    val skipProfile: StateFlow<SkipProfile?> get() = session.skip.currentProfile
    val suppressedAutoSkipKinds: StateFlow<Set<dev.gyro.core.model.SkipSegmentKind>>
        get() = session.skip.suppressedAutoSkipKinds

    /** 保存一次标定，作用域固定为媒体所在文件夹。 */
    fun saveSkipCalibration(intro: SkipRange?, outro: SkipRange?) =
        session.skip.saveCalibration(intro, outro)

    fun clearSkipCalibration() = session.skip.clearCalibration()

    val subtitleFonts: StateFlow<List<SubtitleFont>> = subtitleFontRepository.fonts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val favoriteFolders: StateFlow<List<FavoriteNode>> =
        favoritesRepository.observeAll()
            .map { nodes -> nodes.filter { it.isFolder } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun addToCollection(
        uri: String,
        title: String,
        folderId: String,
        onAdded: (folderTitle: String) -> Unit = {},
    ) {
        viewModelScope.launch {
            favoritesRepository.addItem(parentId = folderId, targetUri = uri, title = title)
            val folderTitle = favoriteFolders.value.firstOrNull { it.id == folderId }?.title
                ?: favoritesRepository.getNode(folderId)?.title
                ?: ""
            onAdded(folderTitle)
        }
    }

    fun addToNewCollection(
        uri: String,
        title: String,
        folderName: String,
        onAdded: (folderTitle: String) -> Unit = {},
    ) {
        viewModelScope.launch {
            val folder = favoritesRepository.createFolder(null, folderName)
            favoritesRepository.addItem(parentId = folder.id, targetUri = uri, title = title)
            onAdded(folder.title)
        }
    }

    suspend fun importSubtitleFonts(uris: List<Uri>): SubtitleFontImportResult =
        subtitleFontRepository.importFonts(uris)

    val gestureConfig: StateFlow<PlayerGestureConfig> = settings
        .map { it.gestureConfig }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = settings.value.gestureConfig,
        )

    fun setBackgroundAudio(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setBackgroundAudio(enabled)
        }
    }

    fun setScreenshotIncludeSubtitles(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setScreenshotIncludeSubtitles(enabled)
        }
    }

    fun requestBackgroundPlayback() {
        session.requestOneShotBackgroundPlayback()
    }

    fun setDebandStrength(strength: DebandStrength) {
        session.video.setDebandStrength(strength)
        viewModelScope.launch {
            settingsRepository.setDebandStrength(strength)
        }
    }

    fun setDeinterlace(enabled: Boolean) {
        session.video.setDeinterlace(enabled)
        viewModelScope.launch {
            settingsRepository.setDeinterlace(enabled)
        }
    }

    fun setNightMode(enabled: Boolean) {
        session.audio.setNightMode(enabled)
        viewModelScope.launch {
            settingsRepository.setNightMode(enabled)
        }
    }

    fun setAudioPassthrough(enabled: Boolean) {
        session.audio.setAudioPassthrough(enabled)
        viewModelScope.launch {
            settingsRepository.setAudioPassthrough(enabled)
        }
    }

    fun setStereoDownmix(enabled: Boolean) {
        session.audio.setStereoDownmix(enabled)
        viewModelScope.launch {
            settingsRepository.setStereoDownmix(enabled)
        }
    }

    fun setAudioNormalizeDownmix(enabled: Boolean) {
        session.audio.setAudioNormalizeDownmix(enabled)
        viewModelScope.launch {
            settingsRepository.setAudioNormalizeDownmix(enabled)
        }
    }

    fun previewEqualizerGains(gainsDb: List<Double>) {
        session.audio.setEqualizerGains(gainsDb)
    }

    fun setEqualizerGains(gainsDb: List<Double>) {
        session.audio.setEqualizerGains(gainsDb)
        viewModelScope.launch {
            settingsRepository.setEqualizerGains(gainsDb)
        }
    }

    fun previewSubtitleScale(scale: Double) {
        session.tuning.setSubtitleScale(scale)
    }

    fun setSubtitleScale(scale: Double) {
        session.tuning.setSubtitleScale(scale)
        viewModelScope.launch {
            settingsRepository.setSubtitleScale(scale)
        }
    }

    fun previewSubtitlePosition(percent: Long) {
        session.tuning.setSubtitlePosition(percent)
    }

    fun setSubtitlePosition(percent: Long) {
        session.tuning.setSubtitlePosition(percent)
        viewModelScope.launch {
            settingsRepository.setSubtitlePositionPercent(percent)
        }
    }

    fun previewSecondarySubPosition(percent: Long) {
        session.tuning.setSecondarySubPosition(percent)
    }

    fun setSecondarySubPosition(percent: Long) {
        session.tuning.setSecondarySubPosition(percent)
        viewModelScope.launch {
            settingsRepository.setSecondarySubtitlePositionPercent(percent)
        }
    }

    fun setSubAssOverride(mode: SubAssOverrideMode) {
        session.tuning.setSubAssOverride(mode)
        viewModelScope.launch {
            settingsRepository.setSubAssOverride(mode)
        }
    }

    fun setSubtitleFontFamily(family: String) {
        // 热应用到当前文件（sub-reload），同时写入全局默认。
        session.tuning.setSubtitleFont(family)
        viewModelScope.launch {
            settingsRepository.setSubtitleFontFamily(family)
        }
    }

    fun setSubtitleCodepage(codepage: String) {
        session.tuning.setSubtitleCodepage(codepage)
        viewModelScope.launch {
            settingsRepository.setSubtitleCodepage(codepage)
        }
    }

    fun setSubtitleColor(colorHex: String) {
        session.tuning.setSubtitleColor(colorHex)
        viewModelScope.launch {
            settingsRepository.setSubtitleColor(colorHex)
        }
    }

    fun previewSubtitleBorderSize(size: Double) {
        session.tuning.setSubtitleBorderSize(size)
    }

    fun setSubtitleBorderSize(size: Double) {
        session.tuning.setSubtitleBorderSize(size)
        viewModelScope.launch {
            settingsRepository.setSubtitleBorderSize(size)
        }
    }

    fun setSubtitleBackColor(colorHex: String) {
        session.tuning.setSubtitleBackColor(colorHex)
        viewModelScope.launch {
            settingsRepository.setSubtitleBackColor(colorHex)
        }
    }

    fun applySubtitleStylePreset(preset: SubtitleStylePreset) {
        session.tuning.setSubtitleScale(preset.scale)
        session.tuning.setSubtitlePosition(preset.positionPercent)
        preset.colorHex.trim().takeIf { it.isNotEmpty() }?.let { session.tuning.setSubtitleColor(it) }
        session.tuning.setSubtitleBorderSize(preset.borderSize)
        preset.backColorHex.trim().takeIf { it.isNotEmpty() }?.let { session.tuning.setSubtitleBackColor(it) }
        viewModelScope.launch {
            settingsRepository.applySubtitleStylePreset(preset)
        }
    }

    fun setSkipIntroSeconds(seconds: Int) {
        viewModelScope.launch {
            settingsRepository.setSkipIntroSeconds(seconds)
        }
    }

    fun setSkipOutroSeconds(seconds: Int) {
        viewModelScope.launch {
            settingsRepository.setSkipOutroSeconds(seconds)
        }
    }

    fun setAutoSkipIntroOutro(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAutoSkipIntroOutro(enabled)
        }
    }

    fun saveSubtitleStylePreset(preset: SubtitleStylePreset) {
        viewModelScope.launch {
            settingsRepository.saveSubtitleStylePreset(preset)
        }
    }

    fun deleteSubtitleStylePreset(presetId: String) {
        viewModelScope.launch {
            settingsRepository.deleteSubtitleStylePreset(presetId)
        }
    }

    val events: SharedFlow<PlaybackSessionEvent> get() = session.events

    private val _mediaInfo = MutableStateFlow<MediaInfo?>(null)
    val mediaInfo: StateFlow<MediaInfo?> = _mediaInfo.asStateFlow()

    private val _customShaders = MutableStateFlow<List<File>>(emptyList())
    val customShaders: StateFlow<List<File>> = _customShaders.asStateFlow()

    private val _onlineSubtitleState = MutableStateFlow(OnlineSubtitleUiState())
    val onlineSubtitleState: StateFlow<OnlineSubtitleUiState> = _onlineSubtitleState.asStateFlow()
    private var onlineSearchJob: Job? = null
    private var onlineDownloadJob: Job? = null
    private var onlineSubtitleUri: Uri? = null

    val subtitleFolderCoverage: StateFlow<SubtitleFolderCoverage> = combine(
        session.currentUri,
        customFolderRepository.savedFolderUris,
    ) { uri, _ -> uri }
        .map { uri ->
            if (uri == null) SubtitleFolderCoverage(isCovered = true)
            else subtitleRepository.inspectSubtitleFolderCoverage(uri)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = SubtitleFolderCoverage(isCovered = true),
        )

    suspend fun authorizeSubtitleFolderAndLoad(treeUri: Uri): Int {
        if (!customFolderRepository.addFolder(treeUri)) return -1
        val uri = activeUri.value ?: return 0
        val subUris = subtitleRepository.findCompanionSubtitles(uri, state.value.mediaTitle)
        var loaded = 0
        for (subUri in subUris) {
            if (session.addExternalSubtitle(subUri)) {
                loaded++
            }
        }
        return loaded
    }

    private var initializedUri: Uri? = null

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

    fun onPipDismissed() {
        session.handlePipDismissed()
    }

    fun onUserExit() {
        initializedUri = null
        resetOnlineSubtitleState()
        session.endSession(SessionEndReason.USER_EXIT)
    }

    fun prepareOnlineSubtitleSearch() {
        val current = activeUri.value
        if (current != onlineSubtitleUri) {
            onlineSubtitleUri = current
            resetOnlineSubtitleState()
        }
    }

    fun searchOnlineSubtitles(query: String) {
        val trimmed = query.trim()
        onlineSearchJob?.cancel()
        if (trimmed.isBlank()) {
            _onlineSubtitleState.update {
                it.copy(
                    query = "",
                    isSearching = false,
                    results = emptyList(),
                    hasSearched = false,
                    errorMessage = null,
                    downloadFailed = false,
                )
            }
            return
        }
        onlineSubtitleUri = activeUri.value
        onlineSearchJob = viewModelScope.launch {
            _onlineSubtitleState.update {
                it.copy(
                    query = trimmed,
                    isSearching = true,
                    errorMessage = null,
                    downloadFailed = false,
                )
            }
            val effectiveTitle = _mediaInfo.value?.title?.takeIf { it.isNotBlank() }
                ?: state.value.mediaTitle.takeIf { it.isNotBlank() }
                ?: activeUri.value?.lastPathSegment
            when (
                val result = onlineSubtitleRepository.search(
                    query = trimmed,
                    mediaTitle = effectiveTitle,
                    mediaUri = activeUri.value?.toString(),
                )
            ) {
                is OnlineSubtitleSearchResult.Success -> {
                    _onlineSubtitleState.update {
                        it.copy(
                            isSearching = false,
                            results = result.items,
                            sourceStatuses = result.sourceStatuses,
                            hasSearched = true,
                            usedKeywordSearch = result.usedKeywordSearch,
                            noEnabledSources = false,
                            errorMessage = null,
                        )
                    }
                }
                is OnlineSubtitleSearchResult.Error -> {
                    _onlineSubtitleState.update {
                        it.copy(
                            isSearching = false,
                            results = emptyList(),
                            sourceStatuses = emptyList(),
                            hasSearched = true,
                            noEnabledSources = false,
                            errorMessage = result.message,
                        )
                    }
                }
                OnlineSubtitleSearchResult.NoEnabledSources -> {
                    _onlineSubtitleState.update {
                        it.copy(
                            isSearching = false,
                            results = emptyList(),
                            sourceStatuses = emptyList(),
                            hasSearched = true,
                            noEnabledSources = true,
                            errorMessage = null,
                        )
                    }
                }
            }
        }
    }

    fun downloadAndApplyOnlineSubtitle(item: OnlineSubtitleItem) {
        onlineDownloadJob?.cancel()
        val targetUri = activeUri.value
        onlineDownloadJob = viewModelScope.launch {
            _onlineSubtitleState.update {
                it.copy(
                    downloadingId = item.id,
                    downloadFailed = false,
                )
            }
            val effectiveTitle = _mediaInfo.value?.title?.takeIf { it.isNotBlank() }
                ?: state.value.mediaTitle.takeIf { it.isNotBlank() }
                ?: activeUri.value?.lastPathSegment
            val uri = onlineSubtitleRepository.downloadToCache(item, mediaTitle = effectiveTitle)
            if (activeUri.value != targetUri) {
                _onlineSubtitleState.update { it.copy(downloadingId = null) }
                return@launch
            }
            val applied = uri != null && session.addExternalSubtitle(uri)
            _onlineSubtitleState.update {
                it.copy(
                    downloadingId = null,
                    loadedId = if (applied) item.id else it.loadedId,
                    downloadFailed = !applied,
                )
            }
        }
    }

    fun resetOnlineSubtitleState() {
        onlineSearchJob?.cancel()
        onlineDownloadJob?.cancel()
        _onlineSubtitleState.value = OnlineSubtitleUiState()
    }

    fun openUri(
        uri: Uri,
        displayTitle: String? = null,
        initialWidth: Int = 0,
        initialHeight: Int = 0,
    ): Job? {
        disconnectCastIfUriChanged(uri)
        return session.load(
            PlaybackSource.UriItem(
                uri = uri,
                displayTitle = displayTitle,
                initialWidth = initialWidth,
                initialHeight = initialHeight,
            )
        )
    }

    fun playMediaItem(item: VideoMediaItem): Job? = openUri(
        uri = item.contentUri,
        displayTitle = item.displayName,
        initialWidth = item.width,
        initialHeight = item.height,
    )

    fun setPlaylistAndPlay(items: List<VideoMediaItem>, item: VideoMediaItem): Job? {
        disconnectCastIfUriChanged(item.contentUri)
        return session.load(PlaybackSource.FromPlaylist(playlist = items, targetItem = item))
    }

    fun setSingleAndPlay(uri: Uri, displayName: String? = null): Job? {
        disconnectCastIfUriChanged(uri)
        return session.load(PlaybackSource.Single(uri = uri, displayTitle = displayName))
    }

    fun playNext(): Boolean {
        if (castController.sessionState.value !is CastSessionState.Disconnected) {
            castController.disconnect(resumeLocal = false)
        }
        return session.navigate(PlaylistStep.Next)
    }

    fun playPrevious(): Boolean {
        if (castController.sessionState.value !is CastSessionState.Disconnected) {
            castController.disconnect(resumeLocal = false)
        }
        return session.navigate(PlaylistStep.Previous)
    }

    fun playAtIndex(
        index: Int,
        source: PlaybackTriggerSource = PlaybackTriggerSource.USER_PLAYLIST_CLICK,
    ): Boolean {
        if (castController.sessionState.value !is CastSessionState.Disconnected) {
            castController.disconnect(resumeLocal = false)
        }
        return session.navigate(PlaylistStep.AtIndex(index), triggerSource = source)
    }

    fun movePlaylistItem(fromIndex: Int, toIndex: Int): Boolean =
        session.queue.moveItem(fromIndex, toIndex)

    fun removePlaylistItem(index: Int): Boolean =
        session.queue.removeAt(index)

    fun togglePlayPause() {
        if (castController.sessionState.value is CastSessionState.Connected) {
            castController.togglePlayPause()
        } else {
            session.togglePlayPause()
        }
    }

    fun play() {
        if (castController.sessionState.value is CastSessionState.Connected) {
            castController.play()
        } else {
            session.play()
        }
    }

    fun pause() {
        if (castController.sessionState.value is CastSessionState.Connected) {
            castController.pause()
        } else {
            session.pause()
        }
    }

    fun seekTo(positionMs: Long) {
        if (castController.sessionState.value is CastSessionState.Connected) {
            castController.seekTo(positionMs)
        } else {
            session.seekTo(positionMs)
        }
    }

    fun seekRelative(deltaMs: Long) {
        if (castController.sessionState.value is CastSessionState.Connected) {
            castController.seekRelative(deltaMs)
        } else {
            session.seekRelative(deltaMs)
        }
    }

    private fun disconnectCastIfUriChanged(targetUri: Uri) {
        val current = castController.sessionState.value
        val activeCastUri = (current as? CastSessionState.Connected)?.mediaUri
        if (current !is CastSessionState.Disconnected && activeCastUri != targetUri.toString()) {
            castController.disconnect(resumeLocal = false)
        }
    }

    fun frameStep(forward: Boolean) = session.frameStep(forward)

    fun setSpeed(speed: Float) = session.setSpeed(speed)

    fun addExternalSubtitle(uri: Uri) {
        viewModelScope.launch {
            session.addExternalSubtitle(uri)
        }
    }

    fun addExternalAudioTrack(uri: Uri) {
        viewModelScope.launch {
            session.addExternalAudioTrack(uri)
        }
    }

    fun setVideoRotation(degrees: Int) = session.setVideoRotation(degrees)

    fun setVideoHFlip(enabled: Boolean) = session.setVideoHFlip(enabled)

    private var mediaInfoJob: Job? = null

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
        viewModelScope.launch {
            _customShaders.value = session.listCustomShaders()
        }
    }

    fun toggleCustomShaderFile(
        file: File,
        onAutoSwitchedToHwPlus: () -> Unit = {},
    ) {
        val wasActive = file.absolutePath in session.state.value.shaderState.activePaths
        session.toggleShader(file.absolutePath)
        if (!wasActive) {
            viewModelScope.launch {
                val requiresCopyBack = session.shaderRequiresCopyBack(file)
                if (requiresCopyBack && session.state.value.hwdecMode == HwdecMode.HARDWARE_DIRECT) {
                    session.setHwdec(HwdecMode.HARDWARE_COPY)
                    onAutoSwitchedToHwPlus()
                }
            }
        }
    }

    fun importCustomShaders(
        uris: List<Uri>,
        onAutoSwitchedToHwPlus: () -> Unit = {},
    ) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val imported = session.importCustomShaders(uris)
            refreshCustomShaders()
            val requiresCopyBack = imported.any { session.shaderRequiresCopyBack(it) }
            if (requiresCopyBack && session.state.value.hwdecMode == HwdecMode.HARDWARE_DIRECT) {
                session.setHwdec(HwdecMode.HARDWARE_COPY)
                onAutoSwitchedToHwPlus()
            }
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

    private var pendingPreciseSeekJob: Job? = null
    private var lastPreciseSeekTimestamp = 0L
    private var lastPreciseSeekPosMs = 0L
    private var lastPreciseSeekEventUptime = 0L

    /** Uri and position of the preview seek actually issued, for duplicate suppression. */
    private var lastIssuedSeek: Pair<Uri?, Long>? = null

    companion object {
        private const val FAST_SCROLL_VELOCITY_THRESHOLD = 4.0
        private const val POSTER_WIDTH = 720
        private const val POSTER_HEIGHT = 1280

        /**
         * Preview seek cadence while dragging the filmstrip or scrub bar. Slow enough for a network
         * seek to finish instead of being restarted mid-flight (mpv aborts the old seek when a new
         * one arrives, wasting the partially fetched range), fast enough that the preview feels
         * live; the seekable demuxer cache makes the small adjacent steps this cadence produces
         * free even on streams.
         */
        private const val SCRUB_SEEK_INTERVAL_MS = 150L

        /**
         * Trailing debounce after a fast fling: no seeks while the pointer is in transit, one seek
         * once it settles, so a network gesture costs one or two range fetches instead of dozens.
         */
        private const val SCRUB_FLING_DEBOUNCE_MS = 200L

        /** 同一帧的判定容差：30fps 每帧约 33ms，取 25ms 足以抹平两条路径的取整差。 */
        private const val SEEK_SAME_FRAME_TOLERANCE_MS = 25L

        private fun monotonicNowMs(): Long = System.nanoTime() / 1_000_000L
    }

    fun onPreciseSeek(positionMs: Long, isScrubbing: Boolean) {
        val now = monotonicNowMs()
        if (isScrubbing) {
            val timeDelta = (now - lastPreciseSeekEventUptime).coerceAtLeast(1L)
            val posDelta = abs(positionMs - lastPreciseSeekPosMs)
            val isFirstEvent = (now - lastPreciseSeekEventUptime) > 250L || lastPreciseSeekEventUptime == 0L
            val velocity = if (isFirstEvent) 0.0 else (posDelta.toDouble() / timeDelta.toDouble())

            lastPreciseSeekEventUptime = now
            lastPreciseSeekPosMs = positionMs

            if (velocity > FAST_SCROLL_VELOCITY_THRESHOLD) {
                pendingPreciseSeekJob?.cancel()
                pendingPreciseSeekJob = viewModelScope.launch {
                    delay(SCRUB_FLING_DEBOUNCE_MS)
                    lastPreciseSeekTimestamp = monotonicNowMs()
                    issueScrubSeek(positionMs)
                }
            } else {
                val elapsed = now - lastPreciseSeekTimestamp
                if (elapsed >= SCRUB_SEEK_INTERVAL_MS || lastPreciseSeekTimestamp == 0L) {
                    lastPreciseSeekTimestamp = now
                    pendingPreciseSeekJob?.cancel()
                    issueScrubSeek(positionMs)
                } else {
                    pendingPreciseSeekJob?.cancel()
                    pendingPreciseSeekJob = viewModelScope.launch {
                        delay(SCRUB_SEEK_INTERVAL_MS - elapsed)
                        lastPreciseSeekTimestamp = monotonicNowMs()
                        issueScrubSeek(positionMs)
                    }
                }
            }
        } else {
            pendingPreciseSeekJob?.cancel()
            lastPreciseSeekTimestamp = now
            lastPreciseSeekEventUptime = 0L
            lastPreciseSeekPosMs = positionMs
            issueScrubSeek(positionMs)
        }
    }

    /**
     * Issues the preview seek unless that frame is already on screen. A finger held still jitters
     * around the same step, and each duplicate would otherwise restart an in-flight network seek;
     * the release commit rides the same guard, since the last scrub seek already landed there.
     * Keyed by uri too, so a new file never inherits the previous file's suppression.
     *
     * 容差按“同一帧”算：时间轴抬手与胶卷停稳会对同一位置各自换算毫秒，差几毫秒也应视为同一次。
     */
    private fun issueScrubSeek(positionMs: Long) {
        val last = lastIssuedSeek
        if (last != null &&
            last.first == activeUri.value &&
            abs(last.second - positionMs) <= SEEK_SAME_FRAME_TOLERANCE_MS
        ) {
            return
        }
        lastIssuedSeek = activeUri.value to positionMs
        seekTo(positionMs)
    }

    suspend fun getFilmstripThumbnail(timeMs: Long): Bitmap? =
        thumbnailRepository.getThumbnail(activeUri.value, timeMs)

    /** False for network sources, where the filmstrip falls back to a time ruler. */
    fun canPreviewFrames(uri: Uri? = activeUri.value): Boolean =
        thumbnailRepository.canExtractFrames(uri)

    suspend fun loadPosterBitmap(uri: Uri): Bitmap? =
        thumbnailRepository.getArtwork(uri, POSTER_WIDTH, POSTER_HEIGHT)

    suspend fun saveScreenshot(bitmap: Bitmap, mediaTitle: String, positionMs: Long): Boolean =
        screenshotRepository.saveScreenshot(bitmap, mediaTitle, positionMs)

    private object NoOpCastController : CastController {
        override val devices: StateFlow<List<CastDevice>> = MutableStateFlow(emptyList())
        override val isScanning: StateFlow<Boolean> = MutableStateFlow(false)
        override val sessionState: StateFlow<CastSessionState> = MutableStateFlow(CastSessionState.Disconnected)
        override fun startDiscovery() = Unit
        override fun stopDiscovery() = Unit
        override fun castCurrentMedia(device: CastDevice) = Unit
        override fun castMedia(
            device: CastDevice,
            uri: String,
            title: String,
            startPositionMs: Long,
            httpHeaders: Map<String, String>,
            subtitlePath: String?,
        ) = Unit
        override fun play() = Unit
        override fun pause() = Unit
        override fun togglePlayPause() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun seekRelative(offsetMs: Long) = Unit
        override fun setVolume(volumePercent: Int) = Unit
        override fun toggleMute() = Unit
        override fun disconnect(resumeLocal: Boolean) = Unit
    }

    suspend fun captureNativeScreenshot(
        mediaTitle: String,
        positionMs: Long,
    ): Boolean {
        val bitmap = session.captureScreenshot(
            includeSubtitles = settings.value.screenshotIncludeSubtitles,
        ) ?: return false
        return try {
            screenshotRepository.saveScreenshot(
                bitmap = bitmap,
                mediaTitle = mediaTitle,
                positionMs = positionMs,
                format = Bitmap.CompressFormat.PNG,
                quality = 100,
            )
        } finally {
            bitmap.recycle()
        }
    }
}
