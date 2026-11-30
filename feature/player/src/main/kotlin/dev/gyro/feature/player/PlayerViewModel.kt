package dev.gyro.feature.player

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.OnlineSubtitleRepository
import dev.gyro.core.data.repository.ScreenshotRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SkipProfileRepository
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
import dev.gyro.core.model.GlslShader
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.OnlineSubtitleSearchResult
import dev.gyro.core.model.PlayerGestureConfig
import dev.gyro.core.model.SkipProfile
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipScopeKeys
import dev.gyro.core.model.SkipScopeLevel
import dev.gyro.core.model.SkipSource
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.SubtitleFontImportResult
import dev.gyro.core.model.SubtitleStylePreset
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.engine.api.controller.RenderController
import dev.gyro.engine.model.PlaybackDiagnostics
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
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
@HiltViewModel
class PlayerViewModel @Inject constructor(
    val session: PlaybackSession,
    private val settingsRepository: SettingsRepository,
    private val thumbnailRepository: ThumbnailRepository,
    private val screenshotRepository: ScreenshotRepository,
    private val subtitleRepository: SubtitleRepository,
    private val onlineSubtitleRepository: OnlineSubtitleRepository,
    private val customFolderRepository: CustomFolderRepository,
    private val subtitleFontRepository: SubtitleFontRepository,
    private val skipProfileRepository: SkipProfileRepository,
) : ViewModel() {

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
    val sleepTimerSecondsRemaining: StateFlow<Long> get() = session.sleepTimerSecondsRemaining

    val settings: StateFlow<UserSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserSettings())

    /**
     * 当前媒体的标定，随媒体切换解析一次。
     *
     * 只在换片时查库：时间轴判定每帧都要跑，不能让它带上一次 suspend 查询。
     * 查库失败或没有标定时为 null，由时间轴回落到章节与全局默认。
     */
    private val _skipProfile = MutableStateFlow<SkipProfile?>(null)
    val skipProfile: StateFlow<SkipProfile?> = _skipProfile.asStateFlow()

    init {
        viewModelScope.launch {
            session.currentUri
                .map { it?.toString().orEmpty() }
                .distinctUntilChanged()
                .collectLatest { uriString -> _skipProfile.value = loadSkipProfile(uriString) }
        }
    }

    private suspend fun loadSkipProfile(uriString: String): SkipProfile? {
        if (uriString.isBlank()) return null
        val (fileKey, seriesKey) = skipKeys(uriString)
        return skipProfileRepository.resolve(fileKey = fileKey, seriesKey = seriesKey)
    }

    /**
     * 保存一次标定。
     *
     * 作用域是排他的：写到剧集就删掉该文件的单集记录（反之亦然），否则更具体的旧记录会在下次
     * 解析时把刚保存的值盖回去。
     */
    fun saveSkipCalibration(scope: SkipScopeLevel, intro: SkipRange?, outro: SkipRange?) {
        val uriString = session.currentUri.value?.toString().orEmpty()
        if (uriString.isBlank()) return
        viewModelScope.launch {
            val (fileKey, seriesKey) = skipKeys(uriString)
            val target = if (scope == SkipScopeLevel.FILE) fileKey else seriesKey
            val other = if (scope == SkipScopeLevel.FILE) seriesKey else fileKey
            val profile = SkipProfile(
                scopeKey = target,
                level = scope,
                intro = intro?.takeIf { it.isValid },
                outro = outro?.takeIf { it.isValid },
                source = SkipSource.MANUAL,
                updatedAtEpochMs = System.currentTimeMillis(),
            )
            if (profile.hasAnyRange) {
                skipProfileRepository.save(profile)
                if (other != target) skipProfileRepository.delete(other)
                _skipProfile.value = profile
            } else {
                skipProfileRepository.delete(target)
                _skipProfile.value = if (other != target) loadSkipProfile(uriString) else null
            }
        }
    }

    fun clearSkipCalibration() {
        val uriString = session.currentUri.value?.toString().orEmpty()
        if (uriString.isBlank()) return
        viewModelScope.launch {
            val (fileKey, seriesKey) = skipKeys(uriString)
            skipProfileRepository.delete(fileKey)
            if (seriesKey != fileKey) skipProfileRepository.delete(seriesKey)
            _skipProfile.value = null
        }
    }

    private fun skipKeys(uriString: String): Pair<String, String> {
        val folderName = session.playlist.items.value
            .firstOrNull { it.uriString == uriString }?.folderName
            .orEmpty()
        return SkipScopeKeys.file(uriString) to SkipScopeKeys.series(uriString, folderName)
    }

    val subtitleFonts: StateFlow<List<SubtitleFont>> = subtitleFontRepository.fonts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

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
            when (val result = onlineSubtitleRepository.search(trimmed)) {
                is OnlineSubtitleSearchResult.Success -> {
                    _onlineSubtitleState.update {
                        it.copy(
                            isSearching = false,
                            results = result.items,
                            sourceStatuses = result.sourceStatuses,
                            hasSearched = true,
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
        onlineDownloadJob = viewModelScope.launch {
            _onlineSubtitleState.update {
                it.copy(
                    downloadingId = item.id,
                    downloadFailed = false,
                )
            }
            val uri = onlineSubtitleRepository.downloadToCache(item)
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

    fun togglePlayPause() = session.togglePlayPause()

    fun play() = session.play()

    fun pause() = session.pause()

    fun seekTo(positionMs: Long) = session.seekTo(positionMs)

    fun seekRelative(deltaMs: Long) = session.seekRelative(deltaMs)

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

    fun refreshMediaInfo(
        fallbackTitle: String = "",
        fallbackUri: String = "",
        fallbackSize: Long = 0L,
    ) {
        viewModelScope.launch {
            _mediaInfo.value = session.queryMediaInfo(
                fallbackTitle = fallbackTitle,
                fallbackUri = fallbackUri,
                fallbackSize = fallbackSize,
            )
        }
    }

    fun refreshCustomShaders() {
        viewModelScope.launch {
            _customShaders.value = session.listCustomShaders()
        }
    }

    fun setCustomShaderFile(file: File) =
        session.setShader(GlslShader.CUSTOM, file.absolutePath, file.nameWithoutExtension)

    fun setCustomShader(uri: Uri) {
        viewModelScope.launch {
            session.importAndSetCustomShader(uri)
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
     */
    private fun issueScrubSeek(positionMs: Long) {
        val issued = activeUri.value to positionMs
        if (issued == lastIssuedSeek) return
        lastIssuedSeek = issued
        session.seekTo(positionMs)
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
}
