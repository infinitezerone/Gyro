package dev.gyro.engine.video

import dev.gyro.core.model.DebandStrength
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
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Manages video post-processing adjustments (deband, brightness, contrast, saturation).
 */
class VideoEffectsController(
    private val bridge: MpvNativeBridge,
    private val store: PlaybackStore = PlaybackStore()
) : EngineSubsystem, dev.gyro.engine.api.controller.VideoController {

    private val _deband = store.property({ it.deband }) { s, v -> s.copy(deband = v) }
    override val deband: StateFlow<Boolean> = _deband.asStateFlow()

    private val _debandStrength = store.property({ it.debandStrength }) { s, v -> s.copy(debandStrength = v) }
    override val debandStrength: StateFlow<DebandStrength> = _debandStrength.asStateFlow()

    private val _deinterlace = store.property({ it.deinterlace }) { s, v -> s.copy(deinterlace = v) }
    override val deinterlace: StateFlow<Boolean> = _deinterlace.asStateFlow()

    private val _brightness = store.property({ it.brightness }) { s, v -> s.copy(brightness = v) }
    override val brightness: StateFlow<Int> = _brightness.asStateFlow()

    private val _contrast = store.property({ it.contrast }) { s, v -> s.copy(contrast = v) }
    override val contrast: StateFlow<Int> = _contrast.asStateFlow()

    private val _saturation = store.property({ it.saturation }) { s, v -> s.copy(saturation = v) }
    override val saturation: StateFlow<Int> = _saturation.asStateFlow()

    override fun registerObservers() {
        bridge.observeProperty("deband", MpvNativeBridge.Format.FLAG)
        bridge.observeProperty("deinterlace", MpvNativeBridge.Format.FLAG)
        bridge.observeProperty("brightness", MpvNativeBridge.Format.INT64)
        bridge.observeProperty("contrast", MpvNativeBridge.Format.INT64)
        bridge.observeProperty("saturation", MpvNativeBridge.Format.INT64)
    }

    override fun onEvent(event: MpvEvent) {
        when (event) {
            is MpvEvent.FlagProperty -> when (event.name) {
                "deband" -> onDebandPropertyChanged(event.value)
                "deinterlace" -> _deinterlace.value = event.value
            }
            is MpvEvent.LongProperty -> when (event.name) {
                "brightness", "contrast", "saturation" ->
                    onColorPropertyChanged(event.name, event.value.toInt())
            }
            else -> Unit
        }
    }

    override fun reset() {
        resetColors()
    }

    fun observeEvents(scope: CoroutineScope): Job =
        scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            bridge.events.collect(::onEvent)
        }

    override fun setDeband(enabled: Boolean) {
        _deband.value = enabled
        bridge.setPropertyBoolean("deband", enabled)
    }

    override fun setDebandStrength(strength: DebandStrength) {
        _debandStrength.value = strength
        _deband.value = strength.enabled
        bridge.setPropertyBoolean("deband", strength.enabled)
        // Skip sub-options when OFF: mpv rejects deband-radius=0 (min is 1) and ignores them
        // while deband=no.
        if (strength.enabled) {
            bridge.setPropertyDouble("deband-radius", strength.radius.toDouble())
            bridge.setPropertyDouble("deband-iterations", strength.iterations.toDouble())
            bridge.setPropertyDouble("deband-threshold", strength.thresholds.toDouble())
            bridge.setPropertyDouble("deband-grain", strength.grain.toDouble())
        }
    }

    override fun setDeinterlace(enabled: Boolean) {
        _deinterlace.value = enabled
        bridge.setPropertyBoolean("deinterlace", enabled)
    }

    override fun setBrightness(value: Int) {
        val clamped = value.coerceIn(-100, 100)
        _brightness.value = clamped
        bridge.setPropertyLong("brightness", clamped.toLong())
    }

    override fun setContrast(value: Int) {
        val clamped = value.coerceIn(-100, 100)
        _contrast.value = clamped
        bridge.setPropertyLong("contrast", clamped.toLong())
    }

    override fun setSaturation(value: Int) {
        val clamped = value.coerceIn(-100, 100)
        _saturation.value = clamped
        bridge.setPropertyLong("saturation", clamped.toLong())
    }

    override fun resetColors() {
        setBrightness(0)
        setContrast(0)
        setSaturation(0)
    }

    fun onDebandPropertyChanged(enabled: Boolean) {
        _deband.value = enabled
    }

    fun onColorPropertyChanged(name: String, value: Int) {
        val clamped = value.coerceIn(-100, 100)
        when (name) {
            "brightness" -> _brightness.value = clamped
            "contrast" -> _contrast.value = clamped
            "saturation" -> _saturation.value = clamped
        }
    }
}
