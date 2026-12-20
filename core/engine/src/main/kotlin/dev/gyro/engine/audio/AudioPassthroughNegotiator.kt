package dev.gyro.engine.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import dev.gyro.engine.model.AudioPassthroughStatus

/**
 * Snapshot of the active Android audio sink's bitstream capabilities.
 */
data class AudioOutputCapabilities(
    val deviceName: String = "",
    val isExternalDigitalOutput: Boolean = false,
    val reportedEncodings: Set<Int> = emptySet(),
)

/**
 * Probes the platform's active audio output sink and notifies on route changes.
 */
interface AudioOutputProbe {
    fun probeActiveOutput(): AudioOutputCapabilities?
    fun registerDeviceChangeListener(onChanged: () -> Unit): () -> Unit = {}

    companion object {
        val None: AudioOutputProbe = object : AudioOutputProbe {
            override fun probeActiveOutput(): AudioOutputCapabilities? = null
        }
    }
}

/**
 * Android [AudioManager] / [AudioDeviceInfo] probe using API 33+ routed-device lookup when
 * available and falling back to sink priority ordering on API 29-32.
 */
class AndroidAudioOutputProbe(
    context: Context,
    private val audioManager: AudioManager? = runCatching {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }.getOrNull(),
) : AudioOutputProbe {

    companion object {
        private val MEDIA_ATTRIBUTES: AudioAttributes by lazy {
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
        }

        private val EXTERNAL_DIGITAL_TYPES: Set<Int> = buildSet {
            add(AudioDeviceInfo.TYPE_HDMI)
            add(AudioDeviceInfo.TYPE_HDMI_ARC)
            add(AudioDeviceInfo.TYPE_LINE_DIGITAL)
            add(AudioDeviceInfo.TYPE_USB_DEVICE)
            add(AudioDeviceInfo.TYPE_USB_HEADSET)
            add(AudioDeviceInfo.TYPE_USB_ACCESSORY)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(AudioDeviceInfo.TYPE_HDMI_EARC)
            }
        }

        private fun sinkPriority(type: Int): Int = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_HDMI_EARC -> 100
            type == AudioDeviceInfo.TYPE_HDMI_ARC -> 95
            type == AudioDeviceInfo.TYPE_HDMI -> 90
            type == AudioDeviceInfo.TYPE_LINE_DIGITAL -> 85
            type == AudioDeviceInfo.TYPE_USB_HEADSET || type == AudioDeviceInfo.TYPE_USB_DEVICE -> 75
            type == AudioDeviceInfo.TYPE_USB_ACCESSORY -> 70
            type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> 60
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET -> 58
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_SPEAKER -> 56
            type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || type == AudioDeviceInfo.TYPE_WIRED_HEADSET -> 50
            type == AudioDeviceInfo.TYPE_LINE_ANALOG -> 45
            type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> 20
            else -> 10
        }

        private fun isIgnoredSinkType(type: Int): Boolean =
            type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE || type == AudioDeviceInfo.TYPE_TELEPHONY
    }

    override fun probeActiveOutput(): AudioOutputCapabilities? {
        val manager = audioManager ?: return null
        val routed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { manager.getAudioDevicesForAttributes(MEDIA_ATTRIBUTES) }.getOrNull().orEmpty()
        } else {
            emptyList()
        }
        val candidates = routed.ifEmpty {
            runCatching { manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }
                .getOrDefault(emptyList())
        }
            .filter { it.isSink && !isIgnoredSinkType(it.type) }

        val active = candidates.maxByOrNull { sinkPriority(it.type) } ?: return null
        val encodings = runCatching { active.encodings.toSet() }.getOrDefault(emptySet())
        val name = runCatching { active.productName?.toString()?.trim().orEmpty() }.getOrDefault("")
        return AudioOutputCapabilities(
            deviceName = name,
            isExternalDigitalOutput = active.type in EXTERNAL_DIGITAL_TYPES,
            reportedEncodings = encodings,
        )
    }

    override fun registerDeviceChangeListener(onChanged: () -> Unit): () -> Unit {
        val manager = audioManager ?: return {}
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                if (addedDevices.any { it.isSink }) onChanged()
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                if (removedDevices.any { it.isSink }) onChanged()
            }
        }
        val handler = runCatching { Looper.getMainLooper() }.getOrNull()?.let(::Handler)
        val registered = runCatching {
            manager.registerAudioDeviceCallback(callback, handler)
            true
        }.getOrDefault(false)
        if (!registered) return {}
        return {
            runCatching { manager.unregisterAudioDeviceCallback(callback) }
        }
    }
}

/**
 * Pure negotiation logic mapping [AudioOutputCapabilities] to mpv `--audio-spdif` codecs.
 */
object AudioPassthroughNegotiator {
    val DEFAULT_FALLBACK_SPDIF_CODECS: List<String> = listOf(
        "ac3",
        "eac3",
        "dts-hd",
        "truehd",
        "dtse",
    )

    fun negotiate(
        enabled: Boolean,
        capabilities: AudioOutputCapabilities?,
    ): AudioPassthroughStatus {
        val deviceName = capabilities?.deviceName.orEmpty()
        if (!enabled) {
            return AudioPassthroughStatus(
                enabled = false,
                isSupported = true,
                negotiatedCodecs = emptyList(),
                outputDeviceName = deviceName,
            )
        }
        if (capabilities == null) {
            return AudioPassthroughStatus(
                enabled = true,
                isSupported = true,
                negotiatedCodecs = DEFAULT_FALLBACK_SPDIF_CODECS,
                outputDeviceName = "",
            )
        }

        val matched = mapEncodingsToSpdifCodecs(capabilities.reportedEncodings)
        if (matched.isNotEmpty()) {
            return AudioPassthroughStatus(
                enabled = true,
                isSupported = true,
                negotiatedCodecs = matched,
                outputDeviceName = deviceName,
            )
        }

        // Some external HDMI/ARC drivers report an empty encoding array when EDID isn't parsed.
        if (capabilities.reportedEncodings.isEmpty() && capabilities.isExternalDigitalOutput) {
            return AudioPassthroughStatus(
                enabled = true,
                isSupported = true,
                negotiatedCodecs = DEFAULT_FALLBACK_SPDIF_CODECS,
                outputDeviceName = deviceName,
            )
        }

        return AudioPassthroughStatus(
            enabled = true,
            isSupported = false,
            negotiatedCodecs = emptyList(),
            outputDeviceName = deviceName,
        )
    }

    internal fun mapEncodingsToSpdifCodecs(encodings: Set<Int>): List<String> {
        if (encodings.isEmpty()) return emptyList()
        val result = ArrayList<String>(5)
        if (AudioFormat.ENCODING_AC3 in encodings) {
            result.add("ac3")
        }
        if (AudioFormat.ENCODING_E_AC3 in encodings || AudioFormat.ENCODING_E_AC3_JOC in encodings) {
            result.add("eac3")
        }
        if (AudioFormat.ENCODING_DTS_HD in encodings) {
            result.add("dts-hd")
        }
        if (AudioFormat.ENCODING_DTS in encodings) {
            result.add("dts")
        }
        if (AudioFormat.ENCODING_DOLBY_TRUEHD in encodings) {
            result.add("truehd")
        }
        return result
    }
}
