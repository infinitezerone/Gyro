package dev.gyro.engine.config

import dev.gyro.core.model.HdrOutputMode
import dev.gyro.core.model.MpvRejectedOption
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.ToneMappingAlgorithm
import dev.gyro.core.model.UserSettings
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.trace.EngineLog
import java.util.concurrent.atomic.AtomicReference

/**
 * Idiomatic declarative configuration pipeline for libmpv.
 *
 * Merges mpv options across 3 clear priority layers:
 * 1. Engine baseline defaults + App UI settings
 * 2. User explicit `mpv.conf` (overrides Layer 1 directly; drops protected keys)
 * 3. Engine lifecycle & safety invariants (cannot be overridden by `mpv.conf`)
 */
class MpvOptionConfigurator(
    private val tlsCaFile: String? = null,
    private val shaderCacheDir: String? = null,
    private val subFontsDir: String? = null,
    /** Single owner of the decoder decision; see [DecoderResolver]. */
    private val decoderResolver: DecoderResolver = DecoderResolver(),
) {

    companion object {
        private const val TAG = "MpvOptionConfigurator"

        /** Backward-compatible export of protected option keys. */
        val PROTECTED_OPTION_KEYS: Set<String> get() = MpvOption.PROTECTED_KEYS

        private val STATIC_DEFAULTS: Map<MpvOption, String> = mapOf(
            MpvOption.AUDIO_PITCH_CORRECTION to "yes",
            // Keep mpv's 0.2s default for software buffer headroom during resume/effects.
            MpvOption.AUDIO_BUFFER to "0.2",
            MpvOption.AAUDIO_PERFORMANCE_MODE to "power-saving",
            MpvOption.AF to "scaletempo2",
            MpvOption.VIDEO_SYNC to "audio",
            MpvOption.DEMUXER_MAX_BYTES to "${8 * 1024 * 1024}",
            MpvOption.DEMUXER_MAX_BACK_BYTES to "${4 * 1024 * 1024}",
            MpvOption.DEMUXER_READAHEAD_SECS to "10",
            MpvOption.DEMUXER_SEEKABLE_CACHE to "yes",
            MpvOption.RESET_ON_NEXT_FILE to "sub-delay,secondary-sub-delay,audio-delay,ab-loop-a,ab-loop-b,secondary-sid",
            MpvOption.HDR_COMPUTE_PEAK to "no",
            MpvOption.SUB_FONT_PROVIDER to "auto",
            MpvOption.BLEND_SUBTITLES to "no",
            MpvOption.NETWORK_TIMEOUT to "15",
            // Keep fast in-stream retries bounded so timeouts do not stall for ~75s (default 5 * 15s).
            MpvOption.CURL_MAX_RETRIES to "2",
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

    @Volatile
    private var _lastRejectedUserOptions: List<MpvRejectedOption> = emptyList()

    /** User-supplied `mpv.conf` options rejected by libmpv during the most recent apply pass. */
    val lastRejectedUserOptions: List<MpvRejectedOption>
        get() = _lastRejectedUserOptions

    /**
     * Pure expression: calculates effective mpv options by merging 3 layers into an immutable Map.
     */
    fun resolveEffectiveOptions(
        userOptions: Map<String, String> = currentState.userOptions,
        settings: UserSettings = currentState.settings,
        zeroCopySafe: Boolean = true,
    ): Map<String, String> = buildMap {
        val hq = settings.highQualityRendering
        val hwdecDecision = decoderResolver.forConfiguration(settings, zeroCopySafe)

        // Layer 1: Baseline Static Defaults & App UI Settings (user mpv.conf can override)
        STATIC_DEFAULTS.forEach { (option, value) -> put(option, value) }

        put(MpvOption.HWDEC, hwdecDecision.value)
        // Companion subtitle auto-loading is owned by Gyro's MediaLoadOrchestrator (covering
        // file://, SAF, MediaStore, and WebDAV/SMB with Chinese-first priority); keep mpv's
        // built-in sub-auto off so file:// URIs never double-mount the same external track.
        put(MpvOption.SUB_AUTO, "no")
        put(MpvOption.SCALE, if (hq) "spline36" else "bilinear")
        put(MpvOption.CSCALE, if (hq) "spline36" else "bilinear")
        put(MpvOption.DSCALE, if (hq) "mitchell" else "bilinear")
        put(MpvOption.CORRECT_DOWNSCALING, hq.asMpv())
        put(MpvOption.LINEAR_DOWNSCALING, hq.asMpv())
        put(MpvOption.SIGMOID_UPSCALING, hq.asMpv())
        put(MpvOption.DITHER_DEPTH, "auto")
        put(MpvOption.TONE_MAPPING, settings.effectiveToneMapping)
        put(MpvOption.GAMUT_MAPPING_MODE, settings.gamutMapping.persistedKey)
        put(MpvOption.INVERSE_TONE_MAPPING, settings.inverseToneMapping.asMpv())
        put(MpvOption.DEBAND, settings.deband.asMpv())
        // Skip deband sub-options when OFF: mpv rejects deband-range=0 (min is 1) and ignores
        // all sub-options while deband=no.
        if (settings.deband) {
            put(MpvOption.DEBAND_RANGE, settings.debandStrengthLevel.range.toString())
            put(MpvOption.DEBAND_ITERATIONS, settings.debandStrengthLevel.iterations.toString())
            put(MpvOption.DEBAND_THRESHOLD, settings.debandStrengthLevel.thresholds.toString())
            put(MpvOption.DEBAND_GRAIN, settings.debandStrengthLevel.grain.toString())
        }
        put(MpvOption.DEINTERLACE, settings.deinterlace.asMpv())
        put(MpvOption.AUDIO_NORMALIZE_DOWNMIX, settings.audioNormalizeDownmix.asMpv())
        put(MpvOption.ALANG, settings.preferredAudioLanguages.trim())
        put(MpvOption.SLANG, settings.preferredSubtitleLanguages.trim())
        put(MpvOption.SUB_SCALE, (Math.round(settings.subtitleScale * 100.0) / 100.0).coerceIn(0.5, 3.0).toString())
        put(MpvOption.SUB_POS, settings.subtitlePositionPercent.coerceIn(0L, 100L).toString())
        put(
            MpvOption.SECONDARY_SUB_POS,
            settings.secondarySubtitlePositionPercent.coerceIn(0L, 100L).toString(),
        )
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
        settings.subtitleFontFamily.trim().takeIf { it.isNotEmpty() }?.let {
            put(MpvOption.SUB_FONT, it)
        }
        subFontsDir?.let { put(MpvOption.SUB_FONTS_DIR, it) }

        // Layer 2: User Explicit mpv.conf (overrides Layer 1; drops protected keys)
        putAll(userOptions.filterSanitized())

        // Layer 3: Engine Lifecycle & Safety Invariants (cannot be overridden by mpv.conf)
        put(MpvOption.VO, "libmpv")
        put(MpvOption.GPU_API, "opengl")
        put(MpvOption.FBO_FORMAT, "auto")
        shaderCacheDir?.let { put(MpvOption.GPU_SHADER_CACHE_DIR, it) }
        put(MpvOption.HDR_OUTPUT, "no")
        put(MpvOption.HDR_CAPABLE, (settings.hdrOutput != HdrOutputMode.SDR).asMpv())
        put(MpvOption.IDLE, "yes")
        put(MpvOption.KEEP_OPEN, "yes")
        // Prefer aaudio over audiotrack so libmpv keeps non-flushing pause semantics and our
        // ao_aaudio pause-resume continuity patch (0002).
        put(MpvOption.AO, "aaudio,audiotrack,opensles")
        put(MpvOption.VOLUME_MAX, "200.0")
        put(MpvOption.YTDL, "no")
        put(MpvOption.HWDEC_CODECS, "h264,hevc,mpeg4,mpeg2video,mpeg1video,vc1,vp8,vp9,av1")
        put(MpvOption.HWDEC_SOFTWARE_FALLBACK, "5")
        put(MpvOption.FRAMEDROP, "vo")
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
     * Dispatches the 3-layer merged effective configuration to the bridge in a single pass.
     */
    fun apply(bridge: MpvNativeBridge, userOptions: Map<String, String>, settings: UserSettings) {
        val userKeys = userOptions.filterSanitized().keys
        val rejected = mutableListOf<MpvRejectedOption>()
        resolveEffectiveOptions(userOptions, settings, zeroCopySafe = bridge.isZeroCopySafe()).forEach { (key, value) ->
            setOptionLogged(bridge, key, value, recordInto = if (key in userKeys) rejected else null)
        }
        _lastRejectedUserOptions = rejected.toList()
    }

    /**
     * Hot-applies updated [settings] and [userOptions] to an already-initialized mpv instance.
     */
    fun applyRuntime(bridge: MpvNativeBridge, userOptions: Map<String, String>, settings: UserSettings) {
        val sanitizedUserOptions = userOptions.filterSanitized()
        val effective = resolveEffectiveOptions(userOptions, settings, zeroCopySafe = bridge.isZeroCopySafe())
        val appliedKeys = mutableSetOf<String>()
        val rejected = mutableListOf<MpvRejectedOption>()

        // 1. Hot-apply user options (skip values already overridden by Layer 3 invariants)
        sanitizedUserOptions.forEach { (key, value) ->
            if (!(effective.containsKey(key) && effective[key] != value)) {
                setOptionLogged(bridge, key, value, recordInto = rejected)
                bridge.setPropertyString(key, value)
                appliedKeys.add(key)
            }
        }

        // 2. Hot-apply remaining runtime-supported GUI properties derived from effective config
        MpvOption.HOT_APPLY_KEYS.forEach { key ->
            if (key in appliedKeys) return@forEach
            effective[key]?.let { value ->
                setOptionLogged(bridge, key, value)
                bridge.setPropertyString(key, value)
            }
        }
        _lastRejectedUserOptions = rejected.toList()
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
        val zeroCopySafe = bridge.isZeroCopySafe()
        val prevEffective = resolveEffectiveOptions(previousUserOptions, previousSettings, zeroCopySafe)
        val newEffective = resolveEffectiveOptions(newUserOptions, newSettings, zeroCopySafe)

        val prevSanitized = previousUserOptions.filterSanitized()
        val newSanitized = newUserOptions.filterSanitized()
        val rejected = _lastRejectedUserOptions
            .filterTo(mutableListOf()) { it.key in newSanitized && newSanitized[it.key] == it.value }
        newSanitized.forEach { (key, value) ->
            if (prevSanitized[key] != value &&
                !(newEffective.containsKey(key) && newEffective[key] != value)
            ) {
                rejected.removeAll { it.key == key }
                setOptionLogged(bridge, key, value, recordInto = rejected)
                bridge.setPropertyString(key, value)
            }
        }

        MpvOption.HOT_APPLY_OPTIONS.forEach { option ->
            val newValue = newEffective[option.key]
            val prevValue = prevEffective[option.key]
            if (newValue != null && newValue != prevValue) {
                setOptionLogged(bridge, option.key, newValue)
                bridge.setPropertyString(option.key, newValue)
            } else if (newValue == null && prevValue != null && option.resetValue != null) {
                setOptionLogged(bridge, option.key, option.resetValue)
                bridge.setPropertyString(option.key, option.resetValue)
            }
        }
        _lastRejectedUserOptions = rejected.toList()
    }

    private fun setOptionLogged(
        bridge: MpvNativeBridge,
        key: String,
        value: String,
        recordInto: MutableList<MpvRejectedOption>? = null,
    ) {
        val code = bridge.setOptionString(key, value)
        if (code != 0) {
            EngineLog.w(TAG, "mpv rejected option '$key=$value' (code=$code)")
            recordInto?.add(MpvRejectedOption(key = key, value = value, errorCode = code))
        }
    }

    // --- Idiomatic Kotlin extensions & property resolvers ---

    private fun MutableMap<String, String>.put(option: MpvOption, value: String) {
        put(option.key, value)
    }

    private fun Boolean.asMpv(): String = if (this) "yes" else "no"

    private fun Map<String, String>.filterSanitized(): Map<String, String> =
        entries.mapNotNull { (rawKey, value) ->
            val normalizedKey = rawKey.trim().lowercase()
            if (normalizedKey.isEmpty()) return@mapNotNull null
            val isProtected = normalizedKey in MpvOption.PROTECTED_KEYS
            if (isProtected) {
                EngineLog.w(TAG, "Ignoring protected mpv.conf key '$rawKey' with value '$value'")
                null
            } else {
                normalizedKey to value
            }
        }.toMap()

    private val UserSettings.subAuto: String
        get() = if (subAutoLoad) "fuzzy" else "no"

    private val UserSettings.effectiveToneMapping: String
        get() = if (toneMapping != ToneMappingAlgorithm.AUTO) {
            toneMapping.persistedKey
        } else {
            "auto"
        }
}
