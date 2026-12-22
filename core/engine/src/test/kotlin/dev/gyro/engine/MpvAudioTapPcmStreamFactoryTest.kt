package dev.gyro.engine

import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.engine.api.AudioExtractResult
import dev.gyro.engine.api.AudioPcmStream
import dev.gyro.engine.api.AudioPcmStreamFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvAudioTapPcmStreamFactoryTest {

    private class FakeTapBridge(
        var available: Boolean = true,
        var openHandle: Long = 7L,
        var nextRead: ByteArray? = null,
    ) : MpvAudioTapBridge {
        var loadedCount = 0
        var lastStartMs = -1L
        var cancelledHandle = -1L
        var closedHandle = -1L

        override fun ensureLoaded() {
            loadedCount++
        }

        override fun isAvailable(): Boolean = available

        override fun openTap(startMs: Long): Long {
            lastStartMs = startMs
            return openHandle
        }

        override fun readTap(handle: Long, maxSamples: Int): ByteArray? = nextRead

        override fun cancelTap(handle: Long) {
            cancelledHandle = handle
        }

        override fun closeTap(handle: Long) {
            closedHandle = handle
        }
    }

    private fun framedPcm(startMs: Long, endMs: Long, pcm: ByteArray): ByteArray =
        ByteBuffer.allocate(16 + pcm.size)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putLong(startMs)
            .putLong(endMs)
            .put(pcm)
            .array()

    @Test
    fun openStream_parsesFramedPcmAndLifecycle() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val pcm = byteArrayOf(1, 0, 2, 0, 3, 0, 4, 0)
        val bridge = FakeTapBridge(
            available = true,
            openHandle = 42L,
            nextRead = framedPcm(1200L, 1250L, pcm),
        )
        val factory = MpvAudioTapPcmStreamFactory(bridge = bridge, ioDispatcher = dispatcher)

        val stream = factory.openStream("https://example.com/video.mkv", audioTrackIndex = 1, startMs = 1200L)
        assertNotNull(stream)
        assertEquals("mpv_tap", stream!!.sourceId)
        assertEquals(1, bridge.loadedCount)
        assertEquals(1200L, bridge.lastStartMs)

        val result = stream.readChunk(16_000)
        assertTrue(result is AudioExtractResult.Segment)
        val seg = (result as AudioExtractResult.Segment).segment
        assertEquals(1200L, seg.startMs)
        assertEquals(1250L, seg.endMs)
        assertEquals(16_000, seg.sampleRateHz)
        assertEquals(1, seg.channels)
        assertArrayEquals(pcm, seg.pcm16)

        assertFalse(stream.seek(5000L))

        bridge.nextRead = ByteArray(0)
        assertEquals(AudioExtractResult.EndOfStream, stream.readChunk(16_000))

        stream.cancel()
        assertEquals(42L, bridge.cancelledHandle)

        stream.close()
        assertEquals(42L, bridge.closedHandle)
    }

    @Test
    fun openStream_returnsNullWhenUnavailableOrBlankUri() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val unavailable = FakeTapBridge(available = false)
        val factory = MpvAudioTapPcmStreamFactory(bridge = unavailable, ioDispatcher = dispatcher)

        assertNull(factory.openStream("file:///movie.mkv"))
        assertNull(factory.openStream("   "))
    }

    @Test
    fun compositeFactory_fallsBackToSecondaryWhenTapUnavailable() = runTest {
        val fallbackStream = object : AudioPcmStream {
            override suspend fun readChunk(maxSamples: Int): AudioExtractResult =
                AudioExtractResult.Segment(
                    AudioPcmSegment(0L, 100L, 16_000, 1, byteArrayOf(0, 0)),
                )

            override suspend fun seek(positionMs: Long): Boolean = true
            override fun cancel() = Unit
            override fun close() = Unit
        }
        var fallbackCalled = false
        val primary = object : AudioPcmStreamFactory {
            override suspend fun openStream(
                mediaUri: String,
                audioTrackIndex: Int?,
                startMs: Long,
                httpHeadersRaw: String?,
            ): AudioPcmStream? = null
        }
        val fallback = object : AudioPcmStreamFactory {
            override suspend fun openStream(
                mediaUri: String,
                audioTrackIndex: Int?,
                startMs: Long,
                httpHeadersRaw: String?,
            ): AudioPcmStream? {
                fallbackCalled = true
                return fallbackStream
            }
        }

        val composite = CompositeAudioPcmStreamFactory(primary, fallback)
        val opened = composite.openStream("https://example.com/stream.mkv")

        assertTrue(fallbackCalled)
        assertSame(fallbackStream, opened)
    }

    @Test
    fun compositeFactory_prefersPrimaryWhenAvailable() = runTest {
        val primaryStream = object : AudioPcmStream {
            override suspend fun readChunk(maxSamples: Int): AudioExtractResult = AudioExtractResult.EndOfStream
            override suspend fun seek(positionMs: Long): Boolean = false
            override fun cancel() = Unit
            override fun close() = Unit
        }
        var fallbackCalled = false
        val primary = object : AudioPcmStreamFactory {
            override suspend fun openStream(
                mediaUri: String,
                audioTrackIndex: Int?,
                startMs: Long,
                httpHeadersRaw: String?,
            ): AudioPcmStream? = primaryStream
        }
        val fallback = object : AudioPcmStreamFactory {
            override suspend fun openStream(
                mediaUri: String,
                audioTrackIndex: Int?,
                startMs: Long,
                httpHeadersRaw: String?,
            ): AudioPcmStream? {
                fallbackCalled = true
                return null
            }
        }

        val composite = CompositeAudioPcmStreamFactory(primary, fallback)
        val opened = composite.openStream("https://example.com/stream.mkv")

        assertFalse(fallbackCalled)
        assertSame(primaryStream, opened)
    }
}
