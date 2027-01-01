package dev.gyro.feature.player.component.sheet

import androidx.compose.runtime.Stable
import dev.gyro.core.model.AiSubtitleOverlaySettings
import dev.gyro.core.model.AudioChannelMode
import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.DanmakuDisplaySettings
import dev.gyro.core.model.DanmakuEpisodeCandidate
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.OnlineSubtitleSourceStatus
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.SubtitleStylePreset
import dev.gyro.core.playback.session.PlaylistRepeatMode
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.TrackType
import dev.gyro.feature.player.GalleryRangeMode
import java.io.File

@Stable
data class OnlineSubtitleUiState(
    val query: String = "",
    val isSearching: Boolean = false,
    val results: List<OnlineSubtitleItem> = emptyList(),
    val sourceStatuses: List<OnlineSubtitleSourceStatus> = emptyList(),
    val hasSearched: Boolean = false,
    val usedKeywordSearch: Boolean = true,
    val noEnabledSources: Boolean = false,
    val downloadingId: String? = null,
    val loadedId: String? = null,
    val loadedItem: OnlineSubtitleItem? = null,
    val errorMessage: String? = null,
    val downloadFailed: Boolean = false,
    val downloadError: String? = null,
)

/**
 * All sheet callbacks (PlayerSheetCallbacks).
 * Built by PlayerScreen; panels report intents uniformly through it.
 */
@Stable
class PlayerSheetCallbacks(
    val onSelectPlaylistItem: (Int) -> Unit = {},
    val onMovePlaylistItem: (fromIndex: Int, toIndex: Int) -> Unit = { _, _ -> },
    val onRemovePlaylistItem: (index: Int) -> Unit = {},
    /** Non-null when direct HTTP playlist entries can be queued for offline download. */
    val onDownloadPlaylistItem: ((Int) -> Unit)? = null,
    val onDownloadCurrentVideo: (() -> Unit)? = null,
    val onSelectChapter: (Int) -> Unit = {},
    val onToggleCustomShaderFile: (File) -> Unit = {},
    val onClearShaders: () -> Unit = {},
    val onDeleteCustomShaderFile: (File) -> Unit = {},
    val onImportCustomShader: () -> Unit = {},
    val onSetDebandStrength: (DebandStrength) -> Unit = {},
    val onSetDeinterlace: (Boolean) -> Unit = {},
    val onSetBrightness: (Int) -> Unit = {},
    val onSetContrast: (Int) -> Unit = {},
    val onSetSaturation: (Int) -> Unit = {},
    val onResetColors: () -> Unit = {},
    val onSetSoftwareVolume: (Double) -> Unit = {},
    val onResetSoftwareGain: () -> Unit = {},
    val onSetNightMode: (Boolean) -> Unit = {},
    val onSetEqualizerGains: (List<Double>) -> Unit = {},
    val onPreviewEqualizerGains: (List<Double>) -> Unit = onSetEqualizerGains,
    val onSetStereoDownmix: (Boolean) -> Unit = {},
    val onSetAudioNormalizeDownmix: (Boolean) -> Unit = {},
    val onSetDialogueBoost: (Boolean) -> Unit = {},
    val onSetHeadphoneCrossfeed: (Boolean) -> Unit = {},
    val onSetAudioChannelMode: (AudioChannelMode) -> Unit = {},
    val onSelectTrack: (type: TrackType, id: Int) -> Unit = { _, _ -> },
    val onSelectResizeMode: (ResizeMode) -> Unit = {},
    val onSelectSpeed: (Float) -> Unit = {},
    val onSetSubDelay: (Double) -> Unit = {},
    val onSetAudioDelay: (Double) -> Unit = {},
    val onSetSubScale: (Double) -> Unit = {},
    val onPreviewSubScale: (Double) -> Unit = onSetSubScale,
    val onSetSubPos: (Long) -> Unit = {},
    val onPreviewSubPos: (Long) -> Unit = onSetSubPos,
    val onSetHwdec: (HwdecMode) -> Unit = {},
    val onSelectEdition: (Int) -> Unit = {},
    val onToggleStatsOverlay: (Boolean) -> Unit = {},
    val onToggleBackgroundAudio: (Boolean) -> Unit = {},
    val onScreenshot: () -> Unit = {},
    val onToggleScreenshotIncludeSubtitles: (Boolean) -> Unit = {},
    val onAddExternalSubtitle: () -> Unit = {},
    val onExportEmbeddedSubtitle: (preferAss: Boolean) -> Unit = {},
    val onImportSubtitleFonts: () -> Unit = {},
    val onGrantSubtitleFolder: () -> Unit = {},
    val onToggleAudioPassthrough: (Boolean) -> Unit = {},
    val onOpenFullSettings: () -> Unit = {},
    val onOpenOnlineSubtitleSources: () -> Unit = {},
    val onOpenAiSubtitleSettings: () -> Unit = {},
    val onEnterPip: () -> Unit = {},
    val onEnterBackgroundPlayback: () -> Unit = {},
    val onCast: () -> Unit = {},
    val onAddToCollection: () -> Unit = {},
    val onSelectSecondarySubtitle: (Int) -> Unit = {},
    val onSetSecondarySubDelay: (Double) -> Unit = {},
    val onPreviewSecondarySubPos: (Long) -> Unit = {},
    val onSetSecondarySubPos: (Long) -> Unit = {},
    val onSetSubAssOverride: (SubAssOverrideMode) -> Unit = {},
    val onSetSubCodepage: (String) -> Unit = {},
    val onSetSubtitleFontFamily: (String) -> Unit = {},
    val onSetSubColor: (String) -> Unit = {},
    val onSetSubBorderSize: (Double) -> Unit = {},
    val onPreviewSubBorderSize: (Double) -> Unit = onSetSubBorderSize,
    val onSetSubBackColor: (String) -> Unit = {},
    val onApplySubtitleStylePreset: (SubtitleStylePreset) -> Unit = {},
    val onSaveSubtitleStylePreset: (SubtitleStylePreset) -> Unit = {},
    val onDeleteSubtitleStylePreset: (String) -> Unit = {},
    val onSetSleepTimer: (Int) -> Unit = {},
    val onSetSleepTimerEndOfEpisode: () -> Unit = {},
    val onOpenCustomSleepTimer: () -> Unit = {},
    val onSetPlaylistRepeatMode: (PlaylistRepeatMode) -> Unit = {},
    /** Primary entries open the frame-by-frame gallery directly with the matching range type preselected. */
    val onOpenGalleryMode: (GalleryRangeMode) -> Unit = {},
    val onToggleVideoHFlip: () -> Unit = {},
    val onSetAmbientMode: (Boolean) -> Unit = {},
    val onAddExternalAudio: () -> Unit = {},
    val onOpenOnlineSubtitleSearch: () -> Unit = {},
    val onOpenAiSubtitlePanel: () -> Unit = {},
    val onSearchOnlineSubtitles: (String) -> Unit = {},
    val onDownloadOnlineSubtitle: (OnlineSubtitleItem) -> Unit = {},
    val onSetSkipIntroSeconds: (Int) -> Unit = {},
    val onSetSkipOutroSeconds: (Int) -> Unit = {},
    val onSetAutoSkipIntroOutro: (Boolean) -> Unit = {},
    val onToggleAiSubtitle: (Boolean) -> Unit = {},
    val onSetAiSubtitleOverlayVisible: (Boolean) -> Unit = {},
    val onSetAiSubtitleShowBilingual: (Boolean) -> Unit = {},
    val onUpdateAiSubtitleOverlay: ((AiSubtitleOverlaySettings) -> AiSubtitleOverlaySettings) -> Unit = {},
    val onExportAiSubtitles: () -> Unit = {},
    val onTranslateCurrentSubtitleTrack: () -> Unit = {},
    val onCancelTextSubtitleTranslation: () -> Unit = {},
    val onSetDanmakuEnabled: (Boolean) -> Unit = {},
    val onSetDanmakuConfig: (DanmakuConfig) -> Unit = {},
    val onUpdateDanmakuDisplay: ((DanmakuDisplaySettings) -> DanmakuDisplaySettings) -> Unit = {},
    val onSearchDanmaku: (String) -> Unit = {},
    val onSelectDanmakuCandidate: (DanmakuEpisodeCandidate) -> Unit = {},
    val onPickDanmakuXml: () -> Unit = {},
    val onSetDanmakuTimeOffset: (Long) -> Unit = {},
    val onAdjustDanmakuTimeOffset: (Long) -> Unit = {},
    val onResetDanmakuTimeOffset: () -> Unit = {},
    val onClearDanmakuBinding: () -> Unit = {},
)
