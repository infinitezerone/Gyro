package dev.gyro.engine.audio

import dev.gyro.core.model.AudioChannelMode
import dev.gyro.core.model.AudioPassthroughStatus
import dev.gyro.core.model.UserSettings
import dev.gyro.engine.EngineSubsystem
import dev.gyro.engine.MpvEvent
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.state.PlaybackStore
import dev.gyro.engine.trace.EngineLog
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Manages audio filtering, 0-200% volume overdrive, anti-clipping limiter,
 * speech normalization (night mode), and stereo downmixing.
 */
class AudioEffectsController(
    private val bridge: MpvNativeBridge,
    private val store: PlaybackStore = PlaybackStore(),
    private val outputProbe: AudioOutputProbe = AudioOutputProbe.None,
) : EngineSubsystem, dev.gyro.engine.api.controller.AudioController {

    companion object {
        const val FILTER_STEREO_DOWNMIX =
            "lavfi=[pan=stereo|c0=0.5*c2+0.707*c0+0.707*c4|c1=0.5*c2+0.707*c1+0.707*c5]"
        const val FILTER_STEREO_DOWNMIX_DIALOG_BOOST =
            "lavfi=[pan=stereo|c0=0.85*c2+0.55*c0+0.55*c4|c1=0.85*c2+0.55*c1+0.55*c5]"
        const val FILTER_DIALOGUE_BOOST =
            "lavfi=[equalizer=f=1200:width_type=o:width=1.5:g=3.0,equalizer=f=2800:width_type=o:width=1.5:g=2.5]"
        const val FILTER_CHANNEL_MONO =
            "lavfi=[pan=stereo|c0=0.5*c0+0.5*c1|c1=0.5*c0+0.5*c1]"
        const val FILTER_CHANNEL_LEFT =
            "lavfi=[pan=stereo|c0=c0|c1=c0]"
        const val FILTER_CHANNEL_RIGHT =
            "lavfi=[pan=stereo|c0=c1|c1=c1]"
        const val FILTER_HEADPHONE_CROSSFEED =
            "lavfi=[crossfeed=strength=0.45:range=0.6:slope=0.5:level_in=0.9:level_out=1.0]"
        const val FILTER_DYNAUDNORM =
            "lavfi=[dynaudnorm=f=200:g=15:m=10:r=0.9]"
        const val FILTER_ALIMITER =
            "lavfi=[alimiter=limit=0.95:attack=5:release=50:asc=true]"
    }

    private val _softwareVolume = store.property({ it.softwareVolume }) { s, v -> s.copy(softwareVolume = v) }
    override val softwareVolume: StateFlow<Double> = _softwareVolume.asStateFlow()

    private val _nightMode = store.property({ it.nightMode }) { s, v -> s.copy(nightMode = v) }
    override val nightMode: StateFlow<Boolean> = _nightMode.asStateFlow()

    private val _stereoDownmix = store.property({ it.stereoDownmix }) { s, v -> s.copy(stereoDownmix = v) }
    override val stereoDownmix: StateFlow<Boolean> = _stereoDownmix.asStateFlow()

    private val _audioNormalizeDownmix =
        store.property({ it.audioNormalizeDownmix }) { s, v -> s.copy(audioNormalizeDownmix = v) }
    override val audioNormalizeDownmix: StateFlow<Boolean> = _audioNormalizeDownmix.asStateFlow()

    private val _dialogueBoost =
        store.property({ it.dialogueBoost }) { s, v -> s.copy(dialogueBoost = v) }
    override val dialogueBoost: StateFlow<Boolean> = _dialogueBoost.asStateFlow()

    private val _headphoneCrossfeed =
        store.property({ it.headphoneCrossfeed }) { s, v -> s.copy(headphoneCrossfeed = v) }
    override val headphoneCrossfeed: StateFlow<Boolean> = _headphoneCrossfeed.asStateFlow()

    private val _audioChannelMode =
        store.property({ it.audioChannelMode }) { s, v -> s.copy(audioChannelMode = v) }
    override val audioChannelMode: StateFlow<AudioChannelMode> = _audioChannelMode.asStateFlow()

    private val _equalizerGains = store.property({ it.equalizerGains }) { s, v -> s.copy(equalizerGains = v) }
    override val equalizerGains: StateFlow<List<Double>> = _equalizerGains.asStateFlow()

    @Volatile
    var userBaseAf: String = ""

    private var unregisterDeviceListener: (() -> Unit)? = null
    private var passthroughControlledByUserConf: Boolean = false

    override fun registerObservers() {
        bridge.observeProperty("volume", MpvNativeBridge.Format.DOUBLE)
    }

    override fun onEngineInitialized(settings: UserSettings, userOptions: Map<String, String>) {
        ensureDeviceListenerRegistered()
        syncSoftwareVolumeBaseline(userOptions, previousUserOptions = null, seedCurrentValue = true)
        userBaseAf = userOptions.normalizedLookup("af") ?: ""
        val confSpdif = userOptions.normalizedLookup("audio-spdif")
        if (confSpdif != null) {
            passthroughControlledByUserConf = true
            val active = confSpdif.isAudioPassthroughActive()
            val codecs = if (active) {
                confSpdif.split(',').map(String::trim).filter(String::isNotEmpty)
            } else {
                emptyList()
            }
            store.update {
                it.copy(
                    audioPassthrough = active,
                    passthroughStatus = dev.gyro.engine.model.AudioPassthroughStatus(
                        enabled = active,
                        isSupported = true,
                        negotiatedCodecs = codecs,
                    ),
                )
            }
        } else {
            passthroughControlledByUserConf = false
            if (settings.audioPassthrough) {
                setAudioPassthrough(true)
            } else {
                refreshPassthroughProbeDisabled()
            }
        }
        val confNormalizeDownmix = userOptions.normalizedLookup("audio-normalize-downmix")
        if (confNormalizeDownmix != null) {
            _audioNormalizeDownmix.value = confNormalizeDownmix.isMpvTruthy()
        } else if (settings.audioNormalizeDownmix) {
            setAudioNormalizeDownmix(true)
        }
        if (hasActiveAudioFilters()) {
            syncAudioFilters()
        }
    }

    override fun onConfigChanged(
        previousSettings: UserSettings,
        newSettings: UserSettings,
        previousUserOptions: Map<String, String>,
        newUserOptions: Map<String, String>
    ) {
        syncSoftwareVolumeBaseline(newUserOptions, previousUserOptions = previousUserOptions, seedCurrentValue = false)
        val newBaseAf = newUserOptions.normalizedLookup("af") ?: ""
        val afChanged = newBaseAf != userBaseAf
        if (afChanged) {
            userBaseAf = newBaseAf
        }
        val prevSpdif = previousUserOptions.normalizedLookup("audio-spdif")
        val newSpdif = newUserOptions.normalizedLookup("audio-spdif")
        if (newSpdif != null) {
            passthroughControlledByUserConf = true
            if (prevSpdif != newSpdif) {
                val active = newSpdif.isAudioPassthroughActive()
                val codecs = if (active) {
                    newSpdif.split(',').map(String::trim).filter(String::isNotEmpty)
                } else {
                    emptyList()
                }
                store.update {
                    it.copy(
                        audioPassthrough = active,
                        passthroughStatus = dev.gyro.engine.model.AudioPassthroughStatus(
                            enabled = active,
                            isSupported = true,
                            negotiatedCodecs = codecs,
                        ),
                    )
                }
            }
        } else if (prevSpdif != null || previousSettings.audioPassthrough != newSettings.audioPassthrough) {
            passthroughControlledByUserConf = false
            setAudioPassthrough(newSettings.audioPassthrough)
        } else {
            passthroughControlledByUserConf = false
        }
        val prevNormalizeDownmix = previousUserOptions.normalizedLookup("audio-normalize-downmix")
        val newNormalizeDownmix = newUserOptions.normalizedLookup("audio-normalize-downmix")
        if (newNormalizeDownmix != null) {
            if (prevNormalizeDownmix != newNormalizeDownmix) {
                _audioNormalizeDownmix.value = newNormalizeDownmix.isMpvTruthy()
            }
        } else if (
            prevNormalizeDownmix != null ||
            previousSettings.audioNormalizeDownmix != newSettings.audioNormalizeDownmix
        ) {
            setAudioNormalizeDownmix(newSettings.audioNormalizeDownmix)
        }
        if (previousSettings.stereoDownmix != newSettings.stereoDownmix) {
            setStereoDownmix(newSettings.stereoDownmix)
        }
        if (previousSettings.audioChannelMode != newSettings.audioChannelMode) {
            setAudioChannelMode(newSettings.audioChannelModeValue)
        }
        if (previousSettings.dialogueBoost != newSettings.dialogueBoost) {
            setDialogueBoost(newSettings.dialogueBoost)
        }
        if (previousSettings.headphoneCrossfeed != newSettings.headphoneCrossfeed) {
            setHeadphoneCrossfeed(newSettings.headphoneCrossfeed)
        }
        if (previousSettings.equalizerGains != newSettings.equalizerGains) {
            setEqualizerGains(newSettings.equalizerGains)
        }
        if (previousSettings.nightMode != newSettings.nightMode) {
            setNightMode(newSettings.nightMode)
        } else if (afChanged) {
            syncAudioFilters()
        }
    }

    private fun syncSoftwareVolumeBaseline(
        userOptions: Map<String, String>,
        previousUserOptions: Map<String, String>?,
        seedCurrentValue: Boolean,
    ) {
        val current = store.current
        val newRaw = userOptions.normalizedLookup("volume")
        val baseline = newRaw?.trim()?.toDoubleOrNull()?.coerceIn(0.0, 200.0) ?: 100.0
        store.update {
            it.copy(
                softwareVolumeBaseline = baseline,
                softwareVolume = if (seedCurrentValue) baseline else it.softwareVolume,
            )
        }
        val removedWhileAtBaseline = previousUserOptions != null &&
            previousUserOptions.normalizedLookup("volume") != null &&
            newRaw == null &&
            current.softwareVolume == current.softwareVolumeBaseline
        if (removedWhileAtBaseline) {
            resetSoftwareGain()
        }
    }

    private fun Map<String, String>.normalizedLookup(key: String): String? =
        entries.firstOrNull { it.key.trim().lowercase() == key }?.value

    private fun String.isAudioPassthroughActive(): Boolean {
        val trimmed = trim()
        return trimmed.isNotEmpty() && !trimmed.equals("no", ignoreCase = true)
    }

    private fun String.isMpvTruthy(): Boolean {
        return when (trim().lowercase(Locale.ROOT)) {
            "yes", "true", "1" -> true
            else -> false
        }
    }

    override fun onEvent(event: MpvEvent) {
        when (event) {
            is MpvEvent.Lifecycle -> when (event.id) {
                MpvNativeBridge.Event.END_FILE, MpvNativeBridge.Event.SHUTDOWN -> resetSoftwareGain()
            }
            is MpvEvent.EndFile -> when (event.reason) {
                MpvNativeBridge.EndReason.EOF,
                MpvNativeBridge.EndReason.QUIT,
                MpvNativeBridge.EndReason.ERROR -> resetSoftwareGain()
            }
            is MpvEvent.DoubleProperty -> when (event.name) {
                "volume" -> onVolumePropertyChanged(event.value)
            }
            else -> Unit
        }
    }

    @Synchronized
    private fun onVolumePropertyChanged(value: Double) {
        val clamped = value.coerceIn(0.0, 200.0)
        if (clamped == _softwareVolume.value) return
        val limiterWasActive = needsLimiter()
        _softwareVolume.value = clamped
        if (needsLimiter() != limiterWasActive) updateAudioFilters()
    }

    override fun reset() {
        resetSoftwareGain()
    }

    fun observeEvents(scope: CoroutineScope): Job =
        scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            bridge.events.collect(::onEvent)
        }

    @Synchronized
    override fun setSoftwareVolume(gain: Double) {
        val clamped = gain.coerceIn(100.0, 200.0)
        if (clamped == _softwareVolume.value) return
        val limiterWasActive = needsLimiter()
        _softwareVolume.value = clamped
        bridge.setPropertyDouble("volume", clamped)
        // Rebuilding the filter graph tears down and re-creates every libavfilter node. Doing that
        // on every slider tick is what made dragging audibly and visually stutter: the limiter only
        // needs to appear/disappear at the 100% boundary, not on each intermediate gain.
        if (needsLimiter() != limiterWasActive) updateAudioFilters()
    }

    @Synchronized
    override fun setAudioPassthrough(enabled: Boolean) {
        val status = AudioPassthroughNegotiator.negotiate(enabled, outputProbe.probeActiveOutput())
        store.update {
            it.copy(
                audioPassthrough = enabled,
                passthroughStatus = status,
            )
        }
        val target = status.spdifOptionValue
        bridge.setPropertyString("audio-spdif", target)
        if (enabled) {
            val deviceLabel = status.outputDeviceName.ifBlank { "default" }
            if (status.isSupported) {
                EngineLog.i("AudioEffects", "Passthrough negotiated ($deviceLabel): $target")
            } else {
                EngineLog.w("AudioEffects", "Passthrough unsupported on '$deviceLabel'; falling back to PCM")
            }
        }
    }

    @Synchronized
    fun release() {
        unregisterDeviceListener?.invoke()
        unregisterDeviceListener = null
    }

    @Synchronized
    private fun ensureDeviceListenerRegistered() {
        if (unregisterDeviceListener != null) return
        unregisterDeviceListener = outputProbe.registerDeviceChangeListener {
            onAudioOutputDevicesChanged()
        }
    }

    @Synchronized
    private fun onAudioOutputDevicesChanged() {
        if (passthroughControlledByUserConf) return
        if (store.current.audioPassthrough) {
            setAudioPassthrough(true)
        } else {
            refreshPassthroughProbeDisabled()
        }
    }

    private fun refreshPassthroughProbeDisabled() {
        val status = AudioPassthroughNegotiator.negotiate(false, outputProbe.probeActiveOutput())
        store.update { it.copy(passthroughStatus = status) }
    }

    fun observeAudioPassthroughStatus(enabled: Flow<Boolean>): Flow<AudioPassthroughStatus> {
        val deviceUpdates = callbackFlow {
            trySend(Unit)
            val unregister = outputProbe.registerDeviceChangeListener {
                trySend(Unit)
            }
            awaitClose { unregister() }
        }
        return combine(enabled.distinctUntilChanged(), deviceUpdates) { isEnabled, _ ->
            AudioPassthroughNegotiator.negotiate(isEnabled, outputProbe.probeActiveOutput())
        }.distinctUntilChanged()
    }

    @Synchronized
    override fun resetSoftwareGain() {
        val baseline = store.current.softwareVolumeBaseline
        _softwareVolume.value = baseline
        bridge.setPropertyDouble("volume", baseline)
        updateAudioFilters()
    }

    @Synchronized
    override fun setNightMode(enabled: Boolean) {
        if (_nightMode.value == enabled) return
        _nightMode.value = enabled
        updateAudioFilters()
    }

    @Synchronized
    override fun setStereoDownmix(enabled: Boolean) {
        if (_stereoDownmix.value == enabled) return
        _stereoDownmix.value = enabled
        updateAudioFilters()
    }

    @Synchronized
    override fun setAudioNormalizeDownmix(enabled: Boolean) {
        _audioNormalizeDownmix.value = enabled
        bridge.setPropertyString("audio-normalize-downmix", if (enabled) "yes" else "no")
    }

    @Synchronized
    override fun setDialogueBoost(enabled: Boolean) {
        if (_dialogueBoost.value == enabled) return
        _dialogueBoost.value = enabled
        updateAudioFilters()
    }

    @Synchronized
    override fun setHeadphoneCrossfeed(enabled: Boolean) {
        if (_headphoneCrossfeed.value == enabled) return
        _headphoneCrossfeed.value = enabled
        updateAudioFilters()
    }

    @Synchronized
    override fun setAudioChannelMode(mode: AudioChannelMode) {
        if (_audioChannelMode.value == mode) return
        _audioChannelMode.value = mode
        updateAudioFilters()
    }

    internal fun normalizeEqualizerGains(gainsDb: List<Double>): List<Double> {
        val bands = dev.gyro.engine.api.controller.AudioController.EQUALIZER_BANDS
        val limit = dev.gyro.engine.api.controller.AudioController.EQUALIZER_GAIN_LIMIT_DB
        return bands.indices.map { index ->
            gainsDb.getOrNull(index)?.coerceIn(-limit, limit) ?: 0.0
        }
    }

    /**
     * Applies the ten band gains. Bands within 0.1 dB of flat are dropped from the chain so an
     * untouched equaliser costs nothing and does not risk a filter stage the platform rejects.
     */
    @Synchronized
    override fun setEqualizerGains(gainsDb: List<Double>) {
        val normalised = normalizeEqualizerGains(gainsDb)
        if (_equalizerGains.value == normalised) return
        _equalizerGains.value = normalised
        updateAudioFilters()
    }

    @Synchronized
    internal fun syncAudioFilters() = updateAudioFilters()

    @Synchronized
    private fun updateAudioFilters() {
        val activeFilters = ArrayList<String>(8)
        if (userBaseAf.isNotBlank()) {
            activeFilters.add(userBaseAf)
        }

        // Pipeline Stage 1: Downmixing (pan)
        if (_stereoDownmix.value) {
            activeFilters.add(
                if (_dialogueBoost.value) FILTER_STEREO_DOWNMIX_DIALOG_BOOST else FILTER_STEREO_DOWNMIX,
            )
        }

        // Pipeline Stage 2: Channel routing (mono / left / right)
        when (_audioChannelMode.value) {
            AudioChannelMode.STEREO -> Unit
            AudioChannelMode.MONO -> activeFilters.add(FILTER_CHANNEL_MONO)
            AudioChannelMode.LEFT -> activeFilters.add(FILTER_CHANNEL_LEFT)
            AudioChannelMode.RIGHT -> activeFilters.add(FILTER_CHANNEL_RIGHT)
        }

        // Pipeline Stage 3: Dialogue boost EQ
        if (_dialogueBoost.value) {
            activeFilters.add(FILTER_DIALOGUE_BOOST)
        }

        // Pipeline Stage 4: Equalisation (equalizer, one node per non-flat band). Placed before the
        // compressor so night mode reacts to what the user shaped, not the other way round.
        equalizerFilter()?.let(activeFilters::add)

        // Pipeline Stage 5: Headphone crossfeed (stereo only)
        if (_headphoneCrossfeed.value && _audioChannelMode.value == AudioChannelMode.STEREO) {
            activeFilters.add(FILTER_HEADPHONE_CROSSFEED)
        }

        // Pipeline Stage 6: Dynamic Range Normalization (dynaudnorm)
        if (_nightMode.value) {
            activeFilters.add(FILTER_DYNAUDNORM)
        }

        // Pipeline Stage 7: Brickwall Anti-Clipping Limiter (alimiter)
        if (needsLimiter()) {
            activeFilters.add(FILTER_ALIMITER)
        }

        val afChain = activeFilters.joinToString(",")
        bridge.setPropertyString("af", afChain)
    }

    private fun hasActiveAudioFilters(): Boolean {
        val hasClassicFilters = _nightMode.value ||
            _stereoDownmix.value ||
            _equalizerGains.value.any { kotlin.math.abs(it) > 0.1 }
        val hasEnhancedFilters = _dialogueBoost.value ||
            _headphoneCrossfeed.value ||
            _audioChannelMode.value != AudioChannelMode.STEREO
        return hasClassicFilters || hasEnhancedFilters
    }

    private fun hasEqualizerBoost(): Boolean = _equalizerGains.value.any { it > 0.1 }

    private fun needsLimiter(): Boolean =
        _softwareVolume.value > 100.0 || hasEqualizerBoost() || _dialogueBoost.value

    /**
     * One `equalizer` node per non-flat band, joined into a single lavfi graph.
     *
     * This only works because the bundled libavfilter was replaced with a complete build: the
     * original AAR shipped a 138 KB libavfilter in which `equalizer`, `bass` and `superequalizer`
     * were all absent, and any of them took the whole audio graph down with "No such filter".
     * Bands share a 1.0-octave width matching ISO ten-band octave spacing so adjacent bands
     * sum smoothly without excessive low-end buildup.
     */
    private fun equalizerFilter(): String? {
        val bands = dev.gyro.engine.api.controller.AudioController.EQUALIZER_BANDS
        val nodes = bands.zip(_equalizerGains.value)
            .filter { (_, gain) -> kotlin.math.abs(gain) > 0.1 }
            .map { (freq, gain) ->
                "equalizer=f=${freq.toInt()}:width_type=o:width=1.0:g=${String.format(Locale.US, "%.1f", gain)}"
            }
        if (nodes.isEmpty()) return null
        return "lavfi=[${nodes.joinToString(",")}]"
    }
}
