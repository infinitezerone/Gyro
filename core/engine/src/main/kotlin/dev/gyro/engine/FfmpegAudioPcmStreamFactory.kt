package dev.gyro.engine

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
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

internal interface FfmpegAudioStreamBridge {
    fun ensureLoaded()
    fun openStream(
        uri: String,
        fd: Int,
        audioTrackIndex: Int,
        startMs: Long,
        httpHeaders: String?,
    ): Long

    fun readStream(handle: Long, maxSamples: Int): ByteArray?
    fun seekStream(handle: Long, positionMs: Long): Boolean
    fun cancelStream(handle: Long)
    fun closeStream(handle: Long)
}

internal object GyroFfmpegAudioStreamBridge : FfmpegAudioStreamBridge {
    override fun ensureLoaded() {
        GyroNative.preload()
    }

    override fun openStream(
        uri: String,
        fd: Int,
        audioTrackIndex: Int,
        startMs: Long,
        httpHeaders: String?,
    ): Long = GyroNative.openFfmpegAudioStream(
        uri = uri,
        fd = fd,
        audioTrackIndex = audioTrackIndex,
        startMs = startMs,
        httpHeaders = httpHeaders,
    )

    override fun readStream(handle: Long, maxSamples: Int): ByteArray? =
        GyroNative.readFfmpegAudioStream(handle, maxSamples)

    override fun seekStream(handle: Long, positionMs: Long): Boolean =
        GyroNative.seekFfmpegAudioStream(handle, positionMs)

    override fun cancelStream(handle: Long) {
        GyroNative.cancelFfmpegAudioStream(handle)
    }

    override fun closeStream(handle: Long) {
        GyroNative.closeFfmpegAudioStream(handle)
    }
}

/**
 * 基于持久 FFmpeg C 流式解码器的 [AudioPcmStreamFactory]。
 */
class FfmpegAudioPcmStreamFactory internal constructor(
    context: Context,
    private val nativeBridge: FfmpegAudioStreamBridge = GyroFfmpegAudioStreamBridge,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AudioPcmStreamFactory {

    constructor(context: Context) : this(
        context = context,
        nativeBridge = GyroFfmpegAudioStreamBridge,
        ioDispatcher = Dispatchers.IO,
    )

    private val appContext: Context = context.applicationContext ?: context

    override suspend fun openStream(
        mediaUri: String,
        audioTrackIndex: Int?,
        startMs: Long,
        httpHeadersRaw: String?,
    ): AudioPcmStream? = withContext(ioDispatcher) {
        if (mediaUri.isBlank()) return@withContext null
        var pfd: ParcelFileDescriptor? = null
        try {
            val fd = if (mediaUri.startsWith("content://", ignoreCase = true)) {
                pfd = appContext.contentResolver.openFileDescriptor(Uri.parse(mediaUri), "r")
                    ?: return@withContext null
                pfd.fd
            } else {
                -1
            }

            nativeBridge.ensureLoaded()
            val handle = nativeBridge.openStream(
                uri = mediaUri,
                fd = fd,
                audioTrackIndex = audioTrackIndex ?: 0,
                startMs = startMs.coerceAtLeast(0L),
                httpHeaders = formatMpvHttpHeaderFields(httpHeadersRaw),
            )
            if (handle <= 0L) {
                runCatching { pfd?.close() }
                return@withContext null
            }

            FfmpegAudioPcmStream(
                handle = handle,
                pfd = pfd,
                nativeBridge = nativeBridge,
                ioDispatcher = ioDispatcher,
            )
        } catch (ce: CancellationException) {
            runCatching { pfd?.close() }
            throw ce
        } catch (_: Throwable) {
            runCatching { pfd?.close() }
            null
        }
    }
}

private class FfmpegAudioPcmStream(
    private val handle: Long,
    private val pfd: ParcelFileDescriptor?,
    private val nativeBridge: FfmpegAudioStreamBridge,
    private val ioDispatcher: CoroutineDispatcher,
) : AudioPcmStream {

    private val opMutex = Mutex()
    private val closed = AtomicBoolean(false)

    override val sourceId: String = "ffmpeg"

    override suspend fun readChunk(maxSamples: Int): AudioExtractResult {
        if (closed.get()) return AudioExtractResult.Failure("Stream is closed")
        val cancelRegistration = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                nativeBridge.cancelStream(handle)
            }
        }
        return try {
            opMutex.withLock {
                if (closed.get()) return@withLock AudioExtractResult.Failure("Stream is closed")
                withContext(ioDispatcher) {
                    val framed = nativeBridge.readStream(handle, maxSamples.coerceAtLeast(1))
                        ?: return@withContext AudioExtractResult.Failure("FFmpeg audio read failed")
                    if (framed.isEmpty()) {
                        return@withContext AudioExtractResult.EndOfStream
                    }
                    if (framed.size < HEADER_BYTES) {
                        return@withContext AudioExtractResult.Failure("Malformed FFmpeg audio frame")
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

    override suspend fun seek(positionMs: Long): Boolean {
        if (closed.get()) return false
        return opMutex.withLock {
            if (closed.get()) return@withLock false
            withContext(ioDispatcher) {
                nativeBridge.seekStream(handle, positionMs.coerceAtLeast(0L))
            }
        }
    }

    override fun cancel() {
        if (!closed.get()) {
            nativeBridge.cancelStream(handle)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        nativeBridge.cancelStream(handle)
        nativeBridge.closeStream(handle)
        runCatching { pfd?.close() }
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
