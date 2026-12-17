package dev.gyro.engine.audio

import android.media.AudioFormat
import dev.gyro.core.model.UserSettings
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.engine.state.PlaybackStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioPassthroughNegotiatorTest {

    @Test
    fun negotiate_selectsOnlySupportedCompressedEncodings() {
        val status = AudioPassthroughNegotiator.negotiate(
            enabled = true,
            capabilities = AudioOutputCapabilities(
                deviceName = "Living Room Soundbar",
                isExternalDigitalOutput = true,
                reportedEncodings = setOf(
                    AudioFormat.ENCODING_PCM_16BIT,
                    AudioFormat.ENCODING_AC3,
                    AudioFormat.ENCODING_E_AC3_JOC,
                ),
            ),
        )
        assertTrue(status.enabled)
        assertTrue(status.isSupported)
        assertEquals(listOf("ac3", "eac3"), status.negotiatedCodecs)
        assertEquals("ac3,eac3", status.spdifOptionValue)
        assertEquals("Living Room Soundbar", status.outputDeviceName)
    }

    @Test
    fun negotiate_fallsBackToPcmWhenDeviceReportsOnlyPcm() {
        val status = AudioPassthroughNegotiator.negotiate(
            enabled = true,
            capabilities = AudioOutputCapabilities(
                deviceName = "Pixel Buds",
                isExternalDigitalOutput = false,
                reportedEncodings = setOf(AudioFormat.ENCODING_PCM_16BIT),
            ),
        )
        assertTrue(status.enabled)
        assertFalse(status.isSupported)
        assertTrue(status.negotiatedCodecs.isEmpty())
        assertEquals("", status.spdifOptionValue)
    }

    @Test
    fun negotiate_allowsDefaultFallbackForExternalDigitalWithEmptyEncodings() {
        val status = AudioPassthroughNegotiator.negotiate(
            enabled = true,
            capabilities = AudioOutputCapabilities(
                deviceName = "HDMI Out",
                isExternalDigitalOutput = true,
                reportedEncodings = emptySet(),
            ),
        )
        assertTrue(status.isSupported)
        assertEquals(AudioPassthroughNegotiator.DEFAULT_FALLBACK_SPDIF_CODECS, status.negotiatedCodecs)
    }

    @Test
    fun controller_renegotiatesOnHotPlugAndCleansUpOnRelease() {
        val bridge = FakeMpvNativeBridge()
        val store = PlaybackStore()
        var currentCaps: AudioOutputCapabilities? = AudioOutputCapabilities(
            deviceName = "Phone Speaker",
            isExternalDigitalOutput = false,
            reportedEncodings = setOf(AudioFormat.ENCODING_PCM_16BIT),
        )
        var deviceChangeTrigger: (() -> Unit)? = null
        var unregistered = false
        val probe = object : AudioOutputProbe {
            override fun probeActiveOutput(): AudioOutputCapabilities? = currentCaps
            override fun registerDeviceChangeListener(onChanged: () -> Unit): () -> Unit {
                deviceChangeTrigger = onChanged
                return { unregistered = true }
            }
        }
        val controller = AudioEffectsController(bridge, store, probe)
        controller.onEngineInitialized(UserSettings(audioPassthrough = true), emptyMap())

        // Phone speaker -> fallback to PCM ("")
        assertEquals("", bridge.properties["audio-spdif"])
        assertFalse(store.current.passthroughStatus.isSupported)

        // Plug in HDMI receiver supporting AC3 + DTS
        currentCaps = AudioOutputCapabilities(
            deviceName = "AVR HDMI",
            isExternalDigitalOutput = true,
            reportedEncodings = setOf(AudioFormat.ENCODING_AC3, AudioFormat.ENCODING_DTS),
        )
        deviceChangeTrigger?.invoke()

        assertEquals("ac3,dts", bridge.properties["audio-spdif"])
        assertTrue(store.current.passthroughStatus.isSupported)
        assertEquals(listOf("ac3", "dts"), store.current.passthroughStatus.negotiatedCodecs)

        controller.release()
        assertTrue(unregistered)
    }
}
