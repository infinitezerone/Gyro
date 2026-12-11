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

/** Video scaling / sampling filter presets. */
const val SCALE_SPLINE36 = "spline36"
const val SCALE_LANCZOS = "lanczos"
const val SCALE_BILINEAR = "bilinear"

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
    val autoResume: Boolean = true,
    val autoPip: Boolean = true,
    val playbackOrientation: String = "system",
    val backgroundAudio: Boolean = false,
    val screenshotIncludeSubtitles: Boolean = true,
    val seekStepSeconds: Int = 10, // 5, 10, 15, 30
    val defaultHwdec: String = HWDEC_HARDWARE, // HWDEC_HARDWARE, "mediacodec-copy", HWDEC_SOFTWARE
    /**
     * `Build.FINGERPRINT` observed when hardware decoding wedged the native core on this device.
     *
     * Stored as a fingerprint rather than a boolean on purpose: flashing a new ROM can fix the
     * vendor decoder, and a stale "this device is broken" flag would then keep hardware decoding
     * off forever.
     */
    val hardwareDecodeWedgedOn: String = "",
    val hdrOutputMode: String = HDR_OUTPUT_AUTO, // HDR_OUTPUT_AUTO, HDR_OUTPUT_PQ, HDR_OUTPUT_HLG, HDR_OUTPUT_SDR
    val toneMappingAlgorithm: String = TONE_MAPPING_AUTO,
    val gamutMappingMode: String = GAMUT_MAPPING_AUTO,
    val inverseToneMapping: Boolean = false,
    val videoScale: String = SCALE_BILINEAR,
    val highQualityRendering: Boolean = false,
    val interpolation: Boolean = false,
    val renderBackend: String = RENDER_BACKEND_GPU,
    val audioPassthrough: Boolean = false,
    val stereoDownmix: Boolean = false,
    val audioNormalizeDownmix: Boolean = false,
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
    /** 字幕字体家族名；空串表示跟随字幕/系统默认（mpv 的 sub-font）。 */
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
     * 被隐藏的文件夹**身份**（`folderId`），不是目录名。
     *
     * 目录名可以重复，按名字存会把同名的另一个目录一起隐藏。
     */
    val hiddenFolders: Set<FolderId> = emptySet(),
    val recentSearchQueries: List<String> = emptyList(),
    val onlineSubtitleSources: Map<String, OnlineSubtitleSourceConfig> = emptyMap(),
    val customOnlineSubtitleSources: List<CustomOnlineSubtitleSource> = emptyList(),
    val subtitleStylePresets: List<SubtitleStylePreset> = emptyList(),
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
    /**
     * A2UI agent 端点（HTTP，返回 JSONL 消息流）。空串表示海报墙用本地生成的布局。
     *
     * 存的是完整 URL 而不是开关：同一个开关下换一个 agent 就能换一套布局，
     * 而且端点本来就是用户自己填的，没有"默认远端"这种东西。
     */
    val a2uiRemoteEndpoint: String = "",
    /**
     * 海报墙版式。null 表示用出厂版式（[PosterWallLayout.Default]），
     * 这样"从没改过"和"改回了默认值"在语义上不冲突。
     *
     * 存的是声明式配置而不是 A2UI 消息：配置要跨进程存活、要能被手改，
     * 而消息带 surface 生命周期，每次渲染重新编译即可。
     */
    val posterWallLayout: PosterWallLayout? = null,
    /**
     * 版式 agent 端点（POST，收发 JSON）。
     *
     * 和 [a2uiRemoteEndpoint] 是两条不同的链路，不要合并：
     * - 那个端点返回**A2UI 消息**，布局由远端完全接管，本地改不了；
     * - 这个端点只返回一份**版式配置**，落库后仍由本地编译器渲染，agent 挂了墙也还在。
     */
    val posterWallAgentEndpoint: String = "",
) {
    val defaultHwdecMode: HwdecMode
        get() = HwdecMode.fromPreference(defaultHwdec)

    val hdrOutput: HdrOutputMode
        get() = HdrOutputMode.fromKey(hdrOutputMode)

    val toneMapping: ToneMappingAlgorithm
        get() = ToneMappingAlgorithm.fromKey(toneMappingAlgorithm)

    val gamutMapping: GamutMappingMode
        get() = GamutMappingMode.fromKey(gamutMappingMode)

    val videoScalePreset: VideoScale
        get() = VideoScale.fromKey(videoScale)

    val subAssOverrideLevel: SubAssOverrideMode
        get() = SubAssOverrideMode.fromKey(subAssOverrideMode)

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
    }
}
