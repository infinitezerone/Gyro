package dev.gyro.engine.config

import android.os.Build
import dev.gyro.core.model.HWDEC_HARDWARE
import dev.gyro.core.model.HdrOutputMode
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.ToneMappingAlgorithm
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoScale
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.trace.EngineLog
import java.util.concurrent.atomic.AtomicReference

/**
 * Idiomatic declarative configuration pipeline for libmpv.
 *
 * Merges mpv options across 5 distinct priority layers:
 * 1. Static baseline defaults
 * 2. GUI dynamic derived defaults
 * 3. User explicit mpv.conf (protected keys dropped)
 * 4. GUI enforced overrides
 * 5. Engine lifecycle & hardware invariants
 */
class MpvOptionConfigurator(
    private val tlsCaFile: String? = null,
    private val shaderCacheDir: String? = null,
    private val subFontsDir: String? = null,
) {

    companion object {
        private const val TAG = "MpvOptionConfigurator"

        /** Backward-compatible export of protected option keys. */
        val PROTECTED_OPTION_KEYS: Set<String> get() = MpvOption.PROTECTED_KEYS

        private val STATIC_DEFAULTS: Map<MpvOption, String> = mapOf(
            MpvOption.AUDIO_PITCH_CORRECTION to "yes",
            MpvOption.AUDIO_BUFFER to "0.1",
            MpvOption.AF to "scaletempo2",
            MpvOption.VIDEO_SYNC to "audio",
            MpvOption.DEMUXER_MAX_BYTES to "${8 * 1024 * 1024}",
            MpvOption.DEMUXER_MAX_BACK_BYTES to "${4 * 1024 * 1024}",
            MpvOption.DEMUXER_READAHEAD_SECS to "10",
            MpvOption.DEMUXER_SEEKABLE_CACHE to "yes",
            MpvOption.RESET_ON_NEXT_FILE to "sub-delay,audio-delay,speed,ab-loop-a,ab-loop-b",
            MpvOption.HDR_COMPUTE_PEAK to "no",
            MpvOption.SUB_FONT_PROVIDER to "auto",
            MpvOption.BLEND_SUBTITLES to "no",
            MpvOption.NETWORK_TIMEOUT to "15",
            MpvOption.STREAM_LAVF_O to "reconnect=1,reconnect_streamed=1,reconnect_delay_max=5",
            MpvOption.CACHE_PAUSE_WAIT to "2",
            MpvOption.USER_AGENT to "GyroPlayer/1.0 (Android; Linux)"
        )
    }

    data class State(
        val userOptions: Map<String, String> = emptyMap(),
        val settings: UserSettings = UserSettings(),
        val isDefaultsOnly: Boolean = true
    ) {
        val isExplicit: Boolean get() = userOptions.isNotEmpty() || settings != UserSettings()
    }

    private val _state = AtomicReference(State())
    val currentState: State get() = _state.get()

    /**
     * Pure expression: calculates effective mpv options by merging 5 layers into an immutable Map.
     */
    fun resolveEffectiveOptions(
        userOptions: Map<String, String> = currentState.userOptions,
        settings: UserSettings = currentState.settings,
        zeroCopySafe: Boolean = true,
    ): Map<String, String> = buildMap {
        val hq = settings.highQualityRendering

        // Layer 1: Baseline Static Defaults
        STATIC_DEFAULTS.forEach { (option, value) -> put(option, value) }

        // Layer 2: GUI Dynamic Derived Defaults (user mpv.conf can override)
        put(MpvOption.SCALE, settings.scaleFilter)
        put(MpvOption.CSCALE, settings.cscaleFilter)
        put(MpvOption.DSCALE, if (hq) "mitchell" else "bilinear")
        put(MpvOption.CORRECT_DOWNSCALING, hq.asMpv())
        put(MpvOption.LINEAR_DOWNSCALING, hq.asMpv())
        put(MpvOption.SIGMOID_UPSCALING, hq.asMpv())
        put(MpvOption.DITHER_DEPTH, "auto")
        put(MpvOption.TONE_MAPPING, settings.effectiveToneMapping)
        put(MpvOption.DEBAND, settings.deband.asMpv())
        put(MpvOption.DEBAND_RADIUS, settings.debandStrengthLevel.radius.toString())
        put(MpvOption.DEBAND_ITERATIONS, settings.debandStrengthLevel.iterations.toString())
        put(MpvOption.DEBAND_THRESHOLDS, settings.debandStrengthLevel.thresholds.toString())
        put(MpvOption.DEBAND_GRAIN, settings.debandStrengthLevel.grain.toString())
        put(MpvOption.ALANG, settings.preferredAudioLanguages.trim())
        put(MpvOption.SLANG, settings.preferredSubtitleLanguages.trim())
        put(MpvOption.SUB_SCALE, (Math.round(settings.subtitleScale * 100.0) / 100.0).coerceIn(0.5, 3.0).toString())
        put(MpvOption.SUB_POS, settings.subtitlePositionPercent.coerceIn(0L, 100L).toString())
        put(MpvOption.SUB_ASS_OVERRIDE, settings.subAssOverrideLevel.persistedKey)
        put(MpvOption.SUB_CODEPAGE, settings.subtitleCodepage.trim().ifBlank { SUBTITLE_CODEPAGE_AUTO })
        put(MpvOption.SUB_COLOR, settings.subtitleColor.trim().ifBlank { SUBTITLE_COLOR_WHITE })
        put(
            MpvOption.SUB_BORDER_SIZE,
            (Math.round(settings.subtitleBorderSize * 10.0) / 10.0).coerceIn(0.0, 6.0).toString()
        )
        put(
            MpvOption.SUB_BACK_COLOR,
            settings.subtitleBackColor.trim().ifBlank { SUBTITLE_BACK_COLOR_TRANSPARENT }
        )
        shaderCacheDir?.let { put(MpvOption.GPU_SHADER_CACHE_DIR, it) }
        subFontsDir?.let { put(MpvOption.SUB_FONTS_DIR, it) }

        // Layer 3: User Explicit mpv.conf (overrides Layers 1 & 2; drops protected keys)
        putAll(userOptions.filterSanitized())

        // Layer 4: GUI Enforced Overrides (user UI choices win over mpv.conf)
        put(MpvOption.HWDEC, settings.resolvedHwdec(zeroCopySafe))
        put(MpvOption.HWDEC_CODECS, "h264,hevc,mpeg4,mpeg2video,mpeg1video,vc1,vp8,vp9,av1")
        put(MpvOption.HWDEC_SOFTWARE_FALLBACK, "5")
        put(MpvOption.FRAMEDROP, "vo")
        put(MpvOption.SUB_AUTO, settings.subAuto)

        // Layer 5: Engine Lifecycle & Hardware Pipeline Invariants
        put(MpvOption.VO, "libmpv")
        put(MpvOption.GPU_API, "opengl")
        put(MpvOption.FBO_FORMAT, "auto")
        put(MpvOption.HDR_OUTPUT, "no")
        put(MpvOption.HDR_CAPABLE, (settings.hdrOutput != HdrOutputMode.SDR).asMpv())
        put(MpvOption.IDLE, "yes")
        put(MpvOption.KEEP_OPEN, "yes")
        put(MpvOption.AO, "aaudio,audiotrack,opensles")
        put(MpvOption.VOLUME_MAX, "200.0")
        put(MpvOption.YTDL, "no")
        tlsCaFile?.let { put(MpvOption.TLS_CA_FILE, it) }
    }

    fun applyInitial(
        bridge: MpvNativeBridge,
        userOptions: Map<String, String> = currentState.userOptions,
        settings: UserSettings = currentState.settings
    ) {
        val updated = _state.updateAndGet { current ->
            val hasExplicit = userOptions.isNotEmpty() || settings != UserSettings()
            State(
                userOptions = if (hasExplicit) userOptions else current.userOptions,
                settings = if (hasExplicit) settings else current.settings,
                isDefaultsOnly = !hasExplicit && current.isDefaultsOnly
            )
        }
        apply(bridge, updated.userOptions, updated.settings)
    }

    fun upgradeIfDefaultsOnly(
        bridge: MpvNativeBridge,
        userOptions: Map<String, String>,
        settings: UserSettings
    ): Boolean {
        var upgraded = false
        _state.updateAndGet { current ->
            val hasExplicit = userOptions.isNotEmpty() || settings != UserSettings()
            if (hasExplicit && current.isDefaultsOnly) {
                upgraded = true
                State(userOptions = userOptions, settings = settings, isDefaultsOnly = false)
            } else {
                current
            }
        }
        if (upgraded) {
            apply(bridge, userOptions, settings)
        }
        return upgraded
    }

    fun applyRuntimeUpdate(
        bridge: MpvNativeBridge,
        settings: UserSettings = currentState.settings,
        userOptions: Map<String, String> = currentState.userOptions
    ) {
        val previous = _state.getAndSet(
            State(userOptions = userOptions, settings = settings, isDefaultsOnly = false)
        )
        applyRuntimeDiff(bridge, previous.userOptions, userOptions, previous.settings, settings)
    }

    fun updateConfig(
        userOptions: Map<String, String> = currentState.userOptions,
        settings: UserSettings = currentState.settings
    ) {
        _state.updateAndGet { current ->
            val hasExplicit = userOptions.isNotEmpty() || settings != UserSettings()
            State(
                userOptions = if (hasExplicit) userOptions else current.userOptions,
                settings = if (hasExplicit) settings else current.settings,
                isDefaultsOnly = !hasExplicit && current.isDefaultsOnly
            )
        }
    }

    /**
     * Dispatches the 5-layer merged effective configuration to the bridge in a single pass.
     */
    fun apply(bridge: MpvNativeBridge, userOptions: Map<String, String>, settings: UserSettings) {
        resolveEffectiveOptions(userOptions, settings, zeroCopySafe = bridge.isZeroCopySafe()).forEach { (key, value) ->
            val code = bridge.setOptionString(key, value)
            if (code != 0) {
                EngineLog.w(TAG, "mpv rejected option '$key=$value' (code=$code)")
            }
        }
    }

    /**
     * Hot-applies updated [settings] and [userOptions] to an already-initialized mpv instance.
     */
    fun applyRuntime(bridge: MpvNativeBridge, userOptions: Map<String, String>, settings: UserSettings) {
        // 1. Hot-apply user options
        userOptions.filterSanitized().forEach { (key, value) ->
            bridge.setOptionString(key, value)
            bridge.setPropertyString(key, value)
        }

        // 2. Hot-apply runtime-supported GUI properties derived from effective config
        val effective = resolveEffectiveOptions(userOptions, settings, zeroCopySafe = bridge.isZeroCopySafe())
        MpvOption.HOT_APPLY_KEYS.forEach { key ->
            effective[key]?.let { value ->
                bridge.setOptionString(key, value)
                bridge.setPropertyString(key, value)
            }
        }
    }

    /**
     * Diff-based runtime hot-apply: only dispatches user options and hot-apply properties whose
     * effective values changed between the previous and new configurations.
     */
    private fun applyRuntimeDiff(
        bridge: MpvNativeBridge,
        previousUserOptions: Map<String, String>,
        newUserOptions: Map<String, String>,
        previousSettings: UserSettings,
        newSettings: UserSettings
    ) {
        val prevSanitized = previousUserOptions.filterSanitized()
        val newSanitized = newUserOptions.filterSanitized()
        newSanitized.forEach { (key, value) ->
            if (prevSanitized[key] != value) {
                bridge.setOptionString(key, value)
                bridge.setPropertyString(key, value)
            }
        }

        val zeroCopySafe = bridge.isZeroCopySafe()
        val prevEffective = resolveEffectiveOptions(previousUserOptions, previousSettings, zeroCopySafe)
        val newEffective = resolveEffectiveOptions(newUserOptions, newSettings, zeroCopySafe)
        MpvOption.HOT_APPLY_KEYS.forEach { key ->
            val newValue = newEffective[key]
            if (newValue != null && newValue != prevEffective[key]) {
                bridge.setOptionString(key, newValue)
                bridge.setPropertyString(key, newValue)
            }
        }
    }

    // --- Idiomatic Kotlin extensions & property resolvers ---

    private fun MutableMap<String, String>.put(option: MpvOption, value: String) {
        put(option.key, value)
    }

    private fun Boolean.asMpv(): String = if (this) "yes" else "no"

    private fun Map<String, String>.filterSanitized(): Map<String, String> =
        filter { (key, value) ->
            val isProtected = key.trim().lowercase() in MpvOption.PROTECTED_KEYS
            if (isProtected) {
                EngineLog.w(TAG, "Ignoring protected mpv.conf key '$key' with value '$value'")
            }
            !isProtected
        }

    /**
     * The configured decoder, unless hardware decoding already wedged the core on this build.
     *
     * A wedged core poisons the first process-wide engine instance: the decoder never returns, all
     * property access parks behind it, and nothing afterwards can play. There is no in-process
     * recovery for that (see docs/playback_wedge_recovery.md), so the one useful action is to make
     * sure the restarted process never chooses that decoder again.
     */
    private fun UserSettings.resolvedHwdec(zeroCopySafe: Boolean): String = HwdecValues.forDevice(
        persisted = defaultHwdec,
        zeroCopySafe = zeroCopySafe,
        wedgedOn = hardwareDecodeWedgedOn,
        fingerprint = Build.FINGERPRINT,
    )

    private val UserSettings.subAuto: String
        get() = if (subAutoLoad) "fuzzy" else "no"

    private val UserSettings.effectiveToneMapping: String
        get() = if (toneMapping != ToneMappingAlgorithm.AUTO) {
            toneMapping.persistedKey
        } else {
            "auto"
        }

    private val UserSettings.scaleFilter: String
        get() = when (videoScalePreset) {
            VideoScale.BILINEAR -> if (highQualityRendering) "spline36" else "bilinear"
            VideoScale.LANCZOS -> "lanczos"
            VideoScale.SPLINE36 -> "spline36"
        }

    private val UserSettings.cscaleFilter: String
        get() = if (highQualityRendering) "spline36" else "bilinear"
}
