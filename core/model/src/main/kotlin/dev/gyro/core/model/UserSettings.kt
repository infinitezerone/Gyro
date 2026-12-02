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
const val TONE_MAPPING_HABLE = "hable"
const val TONE_MAPPING_BT2446A = "bt.2446a"
const val TONE_MAPPING_BT2390 = "bt.2390"
const val TONE_MAPPING_MOBIUS = "mobius"
const val TONE_MAPPING_SPLINE = "spline"
const val TONE_MAPPING_REINHARD = "reinhard"

/** Video scaling / sampling filter presets. */
const val SCALE_SPLINE36 = "spline36"
const val SCALE_LANCZOS = "lanczos"
const val SCALE_BILINEAR = "bilinear"
const val SCALE_AUTO = "bilinear"
const val SCALE_OFF = "bilinear"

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
    val autoResume: Boolean = true,
    val autoPip: Boolean = true,
    val backgroundAudio: Boolean = false,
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
    val videoScale: String = SCALE_BILINEAR,
    val highQualityRendering: Boolean = false,
    val interpolation: Boolean = false,
    val audioPassthrough: Boolean = false,
    val stereoDownmix: Boolean = false,
    val equalizerGains: List<Double> = emptyList(),
    val preferredAudioLanguages: String = "",
    val subAutoLoad: Boolean = true,
    val preferredSubtitleLanguages: String = "",
    val subtitleScale: Double = 1.0,
    val subtitlePositionPercent: Long = 100L,
    val subAssOverride: Boolean = false,
    /**
     * Tri-state ASS override persisted key. Kept separate from the legacy [subAssOverride]
     * boolean: changing that field's type would break deserialization of existing data and
     * trip the corruption handler, resetting all settings. Empty string = not yet migrated,
     * derive from the legacy boolean.
     */
    val subAssOverrideMode: String = "",
    val subtitleCodepage: String = SUBTITLE_CODEPAGE_AUTO,
    val subtitleColor: String = SUBTITLE_COLOR_WHITE,
    val subtitleBorderSize: Double = SUBTITLE_BORDER_SIZE_DEFAULT,
    val subtitleBackColor: String = SUBTITLE_BACK_COLOR_TRANSPARENT,
    val deband: Boolean = false,
    val debandStrength: String = "",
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
    val hiddenFolders: Set<String> = emptySet(),
    val recentSearchQueries: List<String> = emptyList(),
    val onlineSubtitleSources: Map<String, OnlineSubtitleSourceConfig> = emptyMap(),
    val customOnlineSubtitleSources: List<CustomOnlineSubtitleSource> = emptyList(),
    val subtitleStylePresets: List<SubtitleStylePreset> = emptyList(),
) {
    val defaultHwdecMode: HwdecMode
        get() = HwdecMode.fromPreference(defaultHwdec)

    val hdrOutput: HdrOutputMode
        get() = HdrOutputMode.fromKey(hdrOutputMode)

    val toneMapping: ToneMappingAlgorithm
        get() = ToneMappingAlgorithm.fromKey(toneMappingAlgorithm)

    val videoScalePreset: VideoScale
        get() = VideoScale.fromKey(videoScale)

    /**
     * Effective ASS override level: prefers [subAssOverrideMode]; falls back to the legacy
     * boolean for data written before the tri-state field existed.
     */
    val subAssOverrideLevel: SubAssOverrideMode
        get() = if (subAssOverrideMode.isBlank()) {
            if (subAssOverride) SubAssOverrideMode.FORCE else SubAssOverrideMode.RESPECT
        } else {
            SubAssOverrideMode.fromKey(subAssOverrideMode)
        }

    /**
     * Effective deband strength: prefers [debandStrength]; falls back to the legacy boolean
     * for data written before the strength levels existed (on = mpv default strength).
     */
    val debandStrengthLevel: DebandStrength
        get() = if (debandStrength.isBlank()) {
            if (deband) DebandStrength.MEDIUM else DebandStrength.OFF
        } else {
            DebandStrength.fromKey(debandStrength)
        }
}
