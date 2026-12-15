package dev.gyro.engine

import android.content.Context
import android.content.ContextWrapper
import dev.gyro.engine.api.AudioExtractResult
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MpvAudioPcmExtractorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var cacheDir: File
    private lateinit var testContext: Context

    @Before
    fun setUp() {
        val dir = tempFolder.newFolder("cache")
        cacheDir = dir
        testContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getCacheDir(): File = dir
        }
    }

    @Test
    fun normalizePcmS16LeBytes_alignsEvenBoundaryAndDropsTrailingOddByte() {
        assertArrayEquals(byteArrayOf(), normalizePcmS16LeBytes(byteArrayOf(0x7F)))
        assertArrayEquals(
            byteArrayOf(0x01, 0x02, 0x03, 0x04),
            normalizePcmS16LeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x7F)),
        )
    }

    @Test
    fun formatMpvHttpHeaderFields_encodesRawLinesAndPreservesPreEncoded() {
        assertNull(formatMpvHttpHeaderFields(null))
        assertNull(formatMpvHttpHeaderFields("   "))
        assertEquals(
            "%25%Authorization: Bearer abc,%11%Cookie: a=1",
            formatMpvHttpHeaderFields("Authorization: Bearer abc\r\nCookie: a=1\n"),
        )
        assertEquals(
            "%12%Cookie: b=2",
            formatMpvHttpHeaderFields(" %12%Cookie: b=2 "),
        )
    }

    @Test
    fun extractPcm_decodesSamplesComputesDurationAndCleansTempFile() = runBlocking {
        val fakeBridge = object : AudioExtractNativeBridge {
            var ensureLoadedCount = 0
            var capturedHeaders: String? = null
            var capturedTempPath: String? = null

            override fun ensureLoaded() {
                ensureLoadedCount++
            }

            override fun extractToFile(
                uri: String,
                outputPath: String,
                audioTrackIndex: Int,
                fromMs: Long,
                maxDurationMs: Long,
                httpHeaders: String?,
            ): Boolean {
                capturedHeaders = httpHeaders
                capturedTempPath = outputPath
                // Write 16,000 samples (32,000 bytes) = 1,000ms at 16kHz mono s16
                File(outputPath).writeBytes(ByteArray(32_000) { (it % 127).toByte() })
                return true
            }

            override fun cancelExtraction() = Unit
        }

        val extractor = MpvAudioPcmExtractor(testContext, fakeBridge)
        val segment = extractor.extractPcm(
            mediaUri = "http://127.0.0.1:8080/movie.mkv",
            audioTrackIndex = 2,
            fromMs = 5_000L,
            maxDurationMs = 10_000L,
            httpHeadersRaw = "Authorization: Bearer token",
        )

        assertNotNull(segment)
        assertEquals(5_000L, segment!!.startMs)
        assertEquals(6_000L, segment.endMs)
        assertEquals(16_000, segment.sampleRateHz)
        assertEquals(1, segment.channels)
        assertEquals(32_000, segment.pcm16.size)
        assertEquals(1, fakeBridge.ensureLoadedCount)
        assertEquals("%27%Authorization: Bearer token", fakeBridge.capturedHeaders)
        assertTrue(!File(fakeBridge.capturedTempPath!!).exists())
    }

    @Test
    fun extractPcm_returnsNullOnEmptyFileOrFailureAndForwardsCancel() = runBlocking {
        var cancelCalled = false
        val fakeBridge = object : AudioExtractNativeBridge {
            var shouldSucceed = true
            override fun ensureLoaded() = Unit
            override fun extractToFile(
                uri: String,
                outputPath: String,
                audioTrackIndex: Int,
                fromMs: Long,
                maxDurationMs: Long,
                httpHeaders: String?,
            ): Boolean {
                File(outputPath).writeBytes(ByteArray(0))
                return shouldSucceed
            }

            override fun cancelExtraction() {
                cancelCalled = true
            }
        }

        val extractor = MpvAudioPcmExtractor(testContext, fakeBridge)
        assertNull(extractor.extractPcm("file:///test.mp4", null, 0L, 5_000L))
        assertEquals(AudioExtractResult.EndOfStream, extractor.extractPcmResult("file:///test.mp4", null, 0L, 5_000L))

        fakeBridge.shouldSucceed = false
        assertNull(extractor.extractPcm("file:///test.mp4", 1, 0L, 5_000L))
        assertTrue(extractor.extractPcmResult("file:///test.mp4", 1, 0L, 5_000L) is AudioExtractResult.Failure)

        extractor.cancelActiveExtraction()
        assertTrue(cancelCalled)
    }
}
