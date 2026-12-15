package dev.gyro.engine

import android.content.Context
import android.content.ContextWrapper
import dev.gyro.engine.api.AudioExtractResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FfmpegAudioPcmStreamFactoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var testContext: Context

    @Before
    fun setUp() {
        val dir = tempFolder.newFolder("cache")
        testContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getCacheDir(): java.io.File = dir
        }
    }

    @Test
    fun openReadSeekCancelAndClose_forwardsToBridgeWithPtsAndHeaders() = runBlocking {
        var closedHandle = 0L
        var cancelledHandle = 0L
        var seekTarget = -1L
        var capturedHeaders: String? = null
        var readCallCount = 0

        val fakeBridge = object : FfmpegAudioStreamBridge {
            override fun ensureLoaded() = Unit

            override fun openStream(
                uri: String,
                fd: Int,
                audioTrackIndex: Int,
                startMs: Long,
                httpHeaders: String?,
            ): Long {
                capturedHeaders = httpHeaders
                assertEquals(-1, fd)
                assertEquals(2, audioTrackIndex)
                assertEquals(1_500L, startMs)
                return 42L
            }

            override fun readStream(handle: Long, maxSamples: Int, outRangeMs: LongArray): ByteArray? {
                readCallCount++
                return if (readCallCount == 1) {
                    outRangeMs[0] = 1_500L
                    outRangeMs[1] = 2_500L
                    outRangeMs[2] = 16_000L
                    ByteArray(32_000) { 0x11 }
                } else {
                    ByteArray(0)
                }
            }

            override fun seekStream(handle: Long, positionMs: Long): Boolean {
                seekTarget = positionMs
                return true
            }

            override fun cancelStream(handle: Long) {
                cancelledHandle = handle
            }

            override fun closeStream(handle: Long) {
                closedHandle = handle
            }
        }

        val factory = FfmpegAudioPcmStreamFactory(testContext, fakeBridge)
        val stream = factory.openStream(
            mediaUri = "https://example.com/ep1.mkv",
            audioTrackIndex = 2,
            startMs = 1_500L,
            httpHeadersRaw = "Authorization: Bearer secret",
        )
        assertNotNull(stream)
        assertEquals("%28%Authorization: Bearer secret", capturedHeaders)

        val first = stream!!.readChunk(16_000)
        assertTrue(first is AudioExtractResult.Segment)
        val seg = (first as AudioExtractResult.Segment).segment
        assertEquals(1_500L, seg.startMs)
        assertEquals(2_500L, seg.endMs)
        assertEquals(32_000, seg.pcm16.size)

        val eof = stream.readChunk(16_000)
        assertEquals(AudioExtractResult.EndOfStream, eof)

        assertTrue(stream.seek(9_000L))
        assertEquals(9_000L, seekTarget)

        stream.close()
        assertEquals(42L, cancelledHandle)
        assertEquals(42L, closedHandle)
        assertTrue(stream.readChunk() is AudioExtractResult.Failure)
    }

    @Test
    fun openStream_returnsNullWhenNativeOpenFails() = runBlocking {
        val fakeBridge = object : FfmpegAudioStreamBridge {
            override fun ensureLoaded() = Unit
            override fun openStream(
                uri: String,
                fd: Int,
                audioTrackIndex: Int,
                startMs: Long,
                httpHeaders: String?,
            ): Long = 0L

            override fun readStream(handle: Long, maxSamples: Int, outRangeMs: LongArray): ByteArray? = null
            override fun seekStream(handle: Long, positionMs: Long): Boolean = false
            override fun cancelStream(handle: Long) = Unit
            override fun closeStream(handle: Long) = Unit
        }

        val factory = FfmpegAudioPcmStreamFactory(testContext, fakeBridge)
        assertNull(factory.openStream("file:///missing.mkv"))
    }
}
