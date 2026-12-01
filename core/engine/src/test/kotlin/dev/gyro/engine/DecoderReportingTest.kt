package dev.gyro.engine

import android.content.Context
import android.content.ContextWrapper
import dev.gyro.core.model.HWDEC_HARDWARE
import dev.gyro.core.model.HWDEC_SOFTWARE
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.engine.api.media.MediaItem
import dev.gyro.engine.config.DecoderResolver
import dev.gyro.engine.config.DeviceDecoderFacts
import dev.gyro.engine.config.HwdecValues
import dev.gyro.engine.media.VideoDecodeCapability
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * What the engine reports as "the decoder this file asks for".
 *
 * The value is what the recovery policy reads when no decoder has reported yet, so it has to
 * describe the file being loaded — not whatever the previous file needed.
 */
class DecoderReportingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val bridge = FakeMpvNativeBridge()

    /** A device whose codec table only claims formats at or above 1280x720. */
    private fun engine(): GyroPlayerEngine {
        val filesDir = tempFolder.newFolder("decoder_reporting_${System.nanoTime()}")
        val context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = filesDir
        }
        val facts = object : DeviceDecoderFacts {
            override val fingerprint: String? = "test-build"
            override fun capability(mime: String?, width: Int, height: Int) =
                if (width in 1 until 1280) {
                    VideoDecodeCapability.Verdict.NO_HARDWARE
                } else {
                    VideoDecodeCapability.Verdict.CLAIMED
                }
        }
        return GyroPlayerEngine(
            context = context,
            bridge = bridge,
            decoderResolver = DecoderResolver(facts),
        )
    }

    private val configuredHwdec: String
        get() = HwdecValues.forPersisted(HWDEC_HARDWARE, bridge.isZeroCopySafe())

    @Test
    fun `a file forced to software does not label the next file`() {
        val engine = engine()
        try {
            engine.warmUp()
            engine.attachSurface(Any())

            // Small file: no hardware decoder claims this size, so this load must run on software.
            engine.load(MediaItem(target = "file:///tmp/small.mp4", initialWidth = 640, initialHeight = 480))
            assertEquals(HWDEC_SOFTWARE, engine.state.value.hwdecRequested)

            // The next file is claimed by hardware. Reporting the previous "software" here would
            // make the recovery policy believe the cheapest decoder was already in use, and give
            // up without ever trying a cheaper rung.
            engine.load(MediaItem(target = "file:///tmp/large.mp4", initialWidth = 1920, initialHeight = 1080))
            assertEquals(configuredHwdec, engine.state.value.hwdecRequested)
        } finally {
            engine.release()
        }
    }

    @Test
    fun `the reported decoder follows the runtime switch`() {
        val engine = engine()
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load(MediaItem(target = "file:///tmp/large.mp4", initialWidth = 1920, initialHeight = 1080))
            assertEquals(configuredHwdec, engine.state.value.hwdecRequested)

            // A recovery decision or a manual switch outranks this load's own decision until the
            // configuration says otherwise.
            engine.setHwdec(HwdecMode.SOFTWARE)
            assertEquals(HWDEC_SOFTWARE, engine.state.value.hwdecRequested)
        } finally {
            engine.release()
        }
    }
}
