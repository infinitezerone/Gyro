package dev.gyro.core.model

import kotlinx.serialization.Serializable

/** Hardware decoding. The engine appends the copy-back variant so an init failure is not fatal. */
const val HWDEC_HARDWARE = "mediacodec"

/** Software decoding, in mpv's own spelling. */
const val HWDEC_SOFTWARE = "no"

/** Automatically trigger physical HDR / 10-bit output on supported displays. */
const val HDR_OUTPUT_AUTO = "auto"

/** Force BT.2100 PQ transfer curve output (HDR10 standard). */
const val HDR_OUTPUT_PQ = "pq"

/** Force BT.2100 HLG transfer curve output (Broadcast HDR). */
const val HDR_OUTPUT_HLG = "hlg"

/** Force tone-mapping to SDR for eye-friendly, battery-saving viewing. */
const val HDR_OUTPUT_SDR = "sdr"

/** Tone-mapping algorithms for HDR to SDR / panel peak adaptation. */
const val TONE_MAPPING_AUTO = "auto"
const val TONE_MAPPING_BT2446A = "bt.2446a"
const val TONE_MAPPING_BT2390 = "bt.2390"
const val TONE_MAPPING_SPLINE = "spline"

/** Gamut-mapping modes applied after tone mapping (`gpu-next` / `libplacebo`). */
const val GAMUT_MAPPING_AUTO = "auto"
const val GAMUT_MAPPING_PERCEPTUAL = "perceptual"
const val GAMUT_MAPPING_RELATIVE = "relative"
const val GAMUT_MAPPING_CLIP = "clip"

/** Subtitle encoding & appearance defaults (mpv `#AARRGGBB` hex format). */
const val SUBTITLE_CODEPAGE_AUTO = "auto"
const val SUBTITLE_COLOR_WHITE = "#FFFFFFFF"
const val SUBTITLE_COLOR_YELLOW = "#FFFFE066"
const val SUBTITLE_COLOR_CYAN = "#FF8CE0FF"
const val SUBTITLE_COLOR_GREEN = "#FF9EF0A8"
const val SUBTITLE_BORDER_SIZE_DEFAULT = 2.5
const val SUBTITLE_BACK_COLOR_TRANSPARENT = "#00000000"
const val SUBTITLE_BACK_COLOR_SEMI = "#80000000"
const val SUBTITLE_BACK_COLOR_SOLID = "#CC000000"

@Serializable
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK;

    companion object {
        fun fromPreference(value: String): ThemeMode =
            runCatching { valueOf(value.uppercase()) }.getOrDefault(SYSTEM)
    }
}

@Serializable
data class UserSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val expressiveUi: Boolean = false,
    val autoResume: Boolean = true,
    val autoPip: Boolean = true,
    val playbackOrientation: String = "by_video",
    val backgroundAudio: Boolean = false,
    val screenshotIncludeSubtitles: Boolean = true,
    val seekStepSeconds: Int = 10, // 5, 10, 15, 30
    val defaultHwdec: String = HWDEC_HARDWARE, // HWDEC_HARDWARE, "mediacodec-copy", HWDEC_SOFTWARE
    val hdrOutputMode: String = HDR_OUTPUT_AUTO, // HDR_OUTPUT_AUTO, HDR_OUTPUT_PQ, HDR_OUTPUT_HLG, HDR_OUTPUT_SDR
    val toneMappingAlgorithm: String = TONE_MAPPING_AUTO,
    val gamutMappingMode: String = GAMUT_MAPPING_AUTO,
    val inverseToneMapping: Boolean = false,
    val highQualityRendering: Boolean = false,
    val ambientMode: Boolean = false,
    val interpolation: Boolean = false,
    val renderBackend: String = RENDER_BACKEND_GPU,
    val audioPassthrough: Boolean = false,
    val stereoDownmix: Boolean = false,
    val audioNormalizeDownmix: Boolean = false,
    val dialogueBoost: Boolean = false,
    val headphoneCrossfeed: Boolean = false,
    val audioChannelMode: String = AUDIO_CHANNEL_MODE_STEREO,
    val equalizerGains: List<Double> = emptyList(),
    val preferredAudioLanguages: String = "",
    val subAutoLoad: Boolean = true,
    val preferredSubtitleLanguages: String = "",
    val subtitleScale: Double = 1.0,
    val subtitlePositionPercent: Long = 100L,
    val secondarySubtitlePositionPercent: Long = 0L,
    val subAssOverrideMode: String = SUB_ASS_OVERRIDE_RESPECT,
    val subtitleCodepage: String = SUBTITLE_CODEPAGE_AUTO,
    val subtitleColor: String = SUBTITLE_COLOR_WHITE,
    val subtitleBorderSize: Double = SUBTITLE_BORDER_SIZE_DEFAULT,
    val subtitleBackColor: String = SUBTITLE_BACK_COLOR_TRANSPARENT,
    /** Subtitle font family name; an empty string follows the subtitle/system default (mpv's sub-font). */
    val subtitleFontFamily: String = "",
    val debandStrength: String = "off",
    val deinterlace: Boolean = false,
    val nightMode: Boolean = false,
    val gesturesEnabled: Boolean = true,
    val gestureConfig: PlayerGestureConfig = PlayerGestureConfig(),
    val skipIntroSeconds: Int = 0,
    val skipOutroSeconds: Int = 0,
    val autoSkipIntroOutro: Boolean = false,
    val playlistRepeatMode: String = "",
        /**
     * Identity of a hidden folder (`folderId`), not its directory name.
     *
     * Directory names can repeat; storing by name would hide another folder with the same name.
     */
    val hiddenFolders: Set<FolderId> = emptySet(),
    val recentSearchQueries: List<String> = emptyList(),
    val onlineSubtitleSources: Map<String, OnlineSubtitleSourceConfig> = emptyMap(),
    val customOnlineSubtitleSources: List<CustomOnlineSubtitleSource> = emptyList(),
    val subtitleStylePresets: List<SubtitleStylePreset> = emptyList(),
    val aiSubtitle: AiSubtitleSettings = AiSubtitleSettings(),
    val localFolderViewMode: String = VIEW_MODE_GRID,
    val localFolderSortOrder: String = "NAME_ASC",
    val folderDetailViewMode: String = VIEW_MODE_LIST,
    val folderDetailSortOrder: String = "DATE_MODIFIED_DESC",
    val networkSourceViewMode: String = VIEW_MODE_GRID,
    val networkSourceSortOrder: String = "NAME_ASC",
    val remoteBrowserViewMode: String = VIEW_MODE_LIST,
    val remoteBrowserSortOrder: String = "NAME_ASC",
    val playlistViewMode: String = VIEW_MODE_LIST,
    val playlistSortOrder: String = "CREATED_AT_DESC",
    val collectionDetailViewMode: String = VIEW_MODE_LIST,
    val collectionDetailSortOrder: String = "CREATED_AT_DESC",
    val subtitleFontsSortOrder: String = "NAME_ASC",
    val danmakuEnabled: Boolean = false,
    val danmakuConfig: DanmakuConfig = DanmakuConfig(),
    val danmakuDisplay: DanmakuDisplaySettings = DanmakuDisplaySettings(),
    val downloadWifiOnly: Boolean = false,
    val downloadAutoResume: Boolean = true,
    val downloadMaxConcurrentTasks: Int = DEFAULT_DOWNLOAD_MAX_CONCURRENT_TASKS,
    val downloadSpeedLimitKbps: Int = 0,
    val browserBottomAddressBar: Boolean = true,
    val browserImmersiveScrollHide: Boolean = false,
    val browserSearchEngine: String = "google",
    val browserDesktopModeByDefault: Boolean = false,
    val browserRestoreSession: Boolean = false,
    val browserAdBlockEnabled: Boolean = true,
    val browserBlockThirdPartyCookies: Boolean = true,
    val browserBlockMixedContent: Boolean = false,
    val browserAutoDarkening: Boolean = false,
    val browserInterceptDirectMedia: Boolean = true,
    val browserSnifferBlockedHosts: Set<String> = emptySet(),
    val verboseLogging: Boolean = false,
    val developerOptionsEnabled: Boolean = false,
) {
    val defaultHwdecMode: HwdecMode
        get() = HwdecMode.fromPreference(defaultHwdec)

    val hdrOutput: HdrOutputMode
        get() = HdrOutputMode.fromKey(hdrOutputMode)

    val toneMapping: ToneMappingAlgorithm
        get() = ToneMappingAlgorithm.fromKey(toneMappingAlgorithm)

    val gamutMapping: GamutMappingMode
        get() = GamutMappingMode.fromKey(gamutMappingMode)

    val subAssOverrideLevel: SubAssOverrideMode
        get() = SubAssOverrideMode.fromKey(subAssOverrideMode)

    val audioChannelModeValue: AudioChannelMode
        get() = AudioChannelMode.fromKey(audioChannelMode)

    val debandStrengthLevel: DebandStrength
        get() = DebandStrength.fromKey(debandStrength)

    val deband: Boolean
        get() = debandStrengthLevel.enabled

    val renderBackendMode: RenderBackendMode
        get() = RenderBackendMode.fromKey(renderBackend)

    val playbackOrientationMode: PlaybackOrientation
        get() = PlaybackOrientation.fromKey(playbackOrientation)

    companion object {
        const val VIEW_MODE_LIST = "LIST"
        const val VIEW_MODE_GRID = "GRID"
        const val DEFAULT_DOWNLOAD_MAX_CONCURRENT_TASKS = 3
        const val MIN_DOWNLOAD_CONCURRENT_TASKS = 1
        const val MAX_DOWNLOAD_CONCURRENT_TASKS = 5
    }
}
