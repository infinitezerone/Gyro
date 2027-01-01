package dev.gyro.feature.player

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.model.GlslShaderState
import kotlinx.coroutines.launch
import dev.gyro.feature.player.component.sheet.PlayerChaptersSheet
import dev.gyro.feature.player.component.sheet.PlayerPlaylistSheet
import dev.gyro.feature.player.component.sheet.PlayerSettingsSheet
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import dev.gyro.feature.player.component.sheet.common.formatEditionDisplay
import dev.gyro.feature.player.component.sheet.rememberSheetNavState

/**
 * Modal tabbed settings / calibrator / playlist sheet host.
 *
 * Mounted while the sheet is opening, open, or animating shut via [AnchoredSheetScaffold], so
 * sheet-only projections only subscribe while the sheet is actually on screen.
 */
@Composable
internal fun PlayerSheetsHost(
    tab: PlayerSheetRoute,
    visible: Boolean,
    isLandscape: Boolean,
    viewModel: PlayerViewModel,
    playerState: PlayerState,
    mediaTitle: String,
    activeUri: Uri?,
    shaderState: GlslShaderState,
    onImportCustomShader: () -> Unit,
    onAddExternalSubtitle: () -> Unit,
    onExportEmbeddedSubtitle: (preferAss: Boolean) -> Unit = {},
    onImportSubtitleFonts: () -> Unit = {},
    onGrantSubtitleFolder: () -> Unit = {},
    onAddExternalAudio: () -> Unit = {},
    onPickDanmakuXml: () -> Unit = {},
    onOpenFullSettings: () -> Unit,
    onOpenOnlineSubtitleSources: () -> Unit = onOpenFullSettings,
    onOpenAiSubtitleSettings: () -> Unit = onOpenFullSettings,
    onEnterPip: () -> Unit,
    onEnterBackgroundPlayback: () -> Unit = {},
    onCast: () -> Unit = {},
    onScreenshot: () -> Unit = {},
    onAddToCollection: () -> Unit = {},
    onOpenCustomSleepTimer: () -> Unit = {},
    onOpenGalleryMode: (GalleryRangeMode) -> Unit = {},
    onHidden: () -> Unit,
) {
    // The single state source for sheet-internal navigation: created with the sheet instance; closing and reopening returns to the initial page.
    val resources = LocalResources.current
    val sheetNav = rememberSheetNavState(tab)
    val isPlaylistScene = tab == PlayerSheetRoute.PLAYLIST
    val isChaptersScene = tab == PlayerSheetRoute.CHAPTERS
    val isMediaInfoRoute = sheetNav.current == PlayerSheetRoute.STATS_INFO

    LaunchedEffect(isMediaInfoRoute, activeUri, mediaTitle) {
        if (isMediaInfoRoute) {
            viewModel.refreshMediaInfo(
                fallbackTitle = mediaTitle,
                fallbackUri = activeUri?.toString() ?: "",
            )
        }
    }
    // Intro/outro calibration moved to the frame-by-frame gallery: the panel pauses playback itself, so no temporary pause here.
    DisposableEffect(sheetNav) {
        playerState.sheetNav = sheetNav
        onDispose {
            if (playerState.sheetNav === sheetNav) playerState.sheetNav = null
        }
    }
    // System back closes the whole in-player sheet at once (back to the video), no step-by-step back through secondary pages.
    BackHandler(enabled = visible) {
        playerState.activeSheetTab = null
    }
    LaunchedEffect(sheetNav.current, shaderState) {
        if (sheetNav.current == PlayerSheetRoute.VIDEO) {
            viewModel.refreshCustomShaders()
        }
    }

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
        onExportEmbeddedSubtitle,
        onImportSubtitleFonts,
        onGrantSubtitleFolder,
        onAddExternalAudio,
        onPickDanmakuXml,
        onOpenFullSettings,
        onOpenOnlineSubtitleSources,
        onOpenAiSubtitleSettings,
        onEnterPip,
        onEnterBackgroundPlayback,
        onCast,
        onScreenshot,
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
            onOpenAiSubtitlePanel = {
                sheetNav.push(PlayerSheetRoute.AI_SUBTITLES)
            },
            onImportCustomShader = onImportCustomShader,
            onAutoSwitchedToHwPlus = {
                playerState.showNotice(
                    resources.getString(dev.gyro.core.designsystem.R.string.shader_auto_switched_hw_plus),
                )
            },
            onQualitySwitching = { label ->
                playerState.showNotice(
                    resources.getString(dev.gyro.core.designsystem.R.string.player_quality_switching_fmt, label),
                )
            },
            onAddExternalSubtitle = onAddExternalSubtitle,
            onExportEmbeddedSubtitle = onExportEmbeddedSubtitle,
            onImportSubtitleFonts = onImportSubtitleFonts,
            onGrantSubtitleFolder = onGrantSubtitleFolder,
            onAddExternalAudio = onAddExternalAudio,
            onPickDanmakuXml = onPickDanmakuXml,
            onOpenFullSettings = onOpenFullSettings,
            onOpenOnlineSubtitleSources = onOpenOnlineSubtitleSources,
            onOpenAiSubtitleSettings = onOpenAiSubtitleSettings,
            onEnterPip = onEnterPip,
            onEnterBackgroundPlayback = onEnterBackgroundPlayback,
            onCast = onCast,
            onScreenshot = onScreenshot,
            onAddToCollection = onAddToCollection,
            onOpenCustomSleepTimer = onOpenCustomSleepTimer,
            onOpenGalleryMode = onOpenGalleryMode,
        )
    }

    when {
        isPlaylistScene -> {
            val state by viewModel.sheetStates.playlist.collectAsStateWithLifecycle()
            state?.let {
                PlayerPlaylistSheet(
                    state = it,
                    callbacks = sheetCallbacks,
                    isLandscape = isLandscape,
                    visible = visible,
                    onBindSheetMetricsProvider = playerState::bindSheetMetrics,
                    onUnbindSheetMetricsProvider = playerState::unbindSheetMetrics,
                    onSheetMotionActiveChanged = { active -> playerState.setSheetMotionActive("playlist", active) },
                    onDismiss = {
                        playerState.activeSheetTab = null
                    },
                    onHidden = onHidden,
                )
            }
        }
        isChaptersScene -> {
            val state by viewModel.sheetStates.chapters.collectAsStateWithLifecycle()
            state?.let {
                PlayerChaptersSheet(
                    state = it,
                    callbacks = sheetCallbacks,
                    isLandscape = isLandscape,
                    visible = visible,
                    onBindSheetMetricsProvider = playerState::bindSheetMetrics,
                    onUnbindSheetMetricsProvider = playerState::unbindSheetMetrics,
                    onSheetMotionActiveChanged = { active -> playerState.setSheetMotionActive("chapters", active) },
                    onDismiss = {
                        playerState.activeSheetTab = null
                    },
                    onHidden = onHidden,
                )
            }
        }
        else -> {
            PlayerSettingsSheet(
                nav = sheetNav,
                panelStates = viewModel.sheetStates,
                callbacks = sheetCallbacks,
                statsOverlayEnabled = playerState.statsOverlayEnabled,
                visible = visible,
                isLandscape = isLandscape,
                onBindSheetMetricsProvider = playerState::bindSheetMetrics,
                onUnbindSheetMetricsProvider = playerState::unbindSheetMetrics,
                onSheetMotionActiveChanged = { active -> playerState.setSheetMotionActive("settings", active) },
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
    onSetAiSubtitleOverlayVisible: (Boolean) -> Unit = viewModel::setAiSubtitleOverlayVisible,
    onSetAiSubtitleShowBilingual: (Boolean) -> Unit = viewModel::setAiSubtitleShowBilingual,
    onUpdateAiSubtitleOverlay: ((dev.gyro.core.model.AiSubtitleOverlaySettings) -> dev.gyro.core.model.AiSubtitleOverlaySettings) -> Unit =
        viewModel::updateAiSubtitleOverlay,
    onExportAiSubtitles: () -> Unit = {},
    onOpenOnlineSubtitleSearch: () -> Unit = {},
    onOpenAiSubtitlePanel: () -> Unit = {},
    onImportCustomShader: () -> Unit = {},
    onAutoSwitchedToHwPlus: () -> Unit = {},
    onQualitySwitching: (String) -> Unit = {},
    onAddExternalSubtitle: () -> Unit = {},
    onExportEmbeddedSubtitle: (preferAss: Boolean) -> Unit = {},
    onImportSubtitleFonts: () -> Unit = {},
    onGrantSubtitleFolder: () -> Unit = {},
    onAddExternalAudio: () -> Unit = {},
    onPickDanmakuXml: () -> Unit = {},
    onOpenFullSettings: () -> Unit = {},
    onOpenOnlineSubtitleSources: () -> Unit = onOpenFullSettings,
    onOpenAiSubtitleSettings: () -> Unit = onOpenFullSettings,
    onEnterPip: () -> Unit = {},
    onEnterBackgroundPlayback: () -> Unit = {},
    onCast: () -> Unit = {},
    onScreenshot: () -> Unit = {},
    onAddToCollection: () -> Unit = {},
    onOpenCustomSleepTimer: () -> Unit = {},
    onOpenGalleryMode: (GalleryRangeMode) -> Unit = {},
): PlayerSheetCallbacks = PlayerSheetCallbacks(
        onSelectPlaylistItem = { idx -> closeSheetAndRun(playerState) { viewModel.playAtIndex(idx) }() },
        onMovePlaylistItem = { from, to -> viewModel.movePlaylistItem(from, to) },
        onRemovePlaylistItem = { idx -> viewModel.removePlaylistItem(idx) },
        onDownloadPlaylistItem = { idx -> viewModel.downloadPlaylistItem(idx) },
        onDownloadCurrentVideo = { viewModel.downloadCurrentItem() },
        onSelectChapter = { idx -> closeSheetAndRun(playerState) { viewModel.seekToChapter(idx) }() },
        onToggleCustomShaderFile = { file -> viewModel.toggleCustomShaderFile(file, onAutoSwitchedToHwPlus) },
        onClearShaders = { viewModel.clearShaders() },
        onDeleteCustomShaderFile = viewModel::deleteCustomShaderFile,
        onImportCustomShader = onImportCustomShader,
        onSetDebandStrength = viewModel::setDebandStrength,
        onSetDeinterlace = viewModel::setDeinterlace,
        onSetBrightness = viewModel::setBrightness, onSetContrast = viewModel::setContrast,
        onSetSaturation = viewModel::setSaturation, onResetColors = { viewModel.resetColors() },
        onSetSoftwareVolume = viewModel::setSoftwareVolume, onResetSoftwareGain = viewModel::resetSoftwareGain,
        onSetNightMode = viewModel::setNightMode,
        onSetEqualizerGains = viewModel::setEqualizerGains,
        onPreviewEqualizerGains = viewModel::previewEqualizerGains,
        onSetStereoDownmix = viewModel::setStereoDownmix,
        onSetAudioNormalizeDownmix = viewModel::setAudioNormalizeDownmix,
        onSetDialogueBoost = viewModel::setDialogueBoost,
        onSetHeadphoneCrossfeed = viewModel::setHeadphoneCrossfeed,
        onSetAudioChannelMode = viewModel::setAudioChannelMode,
        onSelectTrack = { type, id -> viewModel.selectTrack(type, id) },
        onSelectResizeMode = { mode -> viewModel.setResizeMode(mode) },
        onSelectSpeed = { sp -> viewModel.setSpeed(sp) },
        onSetSubDelay = viewModel::setSubtitleDelay,
        onSetAudioDelay = viewModel::setAudioDelay,
        onSetSubScale = viewModel::setSubtitleScale,
        onPreviewSubScale = viewModel::previewSubtitleScale,
        onSetSubPos = viewModel::setSubtitlePosition,
        onPreviewSubPos = viewModel::previewSubtitlePosition,
        onSetHwdec = { mode -> viewModel.setHwdec(mode) },
        onSelectEdition = { id -> selectEditionWithFeedback(viewModel, id, onQualitySwitching) },
        onToggleStatsOverlay = { playerState.statsOverlayEnabled = it },
        onToggleBackgroundAudio = viewModel::setBackgroundAudio,
        onScreenshot = closeSheetAndRun(playerState, onScreenshot),
        onToggleScreenshotIncludeSubtitles = viewModel::setScreenshotIncludeSubtitles,
        onAddExternalSubtitle = onAddExternalSubtitle,
        onExportEmbeddedSubtitle = onExportEmbeddedSubtitle,
        onImportSubtitleFonts = onImportSubtitleFonts,
        onGrantSubtitleFolder = onGrantSubtitleFolder,
        onToggleAudioPassthrough = viewModel::setAudioPassthrough,
        // Leaving the player for settings: pause first so audio does not keep playing (and draining battery) outside the playback context.
        onOpenFullSettings = pauseCloseSheetAndRun(viewModel, playerState, onOpenFullSettings),
        onOpenOnlineSubtitleSources = pauseCloseSheetAndRun(viewModel, playerState, onOpenOnlineSubtitleSources),
        onOpenAiSubtitleSettings = pauseCloseSheetAndRun(viewModel, playerState, onOpenAiSubtitleSettings),
        // Close the sheet first: otherwise it is still open inside the floating window, which
        // makes the PiP preview a picture of the settings panel.
        onEnterPip = closeSheetAndRun(playerState, onEnterPip),
        onEnterBackgroundPlayback = closeSheetAndRun(playerState, onEnterBackgroundPlayback),
        onCast = closeSheetAndRun(playerState, onCast),
        onAddToCollection = onAddToCollection,
        onSelectSecondarySubtitle = viewModel::selectSecondarySubtitle,
        onSetSecondarySubDelay = viewModel::setSecondarySubDelay,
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
        onSetSleepTimer = viewModel::setSleepTimer,
        onSetSleepTimerEndOfEpisode = viewModel::setSleepTimerEndOfEpisode,
        onOpenCustomSleepTimer = onOpenCustomSleepTimer,
        onSetPlaylistRepeatMode = viewModel::setPlaylistRepeatMode,
        onOpenGalleryMode = onOpenGalleryMode,
        onToggleVideoHFlip = viewModel::toggleVideoHFlip,
        onSetAmbientMode = viewModel::setAmbientMode,
        onAddExternalAudio = onAddExternalAudio,
        onOpenOnlineSubtitleSearch = onOpenOnlineSubtitleSearch,
        onOpenAiSubtitlePanel = onOpenAiSubtitlePanel,
        onSearchOnlineSubtitles = viewModel::searchOnlineSubtitles,
        onDownloadOnlineSubtitle = viewModel::downloadAndApplyOnlineSubtitle,
        onSetSkipIntroSeconds = viewModel::setSkipIntroSeconds,
        onSetSkipOutroSeconds = viewModel::setSkipOutroSeconds,
        onSetAutoSkipIntroOutro = viewModel::setAutoSkipIntroOutro,
        onSetDanmakuEnabled = viewModel::setDanmakuEnabled,
        onSetDanmakuConfig = viewModel::setDanmakuConfig,
        onUpdateDanmakuDisplay = viewModel::updateDanmakuDisplay,
        onSearchDanmaku = viewModel::searchDanmaku,
        onSelectDanmakuCandidate = viewModel::selectDanmakuCandidate,
        onPickDanmakuXml = onPickDanmakuXml,
        onSetDanmakuTimeOffset = viewModel::setDanmakuTimeOffset,
        onAdjustDanmakuTimeOffset = viewModel::adjustDanmakuTimeOffset,
        onResetDanmakuTimeOffset = viewModel::resetDanmakuTimeOffset,
        onClearDanmakuBinding = viewModel::clearDanmakuBinding,
        onToggleAiSubtitle = onToggleAiSubtitle,
        onSetAiSubtitleOverlayVisible = onSetAiSubtitleOverlayVisible,
        onSetAiSubtitleShowBilingual = onSetAiSubtitleShowBilingual,
        onUpdateAiSubtitleOverlay = onUpdateAiSubtitleOverlay,
        onExportAiSubtitles = onExportAiSubtitles,
        onTranslateCurrentSubtitleTrack = viewModel::translateSelectedSubtitleTrack,
        onCancelTextSubtitleTranslation = viewModel::cancelTextSubtitleTranslation,
)

private fun closeSheetAndRun(playerState: PlayerState, action: () -> Unit): () -> Unit = {
    playerState.activeSheetTab = null
    action()
}

private fun pauseCloseSheetAndRun(
    viewModel: PlayerViewModel,
    playerState: PlayerState,
    action: () -> Unit,
): () -> Unit = {
    viewModel.pause()
    playerState.activeSheetTab = null
    action()
}

private fun selectEditionWithFeedback(
    viewModel: PlayerViewModel,
    id: Int,
    onQualitySwitching: (String) -> Unit,
) {
    val target = viewModel.playbackUiState.value.snapshot.editions.firstOrNull { it.id == id }
    if (target?.isSelected != true) {
        viewModel.selectEdition(id)
        if (target != null) {
            onQualitySwitching(formatEditionDisplay(target).primaryLabel)
        }
    }
}
