package dev.gyro.engine.config

import dev.gyro.core.model.MpvConfig

/**
 * Strongly-typed definitions for core mpv options and properties managed by the Gyro engine.
 *
 * @property key The exact mpv option/property string key passed to the native bridge.
 * @property isHotApply If true, changes can be hot-applied at runtime via `setPropertyString`.
 * @property resetValue Explicit fallback value dispatched when a hot-apply option transitions from non-null to null.
 */
enum class MpvOption(
    val key: String,
    val isHotApply: Boolean = false,
    val resetValue: String? = null,
) {
    // Engine Invariants & Protected Pipeline Anchors
    VO("vo"),
    IDLE("idle"),
    WID("wid"),
    KEEP_OPEN("keep-open"),
    GPU_CONTEXT("gpu-context"),
    TLS_CA_FILE("tls-ca-file"),
    AO("ao"),
    VOLUME_MAX("volume-max"),
    GPU_API("gpu-api"),
    YTDL("ytdl"),

    // Audio Output & Clock Synchronization
    AAUDIO_PERFORMANCE_MODE("aaudio-performance-mode"),
    AUDIO_PITCH_CORRECTION("audio-pitch-correction"),
    AUDIO_BUFFER("audio-buffer"),
    AUDIO_NORMALIZE_DOWNMIX("audio-normalize-downmix", isHotApply = true),
    AF("af"),
    ALANG("alang", isHotApply = true),

    // Video Scaling, Tonemapping & Rendering
    FBO_FORMAT("fbo-format"),
    SCALE("scale", isHotApply = true),
    CSCALE("cscale", isHotApply = true),
    DSCALE("dscale", isHotApply = true),
    CORRECT_DOWNSCALING("correct-downscaling", isHotApply = true),
    LINEAR_DOWNSCALING("linear-downscaling", isHotApply = true),
    SIGMOID_UPSCALING("sigmoid-upscaling", isHotApply = true),
    DITHER_DEPTH("dither-depth"),
    DEBAND("deband", isHotApply = true),
    DEBAND_RADIUS("deband-radius", isHotApply = true),
    DEBAND_ITERATIONS("deband-iterations", isHotApply = true),
    DEBAND_THRESHOLD("deband-threshold", isHotApply = true),
    DEBAND_GRAIN("deband-grain", isHotApply = true),
    DEINTERLACE("deinterlace", isHotApply = true),
    TONE_MAPPING("tone-mapping", isHotApply = true),
    GAMUT_MAPPING_MODE("gamut-mapping-mode", isHotApply = true),
    INVERSE_TONE_MAPPING("inverse-tone-mapping", isHotApply = true),
    HDR_OUTPUT("hdr-output"),
    HDR_CAPABLE("hdr-capable"),
    HDR_COMPUTE_PEAK("hdr-compute-peak"),
    GPU_SHADER_CACHE_DIR("gpu-shader-cache-dir"),

    // Hardware Decoding & Dropped Frames Handling
    HWDEC("hwdec", isHotApply = true),
    HWDEC_CODECS("hwdec-codecs"),
    HWDEC_SOFTWARE_FALLBACK("hwdec-software-fallback"),
    FRAMEDROP("framedrop"),

    // Subtitles Discovery & Styling
    SUB_AUTO("sub-auto", isHotApply = true),
    SLANG("slang", isHotApply = true),
    SUB_SCALE("sub-scale", isHotApply = true),
    SUB_POS("sub-pos", isHotApply = true),
    SECONDARY_SUB_POS("secondary-sub-pos", isHotApply = true),
    SUB_FONT_PROVIDER("sub-font-provider"),
    SUB_FONTS_DIR("sub-fonts-dir"),
    SUB_FONT("sub-font", isHotApply = true, resetValue = ""),
    SUB_ASS_OVERRIDE("sub-ass-override", isHotApply = true),
    SUB_CODEPAGE("sub-codepage", isHotApply = true),
    SUB_COLOR("sub-color", isHotApply = true),
    SUB_BORDER_SIZE("sub-border-size", isHotApply = true),
    SUB_BACK_COLOR("sub-back-color", isHotApply = true),
    BLEND_SUBTITLES("blend-subtitles"),

    // Demuxer Cache & Readahead
    VIDEO_SYNC("video-sync"),
    DEMUXER_MAX_BYTES("demuxer-max-bytes"),
    DEMUXER_MAX_BACK_BYTES("demuxer-max-back-bytes"),
    DEMUXER_READAHEAD_SECS("demuxer-readahead-secs"),
    DEMUXER_SEEKABLE_CACHE("demuxer-seekable-cache"),

    // Network, Timeout & Playback State Continuity
    NETWORK_TIMEOUT("network-timeout"),
    CURL_MAX_RETRIES("curl-max-retries"),
    STREAM_LAVF_O("stream-lavf-o"),
    CACHE_PAUSE_WAIT("cache-pause-wait"),
    USER_AGENT("user-agent"),
    RESET_ON_NEXT_FILE("reset-on-next-file");

    /** True if user `mpv.conf` entries are forbidden from overriding this invariant. */
    val isProtected: Boolean
        get() = key in MpvConfig.PROTECTED_KEYS

    companion object {
        /** Keys forbidden from being overridden by user mpv.conf entries. */
        val PROTECTED_KEYS: Set<String> get() = MpvConfig.PROTECTED_KEYS

        /** Hot-apply options with declarative reset metadata. */
        val HOT_APPLY_OPTIONS: List<MpvOption> = entries.filter { it.isHotApply }

        /** Keys supported for hot-reloading at runtime via setPropertyString. */
        val HOT_APPLY_KEYS: List<String> = HOT_APPLY_OPTIONS.map { it.key }
    }
}
