package dev.gyro.engine.tuning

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

    private val _audioDelaySec = store.property({ it.audioDelaySec }) { s, v -> s.copy(audioDelaySec = v) }
    override val audioDelaySec: StateFlow<Double> = _audioDelaySec.asStateFlow()

    private val _subtitleScale = store.property({ it.subtitleScale }) { s, v -> s.copy(subtitleScale = v) }
    override val subtitleScale: StateFlow<Double> = _subtitleScale.asStateFlow()

    private val _subtitlePositionPercent = store.property({ it.subtitlePositionPercent }) { s, v -> s.copy(subtitlePositionPercent = v) }
    override val subtitlePositionPercent: StateFlow<Long> = _subtitlePositionPercent.asStateFlow()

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

    override fun registerObservers() {
        bridge.observeProperty("sub-delay", MpvNativeBridge.Format.DOUBLE)
        bridge.observeProperty("audio-delay", MpvNativeBridge.Format.DOUBLE)
        bridge.observeProperty("sub-scale", MpvNativeBridge.Format.DOUBLE)
        bridge.observeProperty("sub-pos", MpvNativeBridge.Format.INT64)
    }

    override fun onEngineInitialized(settings: UserSettings, userOptions: Map<String, String>) {
        hasExplicitSubScaleWithWindow = userOptions.containsKey("sub-scale-with-window")
        hasExplicitSubUseMargins = userOptions.containsKey("sub-use-margins")
        syncSubtitleStyleFromConfig(settings, userOptions)
        applySubtitleViewportPolicy()
    }

    override fun onConfigChanged(
        previousSettings: UserSettings,
        newSettings: UserSettings,
        previousUserOptions: Map<String, String>,
        newUserOptions: Map<String, String>
    ) {
        hasExplicitSubScaleWithWindow = newUserOptions.containsKey("sub-scale-with-window")
        hasExplicitSubUseMargins = newUserOptions.containsKey("sub-use-margins")
        applySubtitleViewportPolicy()
        if (previousUserOptions["sub-scale"] != newUserOptions["sub-scale"]) {
            val rawScale = newUserOptions["sub-scale"]?.toDoubleOrNull() ?: newSettings.subtitleScale
            _subtitleScale.value = (Math.round(rawScale * 100.0) / 100.0).coerceIn(SUB_SCALE_RANGE)
        } else if (previousSettings.subtitleScale != newSettings.subtitleScale) {
            _subtitleScale.value = (Math.round(newSettings.subtitleScale * 100.0) / 100.0).coerceIn(SUB_SCALE_RANGE)
        }
        if (previousUserOptions["sub-pos"] != newUserOptions["sub-pos"]) {
            val rawPos = newUserOptions["sub-pos"]?.toLongOrNull() ?: newSettings.subtitlePositionPercent
            _subtitlePositionPercent.value = rawPos.coerceIn(SUB_POS_RANGE)
        } else if (previousSettings.subtitlePositionPercent != newSettings.subtitlePositionPercent) {
            _subtitlePositionPercent.value = newSettings.subtitlePositionPercent.coerceIn(SUB_POS_RANGE)
        }
        if (previousUserOptions["sub-ass-override"] != newUserOptions["sub-ass-override"]) {
            _subAssOverrideMode.value = resolveAssOverride(newSettings, newUserOptions)
        } else if (previousSettings.subAssOverrideLevel != newSettings.subAssOverrideLevel) {
            _subAssOverrideMode.value = newSettings.subAssOverrideLevel
        }
        if (previousUserOptions["sub-codepage"] != newUserOptions["sub-codepage"]) {
            _subtitleCodepage.value = resolveCodepage(newSettings, newUserOptions)
        } else if (previousSettings.subtitleCodepage != newSettings.subtitleCodepage) {
            _subtitleCodepage.value = newSettings.subtitleCodepage.trim().ifBlank { SUBTITLE_CODEPAGE_AUTO }
        }
        if (previousUserOptions["sub-color"] != newUserOptions["sub-color"]) {
            _subtitleColor.value = resolveColor(newSettings, newUserOptions)
        } else if (previousSettings.subtitleColor != newSettings.subtitleColor) {
            _subtitleColor.value = newSettings.subtitleColor.trim().ifBlank { SUBTITLE_COLOR_WHITE }
        }
        if (previousUserOptions["sub-border-size"] != newUserOptions["sub-border-size"]) {
            _subtitleBorderSize.value = resolveBorderSize(newSettings, newUserOptions)
        } else if (previousSettings.subtitleBorderSize != newSettings.subtitleBorderSize) {
            _subtitleBorderSize.value = (Math.round(newSettings.subtitleBorderSize * 10.0) / 10.0).coerceIn(SUB_BORDER_SIZE_RANGE)
        }
        if (previousUserOptions["sub-back-color"] != newUserOptions["sub-back-color"]) {
            _subtitleBackColor.value = resolveBackColor(newSettings, newUserOptions)
        } else if (previousSettings.subtitleBackColor != newSettings.subtitleBackColor) {
            _subtitleBackColor.value = newSettings.subtitleBackColor.trim().ifBlank { SUBTITLE_BACK_COLOR_TRANSPARENT }
        }
    }

    private fun syncSubtitleStyleFromConfig(settings: UserSettings, userOptions: Map<String, String>) {
        val rawScale = userOptions["sub-scale"]?.toDoubleOrNull() ?: settings.subtitleScale
        _subtitleScale.value = (Math.round(rawScale * 100.0) / 100.0).coerceIn(SUB_SCALE_RANGE)
        val rawPos = userOptions["sub-pos"]?.toLongOrNull() ?: settings.subtitlePositionPercent
        _subtitlePositionPercent.value = rawPos.coerceIn(SUB_POS_RANGE)
        _subAssOverrideMode.value = resolveAssOverride(settings, userOptions)
        _subtitleCodepage.value = resolveCodepage(settings, userOptions)
        _subtitleColor.value = resolveColor(settings, userOptions)
        _subtitleBorderSize.value = resolveBorderSize(settings, userOptions)
        _subtitleBackColor.value = resolveBackColor(settings, userOptions)
    }

    private fun resolveCodepage(settings: UserSettings, userOptions: Map<String, String>): String =
        (userOptions["sub-codepage"] ?: settings.subtitleCodepage)
            .trim()
            .ifBlank { SUBTITLE_CODEPAGE_AUTO }

    private fun resolveColor(settings: UserSettings, userOptions: Map<String, String>): String =
        (userOptions["sub-color"] ?: settings.subtitleColor)
            .trim()
            .ifBlank { SUBTITLE_COLOR_WHITE }

    private fun resolveBorderSize(settings: UserSettings, userOptions: Map<String, String>): Double {
        val raw = userOptions["sub-border-size"]?.toDoubleOrNull() ?: settings.subtitleBorderSize
        return (Math.round(raw * 10.0) / 10.0).coerceIn(SUB_BORDER_SIZE_RANGE)
    }

    private fun resolveBackColor(settings: UserSettings, userOptions: Map<String, String>): String =
        (userOptions["sub-back-color"] ?: settings.subtitleBackColor)
            .trim()
            .ifBlank { SUBTITLE_BACK_COLOR_TRANSPARENT }

    private fun resolveAssOverride(settings: UserSettings, userOptions: Map<String, String>): SubAssOverrideMode =
        when (userOptions["sub-ass-override"]?.trim()?.lowercase()) {
            "force", "yes", "strip" -> SubAssOverrideMode.FORCE
            "scale" -> SubAssOverrideMode.SCALE_ONLY
            "no" -> SubAssOverrideMode.RESPECT
            else -> settings.subAssOverrideLevel
        }

    override fun onEvent(event: MpvEvent) {
        when (event) {
            is MpvEvent.DoubleProperty -> when (event.name) {
                "sub-delay" -> _subtitleDelaySec.value = event.value
                "audio-delay" -> _audioDelaySec.value = event.value
                "sub-scale" -> _subtitleScale.value = event.value
            }
            is MpvEvent.LongProperty -> when (event.name) {
                "sub-pos" -> _subtitlePositionPercent.value = event.value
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
        val clamped = (Math.round(delaySec * 10.0) / 10.0).coerceIn(SUB_DELAY_RANGE)
        _subtitleDelaySec.value = clamped
        bridge.setPropertyDouble("sub-delay", clamped)
    }

    override fun setAudioDelay(delaySec: Double) {
        val clamped = (Math.round(delaySec * 10.0) / 10.0).coerceIn(AUDIO_DELAY_RANGE)
        _audioDelaySec.value = clamped
        bridge.setPropertyDouble("audio-delay", clamped)
    }

    override fun setSubtitleScale(scale: Double) {
        val clamped = (Math.round(scale * 100.0) / 100.0).coerceIn(SUB_SCALE_RANGE)
        _subtitleScale.value = clamped
        bridge.setPropertyDouble("sub-scale", clamped)
    }

    override fun setSubtitlePosition(percent: Long) {
        val clamped = percent.coerceIn(SUB_POS_RANGE)
        _subtitlePositionPercent.value = clamped
        bridge.setPropertyLong("sub-pos", clamped)
    }

    override fun setSubAssOverride(mode: SubAssOverrideMode) {
        _subAssOverrideMode.value = mode
        bridge.setPropertyString("sub-ass-override", mode.persistedKey)
    }

    override fun setSubtitleCodepage(codepage: String) {
        val normalized = codepage.trim().ifBlank { SUBTITLE_CODEPAGE_AUTO }
        _subtitleCodepage.value = normalized
        bridge.setPropertyString("sub-codepage", normalized)
        bridge.command(arrayOf("sub-reload"))
    }

    override fun setSubtitleColor(colorHex: String) {
        val normalized = colorHex.trim().ifBlank { SUBTITLE_COLOR_WHITE }
        _subtitleColor.value = normalized
        bridge.setPropertyString("sub-color", normalized)
    }

    override fun setSubtitleBorderSize(size: Double) {
        val clamped = (Math.round(size * 10.0) / 10.0).coerceIn(SUB_BORDER_SIZE_RANGE)
        _subtitleBorderSize.value = clamped
        bridge.setPropertyDouble("sub-border-size", clamped)
    }

    override fun setSubtitleBackColor(colorHex: String) {
        val normalized = colorHex.trim().ifBlank { SUBTITLE_BACK_COLOR_TRANSPARENT }
        _subtitleBackColor.value = normalized
        bridge.setPropertyString("sub-back-color", normalized)
    }

    override fun resetDelays() {
        _subtitleDelaySec.value = 0.0
        _audioDelaySec.value = 0.0
        bridge.setPropertyDouble("sub-delay", 0.0)
        bridge.setPropertyDouble("audio-delay", 0.0)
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
