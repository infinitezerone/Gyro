package dev.gyro.engine.tuning

import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.UserSettings
import dev.gyro.engine.EngineSubsystem
import dev.gyro.engine.MpvEvent
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.state.PlaybackStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * A/V sync calibration: the four mpv properties the tuning sheet reads and writes.
 *
 * Clamping lives here rather than in the sheet so that an out-of-range value from `mpv.conf`, a
 * restored preference and a gesture all converge on the same result. All four properties are
 * observed, so a value changed outside this controller still reaches [StateFlow] listeners.
 */
class SyncTuningController(
    private val bridge: MpvNativeBridge,
    private val store: PlaybackStore = PlaybackStore()
) : EngineSubsystem, dev.gyro.engine.api.controller.TuningController {

    companion object {
        /** mpv clamps `sub-delay` to ±10s by default, `sub-scale` to 0.5–3, `sub-pos` to 0–100. */
        private val SUB_DELAY_RANGE = -10.0..10.0
        private val AUDIO_DELAY_RANGE = -5.0..5.0
        private val SUB_SCALE_RANGE = 0.5..3.0
        private val SUB_POS_RANGE = 0L..100L
        private val SUB_BORDER_SIZE_RANGE = 0.0..6.0
    }

    private var hasExplicitSubScaleWithWindow = false
    private var hasExplicitSubUseMargins = false
    private var lastSurfaceWidth = 0
    private var lastSurfaceHeight = 0

    private val _subtitleDelaySec = store.property({ it.subtitleDelaySec }) { s, v -> s.copy(subtitleDelaySec = v) }
    override val subtitleDelaySec: StateFlow<Double> = _subtitleDelaySec.asStateFlow()

    private val _secondarySubDelaySec = store.property({ it.secondarySubDelaySec }) { s, v -> s.copy(secondarySubDelaySec = v) }
    override val secondarySubDelaySec: StateFlow<Double> = _secondarySubDelaySec.asStateFlow()

    private val _audioDelaySec = store.property({ it.audioDelaySec }) { s, v -> s.copy(audioDelaySec = v) }
    override val audioDelaySec: StateFlow<Double> = _audioDelaySec.asStateFlow()

    private val _subtitleScale = store.property({ it.subtitleScale }) { s, v -> s.copy(subtitleScale = v) }
    override val subtitleScale: StateFlow<Double> = _subtitleScale.asStateFlow()

    private val _subtitlePositionPercent = store.property({ it.subtitlePositionPercent }) { s, v -> s.copy(subtitlePositionPercent = v) }
    override val subtitlePositionPercent: StateFlow<Long> = _subtitlePositionPercent.asStateFlow()

    private val _secondarySubPositionPercent = store.property({ it.secondarySubPositionPercent }) { s, v -> s.copy(secondarySubPositionPercent = v) }
    override val secondarySubPositionPercent: StateFlow<Long> = _secondarySubPositionPercent.asStateFlow()

    private val _subAssOverrideMode = store.property({ it.subAssOverrideMode }) { s, v -> s.copy(subAssOverrideMode = v) }
    override val subAssOverrideMode: StateFlow<SubAssOverrideMode> = _subAssOverrideMode.asStateFlow()

    private val _subtitleCodepage = store.property({ it.subtitleCodepage }) { s, v -> s.copy(subtitleCodepage = v) }
    override val subtitleCodepage: StateFlow<String> = _subtitleCodepage.asStateFlow()

    private val _subtitleColor = store.property({ it.subtitleColor }) { s, v -> s.copy(subtitleColor = v) }
    override val subtitleColor: StateFlow<String> = _subtitleColor.asStateFlow()

    private val _subtitleBorderSize = store.property({ it.subtitleBorderSize }) { s, v -> s.copy(subtitleBorderSize = v) }
    override val subtitleBorderSize: StateFlow<Double> = _subtitleBorderSize.asStateFlow()

    private val _subtitleBackColor = store.property({ it.subtitleBackColor }) { s, v -> s.copy(subtitleBackColor = v) }
    override val subtitleBackColor: StateFlow<String> = _subtitleBackColor.asStateFlow()

    private val _mpvConfOverriddenKeys = MutableStateFlow<Set<String>>(emptySet())
    override val mpvConfOverriddenKeys: StateFlow<Set<String>> = _mpvConfOverriddenKeys.asStateFlow()

    private class LayeredOptionBinding<T>(
        val mpvKey: String,
        val target: PlaybackStore.StoreProperty<T>,
        val guiSelector: (UserSettings) -> T,
        val normalizeGui: (T) -> T = { it },
        val parseMpvConf: (String) -> T?,
    )

    private val layeredBindings: List<LayeredOptionBinding<*>> = listOf(
        LayeredOptionBinding(
            mpvKey = "sub-scale",
            target = _subtitleScale,
            guiSelector = { it.subtitleScale },
            normalizeGui = { roundAndClamp(it, 100.0, SUB_SCALE_RANGE) },
            parseMpvConf = { raw -> raw.toDoubleOrNull()?.let { roundAndClamp(it, 100.0, SUB_SCALE_RANGE) } },
        ),
        LayeredOptionBinding(
            mpvKey = "sub-pos",
            target = _subtitlePositionPercent,
            guiSelector = { it.subtitlePositionPercent },
            normalizeGui = { it.coerceIn(SUB_POS_RANGE) },
            parseMpvConf = { raw -> raw.toLongOrNull()?.coerceIn(SUB_POS_RANGE) },
        ),
        LayeredOptionBinding(
            mpvKey = "secondary-sub-pos",
            target = _secondarySubPositionPercent,
            guiSelector = { it.secondarySubtitlePositionPercent },
            normalizeGui = { it.coerceIn(SUB_POS_RANGE) },
            parseMpvConf = { raw -> raw.toLongOrNull()?.coerceIn(SUB_POS_RANGE) },
        ),
        LayeredOptionBinding(
            mpvKey = "sub-ass-override",
            target = _subAssOverrideMode,
            guiSelector = { it.subAssOverrideLevel },
            parseMpvConf = ::parseAssOverrideOption,
        ),
        LayeredOptionBinding(
            mpvKey = "sub-codepage",
            target = _subtitleCodepage,
            guiSelector = { it.subtitleCodepage },
            normalizeGui = { normalizeNonBlank(it, SUBTITLE_CODEPAGE_AUTO) },
            parseMpvConf = { raw -> raw.trim().takeIf { it.isNotEmpty() } },
        ),
        LayeredOptionBinding(
            mpvKey = "sub-color",
            target = _subtitleColor,
            guiSelector = { it.subtitleColor },
            normalizeGui = { normalizeNonBlank(it, SUBTITLE_COLOR_WHITE) },
            parseMpvConf = { raw -> raw.trim().takeIf { it.isNotEmpty() } },
        ),
        LayeredOptionBinding(
            mpvKey = "sub-border-size",
            target = _subtitleBorderSize,
            guiSelector = { it.subtitleBorderSize },
            normalizeGui = { roundAndClamp(it, 10.0, SUB_BORDER_SIZE_RANGE) },
            parseMpvConf = { raw -> raw.toDoubleOrNull()?.let { roundAndClamp(it, 10.0, SUB_BORDER_SIZE_RANGE) } },
        ),
        LayeredOptionBinding(
            mpvKey = "sub-back-color",
            target = _subtitleBackColor,
            guiSelector = { it.subtitleBackColor },
            normalizeGui = { normalizeNonBlank(it, SUBTITLE_BACK_COLOR_TRANSPARENT) },
            parseMpvConf = { raw -> raw.trim().takeIf { it.isNotEmpty() } },
        ),
    )

    private val layeredBindingKeys: Set<String> = layeredBindings.map { it.mpvKey }.toSet()

    override fun registerObservers() {
        bridge.observeProperty("sub-delay", MpvNativeBridge.Format.DOUBLE)
        bridge.observeProperty("secondary-sub-delay", MpvNativeBridge.Format.DOUBLE)
        bridge.observeProperty("audio-delay", MpvNativeBridge.Format.DOUBLE)
        bridge.observeProperty("sub-scale", MpvNativeBridge.Format.DOUBLE)
        bridge.observeProperty("sub-pos", MpvNativeBridge.Format.INT64)
        bridge.observeProperty("secondary-sub-pos", MpvNativeBridge.Format.INT64)
    }

    override fun onEngineInitialized(settings: UserSettings, userOptions: Map<String, String>) {
        val normalizedOptions = userOptions.normalizedKeys()
        hasExplicitSubScaleWithWindow = normalizedOptions.containsKey("sub-scale-with-window")
        hasExplicitSubUseMargins = normalizedOptions.containsKey("sub-use-margins")
        val overridden = mutableSetOf<String>()
        normalizedOptions.keys.forEach { key ->
            if (key !in layeredBindingKeys && key !in MpvConfig.PROTECTED_KEYS) {
                overridden += key
            }
        }
        layeredBindings.forEach { binding ->
            initializeLayeredBinding(binding, settings, normalizedOptions, overridden)
        }
        syncDelayBaselines(normalizedOptions, normalizedPrev = null, seedCurrentValues = true)
        _mpvConfOverriddenKeys.value = overridden
        applySubtitleViewportPolicy()
    }

    override fun onConfigChanged(
        previousSettings: UserSettings,
        newSettings: UserSettings,
        previousUserOptions: Map<String, String>,
        newUserOptions: Map<String, String>
    ) {
        val normalizedPrev = previousUserOptions.normalizedKeys()
        val normalizedNew = newUserOptions.normalizedKeys()
        hasExplicitSubScaleWithWindow = normalizedNew.containsKey("sub-scale-with-window")
        hasExplicitSubUseMargins = normalizedNew.containsKey("sub-use-margins")
        syncDelayBaselines(normalizedNew, normalizedPrev = normalizedPrev, seedCurrentValues = false)
        applySubtitleViewportPolicy()

        val overridden = _mpvConfOverriddenKeys.value.toMutableSet()
        overridden.removeAll { key -> key !in layeredBindingKeys && key !in normalizedNew }
        normalizedNew.forEach { (key, value) ->
            if (key !in layeredBindingKeys &&
                key !in MpvConfig.PROTECTED_KEYS &&
                normalizedPrev[key] != value
            ) {
                overridden += key
            }
        }

        layeredBindings.forEach { binding ->
            applyLayeredBindingDiff(
                binding = binding,
                previousSettings = previousSettings,
                newSettings = newSettings,
                previousUserOptions = normalizedPrev,
                newUserOptions = normalizedNew,
                overriddenKeys = overridden,
            )
        }
        _mpvConfOverriddenKeys.value = overridden
    }

    private fun Map<String, String>.normalizedKeys(): Map<String, String> =
        entries.mapNotNull { (k, v) ->
            k.trim().lowercase().takeIf { it.isNotEmpty() }?.let { it to v }
        }.toMap()

    private fun <T> initializeLayeredBinding(
        binding: LayeredOptionBinding<T>,
        settings: UserSettings,
        userOptions: Map<String, String>,
        overriddenKeys: MutableSet<String>,
    ) {
        val parsed = userOptions[binding.mpvKey]?.let(binding.parseMpvConf)
        if (parsed != null) {
            binding.target.value = parsed
            overriddenKeys += binding.mpvKey
        } else {
            binding.target.value = binding.normalizeGui(binding.guiSelector(settings))
        }
    }

    private fun <T> applyLayeredBindingDiff(
        binding: LayeredOptionBinding<T>,
        previousSettings: UserSettings,
        newSettings: UserSettings,
        previousUserOptions: Map<String, String>,
        newUserOptions: Map<String, String>,
        overriddenKeys: MutableSet<String>,
    ) {
        val prevConf = previousUserOptions[binding.mpvKey]
        val newConf = newUserOptions[binding.mpvKey]
        val prevGui = binding.guiSelector(previousSettings)
        val newGui = binding.guiSelector(newSettings)
        val parsedNewConf = newConf?.let(binding.parseMpvConf)
        if (parsedNewConf != null) {
            if (prevConf != newConf || binding.mpvKey in overriddenKeys) {
                binding.target.value = parsedNewConf
                overriddenKeys += binding.mpvKey
            }
        } else {
            overriddenKeys -= binding.mpvKey
            if (prevConf != newConf || prevGui != newGui) {
                binding.target.value = binding.normalizeGui(newGui)
            }
        }
    }

    private fun roundAndClamp(
        value: Double,
        scaleFactor: Double,
        range: ClosedFloatingPointRange<Double>,
    ): Double = (Math.round(value * scaleFactor) / scaleFactor).coerceIn(range)

    private fun normalizeNonBlank(value: String, fallback: String): String =
        value.trim().ifBlank { fallback }

    private fun parseAssOverrideOption(raw: String): SubAssOverrideMode? =
        when (raw.trim().lowercase()) {
            "force", "yes", "strip" -> SubAssOverrideMode.FORCE
            "scale" -> SubAssOverrideMode.SCALE_ONLY
            "no" -> SubAssOverrideMode.RESPECT
            else -> null
        }

    private fun clearMpvConfOverride(mpvKey: String) {
        if (mpvKey in _mpvConfOverriddenKeys.value) {
            _mpvConfOverriddenKeys.value = _mpvConfOverriddenKeys.value - mpvKey
        }
    }

    override fun onEvent(event: MpvEvent) {
        when (event) {
            is MpvEvent.DoubleProperty -> when (event.name) {
                "sub-delay" -> _subtitleDelaySec.value = event.value
                "secondary-sub-delay" -> _secondarySubDelaySec.value = event.value
                "audio-delay" -> _audioDelaySec.value = event.value
                "sub-scale" -> _subtitleScale.value = event.value
            }
            is MpvEvent.LongProperty -> when (event.name) {
                "sub-pos" -> _subtitlePositionPercent.value = event.value
                "secondary-sub-pos" -> _secondarySubPositionPercent.value = event.value
            }
            else -> Unit
        }
    }

    override fun reset() {
        resetDelays()
    }

    fun observeEvents(scope: CoroutineScope): Job =
        scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            bridge.events.collect(::onEvent)
        }

    override fun setSubtitleDelay(delaySec: Double) {
        val clamped = roundAndClamp(delaySec, 10.0, SUB_DELAY_RANGE)
        _subtitleDelaySec.value = clamped
        bridge.setPropertyDouble("sub-delay", clamped)
    }

    override fun setSecondarySubDelay(delaySec: Double) {
        val clamped = roundAndClamp(delaySec, 10.0, SUB_DELAY_RANGE)
        _secondarySubDelaySec.value = clamped
        bridge.setPropertyDouble("secondary-sub-delay", clamped)
    }

    override fun setAudioDelay(delaySec: Double) {
        val clamped = roundAndClamp(delaySec, 10.0, AUDIO_DELAY_RANGE)
        _audioDelaySec.value = clamped
        bridge.setPropertyDouble("audio-delay", clamped)
    }

    override fun setSubtitleScale(scale: Double) {
        val clamped = roundAndClamp(scale, 100.0, SUB_SCALE_RANGE)
        _subtitleScale.value = clamped
        clearMpvConfOverride("sub-scale")
        bridge.setPropertyDouble("sub-scale", clamped)
    }

    override fun setSubtitlePosition(percent: Long) {
        val clamped = percent.coerceIn(SUB_POS_RANGE)
        _subtitlePositionPercent.value = clamped
        clearMpvConfOverride("sub-pos")
        bridge.setPropertyLong("sub-pos", clamped)
    }

    override fun setSecondarySubPosition(percent: Long) {
        val clamped = percent.coerceIn(SUB_POS_RANGE)
        _secondarySubPositionPercent.value = clamped
        clearMpvConfOverride("secondary-sub-pos")
        bridge.setPropertyLong("secondary-sub-pos", clamped)
    }

    override fun setSubAssOverride(mode: SubAssOverrideMode) {
        _subAssOverrideMode.value = mode
        clearMpvConfOverride("sub-ass-override")
        bridge.setPropertyString("sub-ass-override", mode.persistedKey)
    }

    override fun setSubtitleCodepage(codepage: String) {
        val normalized = normalizeNonBlank(codepage, SUBTITLE_CODEPAGE_AUTO)
        _subtitleCodepage.value = normalized
        clearMpvConfOverride("sub-codepage")
        bridge.setPropertyString("sub-codepage", normalized)
        bridge.command(arrayOf("sub-reload"))
    }

    override fun setSubtitleFont(family: String) {
        // An empty string falls back to mpv's default sans-serif family instead of writing an empty attribute into libass.
        val normalized = family.trim().ifBlank { "sans-serif" }
        clearMpvConfOverride("sub-font")
        bridge.setPropertyString("sub-font", normalized)
        bridge.command(arrayOf("sub-reload"))
    }

    override fun setSubtitleColor(colorHex: String) {
        val normalized = normalizeNonBlank(colorHex, SUBTITLE_COLOR_WHITE)
        _subtitleColor.value = normalized
        clearMpvConfOverride("sub-color")
        bridge.setPropertyString("sub-color", normalized)
    }

    override fun setSubtitleBorderSize(size: Double) {
        val clamped = roundAndClamp(size, 10.0, SUB_BORDER_SIZE_RANGE)
        _subtitleBorderSize.value = clamped
        clearMpvConfOverride("sub-border-size")
        bridge.setPropertyDouble("sub-border-size", clamped)
    }

    override fun setSubtitleBackColor(colorHex: String) {
        val normalized = normalizeNonBlank(colorHex, SUBTITLE_BACK_COLOR_TRANSPARENT)
        _subtitleBackColor.value = normalized
        clearMpvConfOverride("sub-back-color")
        bridge.setPropertyString("sub-back-color", normalized)
    }

    override fun resetDelays() {
        val snapshot = store.current
        _subtitleDelaySec.value = snapshot.subtitleDelayBaselineSec
        _secondarySubDelaySec.value = snapshot.secondarySubDelayBaselineSec
        _audioDelaySec.value = snapshot.audioDelayBaselineSec
        bridge.setPropertyDouble("sub-delay", snapshot.subtitleDelayBaselineSec)
        bridge.setPropertyDouble("secondary-sub-delay", snapshot.secondarySubDelayBaselineSec)
        bridge.setPropertyDouble("audio-delay", snapshot.audioDelayBaselineSec)
    }

    private fun syncDelayBaselines(
        normalizedOptions: Map<String, String>,
        normalizedPrev: Map<String, String>?,
        seedCurrentValues: Boolean,
    ) {
        val current = store.current
        val subBase = normalizedOptions["sub-delay"]?.trim()?.toDoubleOrNull()?.coerceIn(SUB_DELAY_RANGE) ?: 0.0
        val secSubBase =
            normalizedOptions["secondary-sub-delay"]?.trim()?.toDoubleOrNull()?.coerceIn(SUB_DELAY_RANGE) ?: 0.0
        val audioBase = normalizedOptions["audio-delay"]?.trim()?.toDoubleOrNull()?.coerceIn(AUDIO_DELAY_RANGE) ?: 0.0
        store.update {
            it.copy(
                subtitleDelayBaselineSec = subBase,
                secondarySubDelayBaselineSec = secSubBase,
                audioDelayBaselineSec = audioBase,
                subtitleDelaySec = if (seedCurrentValues) subBase else it.subtitleDelaySec,
                secondarySubDelaySec = if (seedCurrentValues) secSubBase else it.secondarySubDelaySec,
                audioDelaySec = if (seedCurrentValues) audioBase else it.audioDelaySec,
            )
        }
        if (normalizedPrev != null) {
            if ("sub-delay" in normalizedPrev && "sub-delay" !in normalizedOptions &&
                current.subtitleDelaySec == current.subtitleDelayBaselineSec
            ) {
                setSubtitleDelay(subBase)
            }
            if ("secondary-sub-delay" in normalizedPrev && "secondary-sub-delay" !in normalizedOptions &&
                current.secondarySubDelaySec == current.secondarySubDelayBaselineSec
            ) {
                setSecondarySubDelay(secSubBase)
            }
            if ("audio-delay" in normalizedPrev && "audio-delay" !in normalizedOptions &&
                current.audioDelaySec == current.audioDelayBaselineSec
            ) {
                setAudioDelay(audioBase)
            }
        }
    }

    fun updateSurfaceSize(width: Int, height: Int) {
        lastSurfaceWidth = width
        lastSurfaceHeight = height
        applySubtitleViewportPolicy()
    }

    private fun applySubtitleViewportPolicy() {
        if (!hasExplicitSubScaleWithWindow) {
            bridge.setPropertyString("sub-scale-with-window", "no")
        }
        if (!hasExplicitSubUseMargins && lastSurfaceWidth > 0 && lastSurfaceHeight > 0) {
            val useMargins = if (lastSurfaceHeight > lastSurfaceWidth) "no" else "yes"
            bridge.setPropertyString("sub-use-margins", useMargins)
        }
    }
}
