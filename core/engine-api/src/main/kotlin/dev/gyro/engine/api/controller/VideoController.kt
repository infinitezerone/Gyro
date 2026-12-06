package dev.gyro.engine.api.controller

import dev.gyro.core.model.DebandStrength
import kotlinx.coroutines.flow.StateFlow

/**
 * Controller interface for video post-processing adjustments (deband, brightness, contrast, saturation).
 */
interface VideoController {
    val deband: StateFlow<Boolean>
    val debandStrength: StateFlow<DebandStrength>
    val deinterlace: StateFlow<Boolean>
    val brightness: StateFlow<Int>
    val contrast: StateFlow<Int>
    val saturation: StateFlow<Int>

    fun setDeband(enabled: Boolean)
    fun setDebandStrength(strength: DebandStrength)
    fun setDeinterlace(enabled: Boolean)
    fun setBrightness(value: Int)
    fun setContrast(value: Int)
    fun setSaturation(value: Int)
    fun resetColors()
}
