package dev.gyro.feature.player

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import dev.gyro.core.domain.session.SleepTimerMode
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.SkipScopeKeys
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.engine.model.PlaybackDiagnostics
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.feature.player.component.sheet.OnlineSubtitleUiState
import dev.gyro.feature.player.component.sheet.PlayerChaptersSheet
import dev.gyro.feature.player.component.sheet.PlayerPlaylistSheet
import dev.gyro.feature.player.component.sheet.PlayerSettingsSheet
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState
import dev.gyro.feature.player.component.sheet.rememberSheetNavState

/**
 * 片头/片尾设定按剧集（所在文件夹）保存；识别不到文件夹标识的视频不参与标定，
 * 抽屉和逐帧画廊都要隐藏入口，因此判定只留这一处。
 */
internal fun isSkipCalibrationAvailable(
    activeUri: Uri?,
    playlist: List<VideoMediaItem>,
): Boolean {
    val uriString = activeUri?.toString().orEmpty()
    if (uriString.isBlank()) return false
    val item = playlist.firstOrNull { it.uriString == uriString }
    return SkipScopeKeys.series(
        uriString = uriString,
        folderName = item?.folderName.orEmpty(),
        folderKey = item?.folderKey,
    ) != null
}

/**
 * Modal tabbed settings / calibrator / playlist sheet host.
 *
 * Mounted while the sheet is opening, open, or animating shut via [AnchoredSheetScaffold], so
 * telemetry sampling and mpv diagnostics only tick while the sheet is actually on screen.
 */
@Composable
internal fun PlayerSheetsHost(
    tab: PlayerSheetRoute,
    visible: Boolean,
    isLandscape: Boolean,
    viewModel: PlayerViewModel,
    playerState: PlayerState,
    snapshot: PlaybackSnapshot,
    playlist: List<VideoMediaItem>,
    currentPlaylistIndex: Int,
    mediaTitle: String,
    activeUri: Uri?,
    telemetryState: PlayerTelemetryState,
    onImportCustomShader: () -> Unit,
    onAddExternalSubtitle: () -> Unit,
    onImportSubtitleFonts: () -> Unit = {},
    onGrantSubtitleFolder: () -> Unit = {},
    onAddExternalAudio: () -> Unit = {},
    onOpenFullSettings: () -> Unit,
    onOpenOnlineSubtitleSources: () -> Unit = onOpenFullSettings,
    onEnterPip: () -> Unit,
    onEnterBackgroundPlayback: () -> Unit = {},
    onCast: () -> Unit = {},
    onAddToCollection: () -> Unit = {},
    onOpenCustomSleepTimer: () -> Unit = {},
    onOpenGalleryMode: (GalleryRangeMode) -> Unit = {},
    onHidden: () -> Unit,
) {
    // 抽屉内部导航的唯一状态源：随抽屉实例创建，关闭后重新打开回到初始页。
    val resources = LocalResources.current
    val sheetNav = rememberSheetNavState(tab)
    val isPlaylistScene = tab == PlayerSheetRoute.PLAYLIST
    val isChaptersScene = tab == PlayerSheetRoute.CHAPTERS
    val isMediaInfoRoute = sheetNav.current == PlayerSheetRoute.STATS_INFO
    val isOnlineSubtitlesRoute = sheetNav.current == PlayerSheetRoute.ONLINE_SUBTITLES
    val isSubtitlesRoute = sheetNav.current == PlayerSheetRoute.SUBTITLES
    val isSettingsHubRoute = sheetNav.current == PlayerSheetRoute.SETTINGS_HUB
    val isSleepTimerRoute = sheetNav.current == PlayerSheetRoute.SLEEP_TIMER
    val isSubtitlesFontsRoute = isSubtitlesRoute
    val hasMpvConfBannerRoute = isSubtitlesRoute ||
        sheetNav.current == PlayerSheetRoute.VIDEO ||
        sheetNav.current == PlayerSheetRoute.AUDIO

    val timePosMs by if (isPlaylistScene || isChaptersScene) {
        viewModel.timePosMs.collectAsStateWithLifecycle()
    } else {
        remember { mutableLongStateOf(0L) }
    }
    val telemetry by if (isMediaInfoRoute) {
        viewModel.diagnostics.collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf(PlaybackDiagnostics()) }
    }
    val onlineSubtitleState by if (isOnlineSubtitlesRoute) {
        viewModel.onlineSubtitleState.collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf(OnlineSubtitleUiState()) }
    }
    val subtitleFonts by if (isSubtitlesFontsRoute) {
        viewModel.subtitleFonts.collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf(emptyList<SubtitleFont>()) }
    }
    val mpvConfOverriddenKeys by if (hasMpvConfBannerRoute) {
        viewModel.mpvConfOverriddenKeys.collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf(emptySet<String>()) }
    }
    val sleepTimerSec by if (isSettingsHubRoute || isSleepTimerRoute) {
        viewModel.sleepTimerSecondsRemaining.collectAsStateWithLifecycle()
    } else {
        remember { mutableLongStateOf(0L) }
    }
    val sleepTimerMode by if (isSettingsHubRoute || isSleepTimerRoute) {
        viewModel.sleepTimerMode.collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf<SleepTimerMode>(SleepTimerMode.Off) }
    }
    val playlistRepeatMode by viewModel.playlistRepeatMode.collectAsStateWithLifecycle()
    val mediaInfo by viewModel.mediaInfo.collectAsStateWithLifecycle()
    val customShaders by viewModel.customShaders.collectAsStateWithLifecycle()
    val liveSettings by viewModel.settings.collectAsStateWithLifecycle()
    val aiSubtitleState by viewModel.aiSubtitleState.collectAsStateWithLifecycle()
    val subtitleFolderCoverage by viewModel.subtitleFolderCoverage.collectAsStateWithLifecycle()
    val skipProfile by viewModel.skipProfile.collectAsStateWithLifecycle()
    val skipCalibrationAvailable = remember(activeUri, playlist) {
        isSkipCalibrationAvailable(activeUri, playlist)
    }

    LaunchedEffect(isMediaInfoRoute, activeUri, mediaTitle) {
        if (isMediaInfoRoute) {
            viewModel.refreshMediaInfo(
                fallbackTitle = mediaTitle,
                fallbackUri = activeUri?.toString() ?: "",
            )
        }
    }
    // 跳过片头/片尾的标定已迁到逐帧画廊：面板自己暂停播放，这里不再临时暂停。
    DisposableEffect(sheetNav) {
        playerState.sheetNav = sheetNav
        onDispose {
            if (playerState.sheetNav === sheetNav) playerState.sheetNav = null
        }
    }
    // 系统返回直接关闭整块播中抽屉（回看视频），不在二级页逐层回退。
    BackHandler(enabled = visible) {
        playerState.activeSheetTab = null
    }
    LaunchedEffect(sheetNav.current, snapshot.shaderState) {
        if (sheetNav.current == PlayerSheetRoute.VIDEO) {
            viewModel.refreshCustomShaders()
        }
    }

    val fps = telemetry.fps
    val droppedFrames = telemetry.droppedFrames
    val playlistProgress by viewModel.playlistProgress.collectAsStateWithLifecycle()
    val currentMediaInfo = mediaInfo ?: MediaInfo(
        title = mediaTitle,
        pathOrUri = activeUri?.toString() ?: "",
        durationMs = snapshot.durationMs,
        hwdecCurrent = snapshot.hwdecCurrent,
    )
    val sheetUiState = PlayerSheetUiState(
        playlist = playlist,
        currentPlaylistIndex = currentPlaylistIndex,
        playlistRepeatMode = playlistRepeatMode,
        abLoopASeconds = snapshot.abLoopASeconds,
        abLoopBSeconds = snapshot.abLoopBSeconds,
        playlistProgress = playlistProgress,
        chapters = snapshot.chapters,
        currentChapterIndex = snapshot.currentChapter,
        editions = snapshot.editions,
        currentTimePosMs = timePosMs,
        durationMs = snapshot.durationMs,
        tracks = snapshot.tracks,
        secondarySubId = snapshot.secondarySubId,
        statsOverlayEnabled = playerState.statsOverlayEnabled,
        backgroundAudio = liveSettings.backgroundAudio,
        screenshotIncludeSubtitles = liveSettings.screenshotIncludeSubtitles,
        currentResizeMode = snapshot.resizeMode,
        currentSpeed = snapshot.speed,
        subDelaySec = snapshot.subtitleDelaySec,
        secondarySubDelaySec = snapshot.secondarySubDelaySec,
        audioDelaySec = snapshot.audioDelaySec,
        subScale = snapshot.subtitleScale,
        subPos = snapshot.subtitlePositionPercent,
        secondarySubPos = snapshot.secondarySubPositionPercent,
        hwdec = snapshot.hwdecCurrent,
        hwdecMode = snapshot.hwdecMode,
        activeRenderBackend = snapshot.activeRenderBackend,
        mpvVersion = viewModel.bundledMpvVersion,
        fps = fps,
        droppedFrames = droppedFrames,
        decoderDroppedFrames = telemetry.decoderDroppedFrames,
        voDroppedFrames = telemetry.voDroppedFrames,
        avSyncSec = telemetry.avSyncSec,
        displayFps = telemetry.displayFps,
        estimatedDisplayFps = telemetry.estimatedDisplayFps,
        containerFps = telemetry.containerFps,
        videoBitrate = if (isMediaInfoRoute) telemetryState.liveVideoBitrate else 0L,
        bitrateHistory = if (isMediaInfoRoute) telemetryState.bitrateHistory.toList() else emptyList(),
        videoWidth = snapshot.videoDimensions.width,
        videoHeight = snapshot.videoDimensions.height,
        mediaInfo = currentMediaInfo,
        shaderState = snapshot.shaderState,
        customShaders = customShaders,
        debandStrength = snapshot.debandStrength,
        deinterlace = snapshot.deinterlace,
        brightness = snapshot.brightness,
        contrast = snapshot.contrast,
        saturation = snapshot.saturation,
        softwareVolume = snapshot.softwareVolume,
        nightMode = snapshot.nightMode,
        stereoDownmix = snapshot.stereoDownmix,
        audioNormalizeDownmix = snapshot.audioNormalizeDownmix,
        eqGainsDb = snapshot.equalizerGains,
        isHdr = snapshot.isHdr,
        hdrFormat = snapshot.hdrFormat,
        audioPassthrough = snapshot.audioPassthrough,
        sleepTimerSecondsRemaining = sleepTimerSec,
        sleepTimerMode = sleepTimerMode,
        subAssOverrideMode = snapshot.subAssOverrideMode,
        subCodepage = snapshot.subtitleCodepage,
        subColor = snapshot.subtitleColor,
        subBorderSize = snapshot.subtitleBorderSize,
        subBackColor = snapshot.subtitleBackColor,
        mpvConfOverriddenKeys = mpvConfOverriddenKeys,
        subtitleStylePresets = liveSettings.subtitleStylePresets,
        subtitleFonts = subtitleFonts,
        subtitleFontFamily = liveSettings.subtitleFontFamily,
        videoHFlip = snapshot.videoHFlip,
        isSubtitleFolderCovered = subtitleFolderCoverage.isCovered,
        onlineSubtitleState = onlineSubtitleState,
        skipIntroSeconds = liveSettings.skipIntroSeconds,
        skipOutroSeconds = liveSettings.skipOutroSeconds,
        autoSkipIntroOutro = liveSettings.autoSkipIntroOutro,
        skipProfile = skipProfile,
        skipCalibrationAvailable = skipCalibrationAvailable,
        aiSubtitleState = aiSubtitleState,
        aiSubtitleEnabled = liveSettings.aiSubtitle.enabled,
        aiSubtitleConfigured = liveSettings.aiSubtitle.backendKind == dev.gyro.core.model.AiSubtitleBackendKind.ON_DEVICE_LOCAL ||
            (liveSettings.aiSubtitle.asrApiKey.isNotBlank() &&
                liveSettings.aiSubtitle.asrBaseUrl.isNotBlank()),
    )

    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val sheetCallbacks = remember(
        viewModel,
        playerState,
        sheetNav,
        resources,
        coroutineScope,
        context,
        onImportCustomShader,
        onAddExternalSubtitle,
        onImportSubtitleFonts,
        onGrantSubtitleFolder,
        onAddExternalAudio,
        onOpenFullSettings,
        onOpenOnlineSubtitleSources,
        onEnterPip,
        onEnterBackgroundPlayback,
        onCast,
        onAddToCollection,
        onOpenCustomSleepTimer,
        onOpenGalleryMode,
    ) {
        createPlayerSheetCallbacks(
            viewModel = viewModel,
            playerState = playerState,
            onToggleAiSubtitle = viewModel::setAiSubtitleEnabled,
            onExportAiSubtitles = {
                coroutineScope.launch {
                    val hasCues = (viewModel.aiSubtitleState.value as? dev.gyro.core.model.AiSubtitleSessionState.Running)
                        ?.processedCuesCount
                        ?.let { it > 0 }
                        ?: false
                    if (!hasCues) {
                        playerState.showNotice(
                            resources.getString(dev.gyro.core.designsystem.R.string.ai_subtitle_export_empty),
                        )
                        return@launch
                    }
                    val ok = viewModel.exportAiSubtitlesToExternalTrack(
                        cacheDir = context.cacheDir,
                        mediaTitle = mediaTitle,
                    )
                    playerState.showNotice(
                        resources.getString(
                            if (ok) {
                                dev.gyro.core.designsystem.R.string.ai_subtitle_export_success
                            } else {
                                dev.gyro.core.designsystem.R.string.ai_subtitle_export_failed
                            },
                        ),
                    )
                }
            },
            onOpenOnlineSubtitleSearch = {
                viewModel.prepareOnlineSubtitleSearch()
                sheetNav.push(PlayerSheetRoute.ONLINE_SUBTITLES)
            },
            onImportCustomShader = onImportCustomShader,
            onAutoSwitchedToHwPlus = {
                playerState.showNotice(
                    resources.getString(dev.gyro.core.designsystem.R.string.shader_auto_switched_hw_plus),
                )
            },
            onAddExternalSubtitle = onAddExternalSubtitle,
            onImportSubtitleFonts = onImportSubtitleFonts,
            onGrantSubtitleFolder = onGrantSubtitleFolder,
            onAddExternalAudio = onAddExternalAudio,
            onOpenFullSettings = onOpenFullSettings,
            onOpenOnlineSubtitleSources = onOpenOnlineSubtitleSources,
            onEnterPip = onEnterPip,
            onEnterBackgroundPlayback = onEnterBackgroundPlayback,
            onCast = onCast,
            onAddToCollection = onAddToCollection,
            onOpenCustomSleepTimer = onOpenCustomSleepTimer,
            onOpenGalleryMode = onOpenGalleryMode,
        )
    }

    when {
        isPlaylistScene -> {
            PlayerPlaylistSheet(
                state = sheetUiState,
                callbacks = sheetCallbacks,
                isLandscape = isLandscape,
                visible = visible,
                onBindSheetMetricsProvider = playerState::bindSheetMetrics,
                onUnbindSheetMetricsProvider = playerState::unbindSheetMetrics,
                onSheetMotionActiveChanged = { playerState.isSheetMotionActive = it },
                onDismiss = {
                    playerState.activeSheetTab = null
                },
                onHidden = onHidden,
            )
        }
        isChaptersScene -> {
            PlayerChaptersSheet(
                state = sheetUiState,
                callbacks = sheetCallbacks,
                isLandscape = isLandscape,
                visible = visible,
                onBindSheetMetricsProvider = playerState::bindSheetMetrics,
                onUnbindSheetMetricsProvider = playerState::unbindSheetMetrics,
                onSheetMotionActiveChanged = { playerState.isSheetMotionActive = it },
                onDismiss = {
                    playerState.activeSheetTab = null
                },
                onHidden = onHidden,
            )
        }
        else -> {
            PlayerSettingsSheet(
                nav = sheetNav,
                visible = visible,
                isLandscape = isLandscape,
                state = sheetUiState,
                callbacks = sheetCallbacks,
                onBindSheetMetricsProvider = playerState::bindSheetMetrics,
                onUnbindSheetMetricsProvider = playerState::unbindSheetMetrics,
                onSheetMotionActiveChanged = { playerState.isSheetMotionActive = it },
                onDismiss = {
                    playerState.activeSheetTab = null
                },
                onHidden = onHidden,
            )
        }
    }
}

/**
 * Pure factory creating [PlayerSheetCallbacks] without Compose runtime dependency,
 * routing all sheet mutations through [PlayerViewModel].
 */
internal fun createPlayerSheetCallbacks(
    viewModel: PlayerViewModel,
    playerState: PlayerState,
    onToggleAiSubtitle: (Boolean) -> Unit = viewModel::setAiSubtitleEnabled,
    onExportAiSubtitles: () -> Unit = {},
    onOpenOnlineSubtitleSearch: () -> Unit = {},
    onImportCustomShader: () -> Unit = {},
    onAutoSwitchedToHwPlus: () -> Unit = {},
    onAddExternalSubtitle: () -> Unit = {},
    onImportSubtitleFonts: () -> Unit = {},
    onGrantSubtitleFolder: () -> Unit = {},
    onAddExternalAudio: () -> Unit = {},
    onOpenFullSettings: () -> Unit = {},
    onOpenOnlineSubtitleSources: () -> Unit = onOpenFullSettings,
    onEnterPip: () -> Unit = {},
    onEnterBackgroundPlayback: () -> Unit = {},
    onCast: () -> Unit = {},
    onAddToCollection: () -> Unit = {},
    onOpenCustomSleepTimer: () -> Unit = {},
    onOpenGalleryMode: (GalleryRangeMode) -> Unit = {},
): PlayerSheetCallbacks {
    val session = viewModel.session
    fun closeAndRun(action: () -> Unit): () -> Unit = {
        playerState.activeSheetTab = null
        action()
    }
    fun pauseCloseAndRun(action: () -> Unit): () -> Unit = {
        session.pause()
        playerState.activeSheetTab = null
        action()
    }
    return PlayerSheetCallbacks(
        onSelectPlaylistItem = { idx -> closeAndRun { viewModel.playAtIndex(idx) }() },
        onMovePlaylistItem = { from, to -> viewModel.movePlaylistItem(from, to) },
        onRemovePlaylistItem = { idx -> viewModel.removePlaylistItem(idx) },
        onSelectChapter = { idx -> closeAndRun { session.seekToChapter(idx) }() },
        onToggleCustomShaderFile = { file -> viewModel.toggleCustomShaderFile(file, onAutoSwitchedToHwPlus) },
        onClearShaders = { session.clearShaders() },
        onDeleteCustomShaderFile = viewModel::deleteCustomShaderFile,
        onImportCustomShader = onImportCustomShader,
        onSetDebandStrength = viewModel::setDebandStrength,
        onSetDeinterlace = viewModel::setDeinterlace,
        onSetBrightness = { value -> session.video.setBrightness(value) },
        onSetContrast = { value -> session.video.setContrast(value) },
        onSetSaturation = { value -> session.video.setSaturation(value) },
        onResetColors = { session.video.resetColors() },
        onSetSoftwareVolume = { gain -> session.audio.setSoftwareVolume(gain) },
        onSetNightMode = viewModel::setNightMode,
        onSetEqualizerGains = viewModel::setEqualizerGains,
        onPreviewEqualizerGains = viewModel::previewEqualizerGains,
        onSetStereoDownmix = viewModel::setStereoDownmix,
        onSetAudioNormalizeDownmix = viewModel::setAudioNormalizeDownmix,
        onSelectTrack = { type, id -> session.selectTrack(type, id) },
        onSelectResizeMode = { mode -> session.setResizeMode(mode) },
        onSelectSpeed = { sp -> session.setSpeed(sp) },
        onSetSubDelay = { delay -> session.tuning.setSubtitleDelay(delay) },
        onSetAudioDelay = { delay -> session.tuning.setAudioDelay(delay) },
        onSetSubScale = viewModel::setSubtitleScale,
        onPreviewSubScale = viewModel::previewSubtitleScale,
        onSetSubPos = viewModel::setSubtitlePosition,
        onPreviewSubPos = viewModel::previewSubtitlePosition,
        onSetHwdec = { mode -> session.setHwdec(mode) },
        onSelectEdition = { id -> session.selectEdition(id) },
        onToggleStatsOverlay = { playerState.statsOverlayEnabled = it },
        onToggleBackgroundAudio = { enabled -> viewModel.setBackgroundAudio(enabled) },
        onToggleScreenshotIncludeSubtitles = { enabled -> viewModel.setScreenshotIncludeSubtitles(enabled) },
        onAddExternalSubtitle = onAddExternalSubtitle,
        onImportSubtitleFonts = onImportSubtitleFonts,
        onGrantSubtitleFolder = onGrantSubtitleFolder,
        onToggleAudioPassthrough = viewModel::setAudioPassthrough,
        // 离开播放器前往设置页：先暂停，避免人不在播放语境里还在放声/耗电。
        onOpenFullSettings = pauseCloseAndRun(onOpenFullSettings),
        onOpenOnlineSubtitleSources = pauseCloseAndRun(onOpenOnlineSubtitleSources),
        // Close the sheet first: otherwise it is still open inside the floating window, which
        // makes the PiP preview a picture of the settings panel.
        onEnterPip = closeAndRun(onEnterPip),
        onEnterBackgroundPlayback = closeAndRun(onEnterBackgroundPlayback),
        onCast = closeAndRun(onCast),
        onAddToCollection = onAddToCollection,
        onSelectSecondarySubtitle = { id -> session.selectSecondarySubtitle(id) },
        onSetSecondarySubDelay = { delay -> session.tuning.setSecondarySubDelay(delay) },
        onPreviewSecondarySubPos = viewModel::previewSecondarySubPosition,
        onSetSecondarySubPos = viewModel::setSecondarySubPosition,
        onSetSubAssOverride = viewModel::setSubAssOverride,
        onSetSubCodepage = viewModel::setSubtitleCodepage,
        onSetSubtitleFontFamily = viewModel::setSubtitleFontFamily,
        onSetSubColor = viewModel::setSubtitleColor,
        onSetSubBorderSize = viewModel::setSubtitleBorderSize,
        onPreviewSubBorderSize = viewModel::previewSubtitleBorderSize,
        onSetSubBackColor = viewModel::setSubtitleBackColor,
        onApplySubtitleStylePreset = viewModel::applySubtitleStylePreset,
        onSaveSubtitleStylePreset = viewModel::saveSubtitleStylePreset,
        onDeleteSubtitleStylePreset = viewModel::deleteSubtitleStylePreset,
        onSetSleepTimer = { minutes -> session.setSleepTimer(minutes) },
        onSetSleepTimerEndOfEpisode = { session.setSleepTimerEndOfEpisode() },
        onOpenCustomSleepTimer = onOpenCustomSleepTimer,
        onSetPlaylistRepeatMode = { mode -> session.setPlaylistRepeatMode(mode) },
        onOpenGalleryMode = onOpenGalleryMode,
        onToggleVideoHFlip = { session.setVideoHFlip(!session.state.value.videoHFlip) },
        onAddExternalAudio = onAddExternalAudio,
        onOpenOnlineSubtitleSearch = onOpenOnlineSubtitleSearch,
        onSearchOnlineSubtitles = viewModel::searchOnlineSubtitles,
        onDownloadOnlineSubtitle = viewModel::downloadAndApplyOnlineSubtitle,
        onSetSkipIntroSeconds = viewModel::setSkipIntroSeconds,
        onSetSkipOutroSeconds = viewModel::setSkipOutroSeconds,
        onSetAutoSkipIntroOutro = viewModel::setAutoSkipIntroOutro,
        onToggleAiSubtitle = onToggleAiSubtitle,
        onExportAiSubtitles = onExportAiSubtitles,
    )
}
