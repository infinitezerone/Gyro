package dev.gyro.engine.api.controller

import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SubAssOverrideMode
import kotlinx.coroutines.flow.StateFlow

/**
 * Controller interface for subtitle and audio delay calibration, subtitle scale, and subtitle position.
 */
interface TuningController {
    val subtitleDelaySec: StateFlow<Double>
    val secondarySubDelaySec: StateFlow<Double>
        get() = kotlinx.coroutines.flow.MutableStateFlow(0.0)
    val audioDelaySec: StateFlow<Double>
    val subtitleScale: StateFlow<Double>
    val subtitlePositionPercent: StateFlow<Long>
    val secondarySubPositionPercent: StateFlow<Long>
        get() = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val subAssOverrideMode: StateFlow<SubAssOverrideMode>
        get() = kotlinx.coroutines.flow.MutableStateFlow(SubAssOverrideMode.RESPECT)
    val subtitleCodepage: StateFlow<String> get() = kotlinx.coroutines.flow.MutableStateFlow(SUBTITLE_CODEPAGE_AUTO)
    val subtitleColor: StateFlow<String> get() = kotlinx.coroutines.flow.MutableStateFlow(SUBTITLE_COLOR_WHITE)
    val subtitleBorderSize: StateFlow<Double> get() = kotlinx.coroutines.flow.MutableStateFlow(SUBTITLE_BORDER_SIZE_DEFAULT)
    val subtitleBackColor: StateFlow<String> get() = kotlinx.coroutines.flow.MutableStateFlow(SUBTITLE_BACK_COLOR_TRANSPARENT)
    val mpvConfOverriddenKeys: StateFlow<Set<String>> get() = kotlinx.coroutines.flow.MutableStateFlow(emptySet())

    fun setSubtitleDelay(delaySec: Double)
    fun setSecondarySubDelay(delaySec: Double) {}
    fun setAudioDelay(delaySec: Double)
    fun setSubtitleScale(scale: Double)
    fun setSubtitlePosition(percent: Long)
    fun setSubtitlePosition(percent: Int) = setSubtitlePosition(percent.toLong())
    fun setSecondarySubPosition(percent: Long) {}
    fun setSubAssOverride(mode: SubAssOverrideMode) {}
    fun setSubtitleCodepage(codepage: String) {}
    fun setSubtitleFont(family: String) {}
    fun setSubtitleColor(colorHex: String) {}
    fun setSubtitleBorderSize(size: Double) {}
    fun setSubtitleBackColor(colorHex: String) {}
    fun resetDelays()
}
