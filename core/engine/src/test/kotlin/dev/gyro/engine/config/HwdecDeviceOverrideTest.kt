package dev.gyro.engine.config

import dev.gyro.core.model.HWDEC_HARDWARE
import dev.gyro.core.model.HWDEC_SOFTWARE
import org.junit.Assert.assertEquals
import org.junit.Test

class HwdecDeviceOverrideTest {

    @Test
    fun `a device that never wedged keeps the configured decoder`() {
        // No zero-copy support on this device, so the configured "hardware" resolves to copy-back -
        // the point is that it stays hardware, not that it becomes software.
        assertEquals(
            "mediacodec-copy",
            HwdecValues.forDevice(
                persisted = HWDEC_HARDWARE,
                zeroCopySafe = false,
                wedgedOn = "",
                fingerprint = "brand/model/build",
            ),
        )
    }

    @Test
    fun `a build that wedged the core falls back to software`() {
        // Zero-copy is "safe" here on purpose: the override must win regardless of the EGL probe,
        // because the probe only says the driver advertises the extension.
        assertEquals(
            HWDEC_SOFTWARE,
            HwdecValues.forDevice(
                persisted = HWDEC_HARDWARE,
                zeroCopySafe = true,
                wedgedOn = "brand/model/build",
                fingerprint = "brand/model/build",
            ),
        )
    }

    @Test
    fun `a different fingerprint means a different build and the override expires`() {
        assertEquals(
            "mediacodec-copy",
            HwdecValues.forDevice(
                persisted = "mediacodec-copy",
                zeroCopySafe = true,
                wedgedOn = "brand/model/old-build",
                fingerprint = "brand/model/new-build",
            ),
        )
    }

    @Test
    fun `a blank fingerprint cannot match a remembered one`() {
        // Unit tests and stripped-down builds report no fingerprint; the override must not fire on
        // a blank match, or every device would look like it had wedged.
        assertEquals(
            "$HWDEC_HARDWARE,mediacodec-copy",
            HwdecValues.forDevice(
                persisted = "",
                zeroCopySafe = true,
                wedgedOn = "brand/model/build",
                fingerprint = "",
            ),
        )
    }
}
