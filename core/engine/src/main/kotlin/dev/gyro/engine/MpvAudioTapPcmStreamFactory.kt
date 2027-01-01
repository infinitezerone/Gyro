package dev.gyro.engine

import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.engine.api.AudioExtractResult
import dev.gyro.engine.api.AudioPcmStream
import dev.gyro.engine.api.AudioPcmStreamFactory
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal interface MpvAudioTapBridge {
    fun ensureLoaded()
    fun isAvailable(): Boolean
    fun openTap(startMs: Long): Long
    fun readTap(handle: Long, maxSamples: Int): ByteArray?
    fun cancelTap(handle: Long)
    fun closeTap(handle: Long)
}

internal object GyroMpvAudioTapBridge : MpvAudioTapBridge {
    override fun ensureLoaded() {
        GyroNative.preload()
    }

    override fun isAvailable(): Boolean = GyroNative.isMpvAudioTapAvailable()

    override fun openTap(startMs: Long): Long = GyroNative.openMpvAudioTap(startMs)

    override fun readTap(handle: Long, maxSamples: Int): ByteArray? =
        GyroNative.readMpvAudioTap(handle, maxSamples)

    override fun cancelTap(handle: Long) {
        GyroNative.cancelMpvAudioTap(handle)
    }

    override fun closeTap(handle: Long) {
        GyroNative.closeMpvAudioTap(handle)
    }
}

/**
 * [AudioPcmStreamFactory] based on tapping the main `libmpv` demuxer audio packets.
 *
 * Reuses the main player's single network connection and read-ahead buffer: no second fetch, no doubled traffic.
 */
class MpvAudioTapPcmStreamFactory internal constructor(
    private val bridge: MpvAudioTapBridge = GyroMpvAudioTapBridge,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AudioPcmStreamFactory {

    constructor() : this(
        bridge = GyroMpvAudioTapBridge,
        ioDispatcher = Dispatchers.IO,
    )

    override suspend fun openStream(
        mediaUri: String,
        audioTrackIndex: Int?,
        startMs: Long,
        httpHeadersRaw: String?,
    ): AudioPcmStream? = withContext(ioDispatcher) {
        if (mediaUri.isBlank()) return@withContext null
        try {
            bridge.ensureLoaded()
            if (!bridge.isAvailable()) return@withContext null
            val handle = bridge.openTap(startMs.coerceAtLeast(0L))
            if (handle <= 0L) return@withContext null
            MpvAudioTapPcmStream(
                handle = handle,
                bridge = bridge,
                ioDispatcher = ioDispatcher,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }
    }
}

internal fun normalizePcmS16LeBytes(bytes: ByteArray): ByteArray {
    val alignedLen = bytes.size and 1.inv()
    return when {
        alignedLen == 0 -> ByteArray(0)
        alignedLen == bytes.size -> bytes
        else -> bytes.copyOf(alignedLen)
    }
}

private class MpvAudioTapPcmStream(
    private val handle: Long,
    private val bridge: MpvAudioTapBridge,
    private val ioDispatcher: CoroutineDispatcher,
) : AudioPcmStream {

    private val opMutex = Mutex()
    private val closed = AtomicBoolean(false)

    override val sourceId: String = "mpv_tap"

    override suspend fun readChunk(maxSamples: Int): AudioExtractResult {
        if (closed.get()) return AudioExtractResult.Failure("Stream is closed")
        val cancelRegistration = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                bridge.cancelTap(handle)
            }
        }
        return try {
            opMutex.withLock {
                if (closed.get()) return@withLock AudioExtractResult.Failure("Stream is closed")
                withContext(ioDispatcher) {
                    val framed = bridge.readTap(handle, maxSamples.coerceAtLeast(1))
                        ?: return@withContext AudioExtractResult.Failure("MPV audio tap read failed")
                    if (framed.isEmpty()) {
                        return@withContext AudioExtractResult.EndOfStream
                    }
                    if (framed.size < HEADER_BYTES) {
                        return@withContext AudioExtractResult.Failure("Malformed MPV audio tap frame")
                    }
                    val startMs = readLeLong(framed, 0).coerceAtLeast(0L)
                    val headerEndMs = readLeLong(framed, 8)
                    val aligned = normalizePcmS16LeBytes(framed.copyOfRange(HEADER_BYTES, framed.size))
                    if (aligned.isEmpty()) {
                        return@withContext AudioExtractResult.EndOfStream
                    }
                    val sampleDurationMs = ((aligned.size / BYTES_PER_SAMPLE) * 1000L) / TARGET_SAMPLE_RATE_HZ
                    val endMs = headerEndMs.coerceAtLeast(startMs + sampleDurationMs.coerceAtLeast(1L))
                    AudioExtractResult.Segment(
                        AudioPcmSegment(
                            startMs = startMs,
                            endMs = endMs,
                            sampleRateHz = TARGET_SAMPLE_RATE_HZ,
                            channels = 1,
                            pcm16 = aligned,
                        ),
                    )
                }
            }
        } finally {
            cancelRegistration?.dispose()
        }
    }

    /** Passive tap following the main `libmpv` demuxer, never issuing its own seeks. */
    override suspend fun seek(positionMs: Long): Boolean = false

    override fun cancel() {
        if (!closed.get()) {
            bridge.cancelTap(handle)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        bridge.cancelTap(handle)
        bridge.closeTap(handle)
    }

    private fun readLeLong(bytes: ByteArray, offset: Int): Long {
        var result = 0L
        for (i in 0 until 8) {
            result = result or ((bytes[offset + i].toLong() and 0xFFL) shl (i * 8))
        }
        return result
    }

    private companion object {
        const val HEADER_BYTES = 16
        const val TARGET_SAMPLE_RATE_HZ = 16_000
        const val BYTES_PER_SAMPLE = 2
    }
}
