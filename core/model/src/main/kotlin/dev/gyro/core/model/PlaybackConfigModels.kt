package dev.gyro.core.model

/** Copy-back hardware decoding string key. */
const val HWDEC_HARDWARE_COPY = "mediacodec-copy"

/** Standard ten-band graphical equalizer centre frequencies in Hz (ISO octave centres). */
val EQUALIZER_BANDS: List<Double> = listOf(
    31.0, 62.0, 125.0, 250.0, 500.0,
    1000.0, 2000.0, 4000.0, 8000.0, 16000.0,
)

/** Maximum symmetrical boost/cut in dB per equalizer band. */
const val EQUALIZER_GAIN_LIMIT_DB: Double = 12.0

/** Audio output channel routing keys. */
const val AUDIO_CHANNEL_MODE_STEREO = "stereo"
const val AUDIO_CHANNEL_MODE_MONO = "mono"
const val AUDIO_CHANNEL_MODE_LEFT = "left"
const val AUDIO_CHANNEL_MODE_RIGHT = "right"

/**
 * Strongly typed audio channel routing mode applied in the playback filter graph.
 */
enum class AudioChannelMode(val persistedKey: String) {
    STEREO(AUDIO_CHANNEL_MODE_STEREO),
    MONO(AUDIO_CHANNEL_MODE_MONO),
    LEFT(AUDIO_CHANNEL_MODE_LEFT),
    RIGHT(AUDIO_CHANNEL_MODE_RIGHT);

    companion object {
        fun fromKey(raw: String): AudioChannelMode {
            val normalized = raw.trim().lowercase()
            return entries.firstOrNull { it.persistedKey == normalized } ?: STEREO
        }
    }
}

/** Minimum allowable duration between A and B points in seconds for A-B loop. */
const val MIN_AB_LOOP_DURATION_SECONDS: Double = 0.5

/**
 * Strongly typed video decoder preference / active mode, decoupling feature and domain
 * layers from backend-specific mpv strings such as `"mediacodec,mediacodec-copy"` or `"no"`.
 */
enum class HwdecMode(
    val persistedKey: String,
    val isHardware: Boolean,
) {
    /** Direct surface zero-copy hardware decode (with copy-back fallback configured by the engine). */
    HARDWARE_DIRECT(persistedKey = HWDEC_HARDWARE, isHardware = true),

    /** Hardware decode with frame copy-back to system memory for GLSL shaders and post-processing. */
    HARDWARE_COPY(persistedKey = HWDEC_HARDWARE_COPY, isHardware = true),

    /** Pure CPU software decoding. */
    SOFTWARE(persistedKey = HWDEC_SOFTWARE, isHardware = false);

    /**
     * The next cheaper mode down the ladder zero-copy → copy-back → software.
     *
     * This is the *only* place the decoding ladder is expressed: recovery policies ask for the
     * cheaper mode instead of hard-coding pairs, so adding a rung never means hunting for the
     * places that assumed three.
     */
    val nextCheaper: HwdecMode?
        get() = when (this) {
            HARDWARE_DIRECT -> HARDWARE_COPY
            HARDWARE_COPY -> SOFTWARE
            SOFTWARE -> null
        }

    companion object {
        /**
         * Parses a runtime decoder report (for example `"mediacodec"`, `"mediacodec,mediacodec-copy"`,
         * `"mediacodec-copy"`, `"no"`, `"none"`, or blank) into a typed [HwdecMode].
         *
         * Returns `null` when [raw] is blank so callers can distinguish an unreported state from
         * explicit software decoding.
         */
        fun fromRuntimeValue(raw: String): HwdecMode? {
            val normalized = raw.trim().lowercase()
            if (normalized.isEmpty()) return null
            // Examine the primary token before any fallback list (e.g. "mediacodec,mediacodec-copy").
            val primary = normalized.substringBefore(',').trim()
            return when {
                primary == "no" || primary == "none" || primary == "sw" || primary == "software" -> SOFTWARE
                primary.contains("copy") -> HARDWARE_COPY
                else -> HARDWARE_DIRECT
            }
        }

        /** Parses a persisted [UserSettings.defaultHwdec] value, defaulting to [HARDWARE_DIRECT]. */
        fun fromPreference(raw: String): HwdecMode = fromRuntimeValue(raw) ?: HARDWARE_DIRECT
    }
}

/** mpv `sub-ass-override` value: keep the ASS script's own styling untouched. */
const val SUB_ASS_OVERRIDE_RESPECT = "no"

/** mpv `sub-ass-override` value: apply only font scaling, keep script layout and effects. */
const val SUB_ASS_OVERRIDE_SCALE_ONLY = "scale"

/** mpv `sub-ass-override` value: override everything, including script positioning and effects. */
const val SUB_ASS_OVERRIDE_FORCE = "force"

/**
 * Strongly typed ASS native-style override level.
 *
 * Plain text tracks (subrip/mov_text) always follow mpv's `--sub-*` styling regardless of this
 * mode; the mode only decides how styled ASS/SSA scripts are treated. Bitmap tracks (PGS/VobSub)
 * are images and can never be restyled.
 */
enum class SubAssOverrideMode(val persistedKey: String) {
    RESPECT(SUB_ASS_OVERRIDE_RESPECT),
    SCALE_ONLY(SUB_ASS_OVERRIDE_SCALE_ONLY),
    FORCE(SUB_ASS_OVERRIDE_FORCE);

    companion object {
        fun fromKey(raw: String): SubAssOverrideMode {
            val normalized = raw.trim().lowercase()
            return entries.firstOrNull { it.persistedKey == normalized } ?: RESPECT
        }
    }
}

/**
 * Strongly typed HDR panel output transfer mode.
 */
enum class HdrOutputMode(val persistedKey: String) {
    AUTO(HDR_OUTPUT_AUTO),
    PQ(HDR_OUTPUT_PQ),
    HLG(HDR_OUTPUT_HLG),
    SDR(HDR_OUTPUT_SDR);

    companion object {
        fun fromKey(raw: String): HdrOutputMode {
            val normalized = raw.trim().lowercase()
            return entries.firstOrNull { it.persistedKey == normalized } ?: AUTO
        }
    }
}

/**
 * Strongly typed HDR-to-SDR / panel peak tone-mapping curve preset.
 */
enum class ToneMappingAlgorithm(val persistedKey: String) {
    AUTO(TONE_MAPPING_AUTO),
    SPLINE(TONE_MAPPING_SPLINE),
    BT_2390(TONE_MAPPING_BT2390),
    BT_2446A(TONE_MAPPING_BT2446A);

    companion object {
        fun fromKey(raw: String): ToneMappingAlgorithm {
            val normalized = raw.trim().lowercase()
            return entries.firstOrNull { it.persistedKey == normalized } ?: AUTO
        }
    }
}

/**
 * Strongly typed color gamut mapping algorithm (`gamut-mapping-mode`).
 */
enum class GamutMappingMode(val persistedKey: String) {
    AUTO(GAMUT_MAPPING_AUTO),
    PERCEPTUAL(GAMUT_MAPPING_PERCEPTUAL),
    RELATIVE(GAMUT_MAPPING_RELATIVE),
    CLIP(GAMUT_MAPPING_CLIP);

    companion object {
        fun fromKey(raw: String): GamutMappingMode {
            val normalized = raw.trim().lowercase()
            return entries.firstOrNull { it.persistedKey == normalized } ?: AUTO
        }
    }
}

/**
 * Debanding strength tier: off / light / medium / strong.
 * Each tier maps to a set of mpv deband parameters (radius/iterations/thresholds/grain);
 * medium equals the mpv defaults. The engine configurator and the live controller share this mapping so the two recipes do not drift.
 */
enum class DebandStrength(val persistedKey: String) {
    OFF("off"),
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high");

    // mpv --deband-range (1..64, default 16). Higher values search more gradients, lower values
    // smooth more aggressively, so the ladder trades broad coverage for punchier smoothing and
    // compensates the higher iteration count of HIGH with a smaller range (as mpv docs suggest).
    val range: Int
        get() = when (this) {
            LOW -> 24
            MEDIUM -> 16
            HIGH -> 12
            OFF -> 0
        }

    val iterations: Int
        get() = when (this) {
            LOW -> 1
            MEDIUM -> 1
            HIGH -> 2
            OFF -> 0
        }

    val thresholds: Int
        get() = when (this) {
            LOW -> 32
            MEDIUM -> 48
            HIGH -> 64
            OFF -> 0
        }

    val grain: Int
        get() = when (this) {
            LOW -> 16
            MEDIUM -> 32
            HIGH -> 48
            OFF -> 0
        }

    val enabled: Boolean
        get() = this != OFF

    companion object {
        fun fromKey(raw: String): DebandStrength =
            entries.firstOrNull { it.persistedKey == raw.trim().lowercase() } ?: OFF
    }
}

const val RENDER_BACKEND_GPU = "gpu"
const val RENDER_BACKEND_GPU_NEXT = "gpu-next"

/**
 * Screen orientation policy on entering and during playback:
 * - [SYSTEM]: follow system (enter in portrait, then follow gravity/orientation lock)
 * - [BY_VIDEO]: match the video aspect ratio (default; landscape video goes landscape, portrait stays portrait)
 * - [LANDSCAPE]: always play in sensor landscape (supports auto-flipping between both landscape orientations)
 */
enum class PlaybackOrientation(val persistedKey: String) {
    SYSTEM("system"),
    BY_VIDEO("by_video"),
    LANDSCAPE("landscape");

    companion object {
        fun fromKey(raw: String): PlaybackOrientation =
            entries.firstOrNull { it.persistedKey == raw.trim().lowercase() } ?: BY_VIDEO
    }
}

/**
 * libmpv VO rendering backend exposed by vo_libmpv.
 *
 * - [GPU]: classic OpenGL ES backend (default for Android 10 minSdk power/compatibility).
 * - [GPU_NEXT]: libplacebo-based OpenGL ES backend (offscreen blit when transform != identity).
 *
 * A selected backend never falls back automatically: a creation failure is surfaced and the
 * user can explicitly switch to gpu.
 */
enum class RenderBackendMode(
    val persistedKey: String,
    val nativeCode: Int,
) {
    GPU(RENDER_BACKEND_GPU, 0),
    GPU_NEXT(RENDER_BACKEND_GPU_NEXT, 1),
    ;

    companion object {
        /** Retired and unknown keys, including the old "auto" value, use the gpu default. */
        fun fromKey(raw: String): RenderBackendMode =
            entries.firstOrNull { it.persistedKey == raw.trim().lowercase() } ?: GPU

        fun fromNativeCode(code: Int): RenderBackendMode =
            entries.firstOrNull { it.nativeCode == code } ?: GPU
    }
}

/**
 * Build-time version and live backend metadata for the mpv playback core.
 */
data class EngineCoreInfo(
    val mpvVersion: String = "",
    val activeRenderBackend: RenderBackendMode = RenderBackendMode.GPU,
    val isNativeInitialized: Boolean = false,
    val rejectedMpvOptions: List<MpvRejectedOption> = emptyList(),
)

/**
 * Live audio passthrough negotiation state derived from active `AudioDeviceInfo` capabilities.
 */
data class AudioPassthroughStatus(
    val enabled: Boolean = false,
    val isSupported: Boolean = true,
    val negotiatedCodecs: List<String> = emptyList(),
    val outputDeviceName: String = "",
) {
    val spdifOptionValue: String
        get() = if (enabled && isSupported) negotiatedCodecs.joinToString(",") else ""
}

