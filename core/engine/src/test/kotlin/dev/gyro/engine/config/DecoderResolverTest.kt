package dev.gyro.engine.config

import dev.gyro.core.model.HWDEC_HARDWARE
import dev.gyro.core.model.HWDEC_SOFTWARE
import dev.gyro.core.model.UserSettings
import dev.gyro.engine.media.VideoDecodeCapability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The decoder ladder and the device memory meet in [DecoderResolver]; these tests pin down the
 * order they are consulted in, because a wrong order silently disables hardware decoding or
 * overrides a choice the user made on purpose.
 */
class DecoderResolverTest {

    private val fingerprint = "brand/model/build"

    private fun resolver(
        wedgedOn: String = "",
        verdict: VideoDecodeCapability.Verdict = VideoDecodeCapability.Verdict.CLAIMED,
    ): DecoderResolver {
        val facts = object : DeviceDecoderFacts {
            override val fingerprint: String? = this@DecoderResolverTest.fingerprint
            override fun capability(mime: String?, width: Int, height: Int) = verdict
        }
        return DecoderResolver(facts)
    }

    private fun settings(
        defaultHwdec: String = HWDEC_HARDWARE,
        wedgedOn: String = "",
    ) = UserSettings(defaultHwdec = defaultHwdec, hardwareDecodeWedgedOn = wedgedOn)

    // ---------- engine-wide configuration ----------

    @Test
    fun `a device that never wedged keeps the configured decoder`() {
        // No zero-copy support here, so "hardware" resolves to copy-back: the point is that it
        // stays hardware instead of collapsing to software.
        val decision = resolver().forConfiguration(settings(), zeroCopySafe = false)

        assertEquals(HwdecReason.CONFIGURED, decision.reason)
        assertEquals("mediacodec-copy", decision.value)
        assertFalse(decision.needsPerFileOption)
    }

    @Test
    fun `a build that wedged the core falls back to software`() {
        // Zero-copy counts as safe on purpose: the remembered wedge must win over the EGL probe,
        // because the probe only says the driver advertises the extension.
        val decision = resolver().forConfiguration(
            settings(wedgedOn = fingerprint),
            zeroCopySafe = true,
        )

        assertEquals(HwdecReason.DEVICE_WEDGED, decision.reason)
        assertEquals(HWDEC_SOFTWARE, decision.value)
    }

    @Test
    fun `a different fingerprint means a different build and the memory expires`() {
        val decision = resolver().forConfiguration(
            settings(defaultHwdec = "mediacodec-copy", wedgedOn = "brand/model/old-build"),
            zeroCopySafe = true,
        )

        assertEquals(HwdecReason.CONFIGURED, decision.reason)
        assertEquals("mediacodec-copy", decision.value)
    }

    @Test
    fun `a blank fingerprint cannot match a remembered one`() {
        // Unit tests and stripped-down builds report no fingerprint; a blank match would make
        // every device look like it had wedged.
        val facts = object : DeviceDecoderFacts {
            override val fingerprint: String? = ""
            override fun capability(mime: String?, width: Int, height: Int) =
                VideoDecodeCapability.Verdict.CLAIMED
        }
        val decision = DecoderResolver(facts).forConfiguration(
            settings(defaultHwdec = "", wedgedOn = "brand/model/build"),
            zeroCopySafe = true,
        )

        assertEquals(HwdecReason.CONFIGURED, decision.reason)
        assertEquals("$HWDEC_HARDWARE,mediacodec-copy", decision.value)
    }

    // ---------- per load ----------

    @Test
    fun `a format no hardware decoder claims runs on software`() {
        val decision = resolver(verdict = VideoDecodeCapability.Verdict.NO_HARDWARE).forLoad(
            configured = resolver().forConfiguration(settings(), zeroCopySafe = true),
            mime = "video/mp4",
            width = 1920,
            height = 1080,
        )

        assertEquals(HwdecReason.NO_HARDWARE_CLAIM, decision.reason)
        assertEquals(HWDEC_SOFTWARE, decision.value)
        // This is the only reason that becomes a per-file option.
        assertTrue(decision.needsPerFileOption)
    }

    @Test
    fun `a claimed format keeps the configured decoder without pinning it per file`() {
        val configured = resolver().forConfiguration(settings(), zeroCopySafe = true)
        val decision = resolver().forLoad(configured, "video/mp4", 1920, 1080)

        assertEquals(HwdecReason.CONFIGURED, decision.reason)
        assertEquals(configured.value, decision.value)
        assertFalse(decision.needsPerFileOption)
    }

    @Test
    fun `an unknown format is never gated`() {
        val configured = resolver().forConfiguration(settings(), zeroCopySafe = true)
        val decision = resolver(verdict = VideoDecodeCapability.Verdict.UNKNOWN)
            .forLoad(configured, null, 0, 0)

        assertEquals(configured, decision)
    }

    @Test
    fun `a forced-software file does not decide for the next one`() {
        // The regression this covers: reporting "software" for a file that could not decode on
        // hardware made the *next* file look like it was already on the cheapest decoder, so the
        // recovery ladder was skipped. Resolution carries no state between loads.
        val configured = resolver().forConfiguration(settings(), zeroCopySafe = true)
        val forced = resolver(verdict = VideoDecodeCapability.Verdict.NO_HARDWARE)
            .forLoad(configured, "video/mp4", 640, 480)
        assertEquals(HWDEC_SOFTWARE, forced.value)

        val next = resolver().forLoad(configured, "video/mp4", 1920, 1080)
        assertEquals(configured, next)
    }
}
