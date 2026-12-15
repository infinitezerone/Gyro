package dev.gyro.engine

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.engine.api.AudioExtractResult
import dev.gyro.engine.api.AudioPcmExtractor
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal interface AudioExtractNativeBridge {
    fun ensureLoaded()

    fun extractToFile(
        uri: String,
        outputPath: String,
        audioTrackIndex: Int,
        fromMs: Long,
        maxDurationMs: Long,
        httpHeaders: String?,
    ): Boolean

    fun cancelExtraction()
}

internal object GyroAudioExtractNativeBridge : AudioExtractNativeBridge {
    override fun ensureLoaded() {
        GyroNative.preload()
    }

    override fun extractToFile(
        uri: String,
        outputPath: String,
        audioTrackIndex: Int,
        fromMs: Long,
        maxDurationMs: Long,
        httpHeaders: String?,
    ): Boolean = GyroNative.extractAudioPcmToFile(
        uri = uri,
        outputPath = outputPath,
        audioTrackIndex = audioTrackIndex,
        fromMs = fromMs,
        maxDurationMs = maxDurationMs,
        httpHeaders = httpHeaders,
    )

    override fun cancelExtraction() {
        GyroNative.cancelAudioExtraction()
    }
}

/**
 * 基于独立无画面 `libmpv` 实例（`--vid=no --ao=pcm`）的音频预抽取实现。
 *
 * 与主播放实例完全物理隔离，支持本地 `content://`（转 `fd://`）及 mpv 支持的全部网络流/音轨格式。
 */
class MpvAudioPcmExtractor internal constructor(
    context: Context,
    private val nativeBridge: AudioExtractNativeBridge = GyroAudioExtractNativeBridge,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AudioPcmExtractor {

    constructor(context: Context) : this(
        context = context,
        nativeBridge = GyroAudioExtractNativeBridge,
        ioDispatcher = Dispatchers.IO,
    )

    private val appContext: Context = context.applicationContext ?: context
    private val extractMutex = Mutex()

    override suspend fun extractPcm(
        mediaUri: String,
        audioTrackIndex: Int?,
        fromMs: Long,
        maxDurationMs: Long,
        httpHeadersRaw: String?,
    ): AudioPcmSegment? =
        (extractPcmResult(
            mediaUri = mediaUri,
            audioTrackIndex = audioTrackIndex,
            fromMs = fromMs,
            maxDurationMs = maxDurationMs,
            httpHeadersRaw = httpHeadersRaw,
        ) as? AudioExtractResult.Segment)?.segment

    override suspend fun extractPcmResult(
        mediaUri: String,
        audioTrackIndex: Int?,
        fromMs: Long,
        maxDurationMs: Long,
        httpHeadersRaw: String?,
    ): AudioExtractResult {
        if (mediaUri.isBlank() || maxDurationMs <= 0L) return AudioExtractResult.EndOfStream
        val normalizedFromMs = fromMs.coerceAtLeast(0L)

        return extractMutex.withLock {
            withContext(ioDispatcher) {
                runExtractionLocked(
                    mediaUri = mediaUri,
                    audioTrackIndex = audioTrackIndex ?: 0,
                    fromMs = normalizedFromMs,
                    maxDurationMs = maxDurationMs,
                    httpHeadersRaw = httpHeadersRaw,
                )
            }
        }
    }

    override fun cancelActiveExtraction() {
        nativeBridge.cancelExtraction()
    }

    private suspend fun runExtractionLocked(
        mediaUri: String,
        audioTrackIndex: Int,
        fromMs: Long,
        maxDurationMs: Long,
        httpHeadersRaw: String?,
    ): AudioExtractResult {
        val outputDir = File(appContext.cacheDir, EXTRACT_CACHE_DIR).apply { mkdirs() }
        val outputFile = File.createTempFile("chunk_", ".pcm", outputDir)
        var pfd: ParcelFileDescriptor? = null
        val cancelRegistration = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                nativeBridge.cancelExtraction()
            }
        }

        return try {
            val resolvedUri = if (mediaUri.startsWith("content://", ignoreCase = true)) {
                pfd = appContext.contentResolver.openFileDescriptor(Uri.parse(mediaUri), "r")
                    ?: return AudioExtractResult.Failure("Failed to open content URI for audio extraction")
                "fd://${pfd.fd}"
            } else {
                mediaUri
            }

            nativeBridge.ensureLoaded()
            val ok = nativeBridge.extractToFile(
                uri = resolvedUri,
                outputPath = outputFile.absolutePath,
                audioTrackIndex = audioTrackIndex,
                fromMs = fromMs,
                maxDurationMs = maxDurationMs,
                httpHeaders = formatMpvHttpHeaderFields(httpHeadersRaw),
            )
            if (!ok || !outputFile.isFile) {
                runCatching {
                    android.util.Log.w(
                        "Gyro/AiSubtitle",
                        "extractToFile returned false uri=$resolvedUri from=${fromMs}ms dur=${maxDurationMs}ms track=$audioTrackIndex",
                    )
                }
                return AudioExtractResult.Failure("Audio extraction failed at ${fromMs}ms")
            }

            val pcmBytes = normalizePcmS16LeBytes(outputFile.readBytes())
            if (pcmBytes.isEmpty()) {
                runCatching {
                    android.util.Log.w(
                        "Gyro/AiSubtitle",
                        "extractToFile produced empty PCM from=${fromMs}ms dur=${maxDurationMs}ms",
                    )
                }
                return AudioExtractResult.EndOfStream
            }

            val sampleCount = pcmBytes.size / BYTES_PER_SAMPLE
            val actualDurationMs = (sampleCount * 1000L) / TARGET_SAMPLE_RATE_HZ
            if (actualDurationMs <= 0L) return AudioExtractResult.EndOfStream

            AudioExtractResult.Segment(
                AudioPcmSegment(
                    startMs = fromMs,
                    endMs = fromMs + actualDurationMs,
                    sampleRateHz = TARGET_SAMPLE_RATE_HZ,
                    channels = 1,
                    pcm16 = pcmBytes,
                ),
            )
        } catch (ce: CancellationException) {
            nativeBridge.cancelExtraction()
            throw ce
        } catch (t: Throwable) {
            AudioExtractResult.Failure(t.message ?: t::class.simpleName ?: "Audio extraction error")
        } finally {
            cancelRegistration?.dispose()
            runCatching { pfd?.close() }
            outputFile.delete()
        }
    }

    private companion object {
        const val EXTRACT_CACHE_DIR = "ai_audio_extract"
        const val TARGET_SAMPLE_RATE_HZ = 16_000
        const val BYTES_PER_SAMPLE = 2
    }
}

private val MPV_PREFIXED_LIST_REGEX = Regex("""^%\d+%.*""", setOf(RegexOption.DOT_MATCHES_ALL))

internal fun normalizePcmS16LeBytes(bytes: ByteArray): ByteArray {
    val alignedLen = bytes.size and 1.inv()
    return when {
        alignedLen == 0 -> ByteArray(0)
        alignedLen == bytes.size -> bytes
        else -> bytes.copyOf(alignedLen)
    }
}

internal fun formatMpvHttpHeaderFields(httpHeadersRaw: String?): String? {
    val trimmed = httpHeadersRaw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    if (MPV_PREFIXED_LIST_REGEX.matches(trimmed)) return trimmed

    val encoded = trimmed.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString(",") { line ->
            val byteLen = line.toByteArray(Charsets.UTF_8).size
            "%$byteLen%$line"
        }
    return encoded.takeIf { it.isNotEmpty() }
}
