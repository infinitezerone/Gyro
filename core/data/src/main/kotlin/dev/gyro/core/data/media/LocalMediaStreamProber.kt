package dev.gyro.core.data.media

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.AudioTrackSummary
import dev.gyro.core.model.LocalMediaStreamInfo
import java.net.URI
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Probes technical stream metadata (codec, resolution, frame rate, bitrate, HDR transfer, audio
 * tracks, subtitle track count) for local media URIs on a serialized slice of
 * [GyroDispatchers.IO], backed by an in-memory LRU cache with negative caching.
 */
@Singleton
class LocalMediaStreamProber @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
) {
    private val probeDispatcher = ioDispatcher.limitedParallelism(1)
    private val cache = LruCache<String, ProbeCacheEntry>(CACHE_CAPACITY)

    /** Instant main-thread lookup returning the cached entry, or `null` on cache miss. */
    fun peekCache(uriString: String): ProbeCacheEntry? = cache.get(uriString)

    suspend fun probe(uriString: String): LocalMediaStreamInfo? {
        val trimmed = uriString.trim()
        if (trimmed.isEmpty() || !isLocalProbableUri(trimmed)) return null
        cache.get(trimmed)?.let { return it.info }

        val probed = withContext(probeDispatcher) {
            val fromExtractor = extractWithMediaExtractor(context, trimmed)
            if (fromExtractor == null || fromExtractor.bitrateBps <= 0L || fromExtractor.durationMs <= 0L) {
                mergeWithRetriever(context, trimmed, fromExtractor)
            } else {
                fromExtractor
            }
        }
        cache.put(trimmed, ProbeCacheEntry(probed))
        return probed
    }

    class ProbeCacheEntry(val info: LocalMediaStreamInfo?)

    companion object {
        private const val CACHE_CAPACITY = 64

        @Volatile
        private var installed: LocalMediaStreamProber? = null

        fun install(prober: LocalMediaStreamProber) {
            installed = prober
        }

        fun currentOrNull(): LocalMediaStreamProber? = installed

        fun isLocalProbableUri(uriString: String): Boolean =
            uriString.startsWith("content://", ignoreCase = true) ||
                uriString.startsWith("file://", ignoreCase = true) ||
                uriString.startsWith("/")
    }
}

private val MIME_CODEC_NAMES = mapOf(
    "video/avc" to "H.264",
    "video/hevc" to "HEVC",
    "video/av01" to "AV1",
    "video/x-vnd.on2.vp9" to "VP9",
    "video/x-vnd.on2.vp8" to "VP8",
    "video/mp4v-es" to "MPEG-4",
    "video/mpeg2" to "MPEG-2",
    "video/dolby-vision" to "Dolby Vision",
    "video/x-ms-wmv" to "WMV",
    "audio/mp4a-latm" to "AAC",
    "audio/ac3" to "AC-3",
    "audio/eac3" to "E-AC-3",
    "audio/eac3-joc" to "E-AC-3 JOC",
    "audio/opus" to "Opus",
    "audio/flac" to "FLAC",
    "audio/mpeg" to "MP3",
    "audio/vorbis" to "Vorbis",
    "audio/raw" to "PCM",
    "audio/true-hd" to "TrueHD",
    "audio/vnd.dts" to "DTS",
    "audio/vnd.dts.hd" to "DTS-HD",
)

fun formatMimeToCodecName(mime: String?): String? {
    val normalized = mime?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() } ?: return null
    return MIME_CODEC_NAMES[normalized] ?: normalized.substringAfter('/').uppercase(Locale.US)
}

fun formatVideoCodecName(mime: String?, profile: Int?): String? {
    val normalized = mime?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() } ?: return null
    if (normalized == "video/dolby-vision") {
        return when (profile) {
            MediaCodecInfo.CodecProfileLevel.DolbyVisionProfileDvavPer,
            MediaCodecInfo.CodecProfileLevel.DolbyVisionProfileDvavPen,
            MediaCodecInfo.CodecProfileLevel.DolbyVisionProfileDvavSe,
            -> "H.264"
            0x400 -> "AV1" // DolbyVisionProfileDvav110 (API 33+)
            else -> "HEVC"
        }
    }
    return formatMimeToCodecName(normalized)
}

fun formatHdrTransfer(
    colorTransfer: Int?,
    mime: String?,
    hasHdr10Plus: Boolean = false,
): String? {
    val base = when (colorTransfer) {
        MediaFormat.COLOR_TRANSFER_ST2084 -> if (hasHdr10Plus) "HDR10+" else "HDR10"
        MediaFormat.COLOR_TRANSFER_HLG -> "HLG"
        else -> null
    }
    if (mime?.equals("video/dolby-vision", ignoreCase = true) == true) {
        return if (base != null) "Dolby Vision · $base" else "Dolby Vision"
    }
    return base
}

private data class ExtractedVideoTrack(
    val codec: String?,
    val width: Int,
    val height: Int,
    val frameRate: Float?,
    val bitrateBps: Long,
    val hdrLabel: String?,
    val durationMs: Long,
)

private data class RetrieverMetadata(
    val bitrateBps: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val frameRate: Float?,
)

private fun extractWithMediaExtractor(context: Context, uriString: String): LocalMediaStreamInfo? {
    val extractor = MediaExtractor()
    return try {
        setExtractorSource(extractor, context, uriString)
        readExtractorTracks(extractor)
    } catch (_: Exception) {
        null
    } finally {
        runCatching { extractor.release() }
    }
}

private fun readExtractorTracks(extractor: MediaExtractor): LocalMediaStreamInfo? {
    var video: ExtractedVideoTrack? = null
    var durationMs = 0L
    val audioTracks = mutableListOf<AudioTrackSummary>()
    var subtitleTrackCount = 0

    for (i in 0 until extractor.trackCount) {
        val format = runCatching { extractor.getTrackFormat(i) }.getOrNull() ?: continue
        val mime = format.safeString(MediaFormat.KEY_MIME)?.lowercase(Locale.US) ?: continue
        when {
            mime.startsWith("video/") && video == null -> {
                video = readVideoTrack(format, mime)
                if (video.durationMs > 0L) {
                    durationMs = video.durationMs
                }
            }
            mime.startsWith("audio/") -> {
                audioTracks += readAudioTrack(format, mime)
                if (durationMs <= 0L) {
                    durationMs = trackDurationMs(format)
                }
            }
            isSubtitleMime(mime) -> subtitleTrackCount++
        }
    }

    if (video == null && audioTracks.isEmpty() && subtitleTrackCount == 0) {
        return null
    }
    return LocalMediaStreamInfo(
        videoCodec = video?.codec,
        width = video?.width ?: 0,
        height = video?.height ?: 0,
        frameRate = video?.frameRate,
        bitrateBps = video?.bitrateBps ?: 0L,
        hdrLabel = video?.hdrLabel,
        audioTracks = audioTracks,
        subtitleTrackCount = subtitleTrackCount,
        durationMs = durationMs,
    )
}

private fun readVideoTrack(format: MediaFormat, mime: String): ExtractedVideoTrack {
    val profile = format.safeIntOrNull(MediaFormat.KEY_PROFILE)
    return ExtractedVideoTrack(
        codec = formatVideoCodecName(mime, profile),
        width = format.safeInt(MediaFormat.KEY_WIDTH),
        height = format.safeInt(MediaFormat.KEY_HEIGHT),
        frameRate = format.safeFrameRate(),
        bitrateBps = format.safeLong(MediaFormat.KEY_BIT_RATE),
        hdrLabel = formatHdrTransfer(videoColorTransfer(format), mime, videoHasHdr10Plus(format)),
        durationMs = trackDurationMs(format),
    )
}

private fun videoColorTransfer(format: MediaFormat): Int? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
    return format.safeIntOrNull(MediaFormat.KEY_COLOR_TRANSFER)
}

private fun videoHasHdr10Plus(format: MediaFormat): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
        format.containsKey(MediaFormat.KEY_HDR10_PLUS_INFO)

private fun readAudioTrack(format: MediaFormat, mime: String): AudioTrackSummary =
    AudioTrackSummary(
        codec = formatMimeToCodecName(mime) ?: mime.uppercase(Locale.US),
        channelCount = format.safeInt(MediaFormat.KEY_CHANNEL_COUNT),
        sampleRateHz = format.safeInt(MediaFormat.KEY_SAMPLE_RATE),
        language = format.safeString(MediaFormat.KEY_LANGUAGE),
    )

private fun trackDurationMs(format: MediaFormat): Long {
    val durationUs = format.safeLong(MediaFormat.KEY_DURATION)
    return if (durationUs > 0L) durationUs / 1000L else 0L
}

private fun isSubtitleMime(mime: String): Boolean {
    if (mime.startsWith("text/")) return true
    if (mime.startsWith("application/sub")) return true
    if (mime == "application/x-subrip") return true
    if (mime == "application/ttml+xml") return true
    if (mime == "application/x-ass") return true
    return mime.startsWith("application/cea-")
}

private fun mergeWithRetriever(
    context: Context,
    uriString: String,
    base: LocalMediaStreamInfo?,
): LocalMediaStreamInfo? {
    val retriever = MediaMetadataRetriever()
    return try {
        setRetrieverSource(retriever, context, uriString)
        mergeRetrieverMetadata(base, readRetrieverMetadata(retriever))
    } catch (_: Exception) {
        base
    } finally {
        runCatching { retriever.release() }
    }
}

private fun setRetrieverSource(
    retriever: MediaMetadataRetriever,
    context: Context,
    uriString: String,
) {
    when {
        uriString.startsWith("content://", ignoreCase = true) ->
            retriever.setDataSource(context, Uri.parse(uriString))
        uriString.startsWith("file://", ignoreCase = true) -> {
            val path = URI(uriString).path ?: throw IllegalArgumentException("Missing file path")
            retriever.setDataSource(path)
        }
        else -> retriever.setDataSource(uriString)
    }
}

private fun readRetrieverMetadata(retriever: MediaMetadataRetriever): RetrieverMetadata =
    RetrieverMetadata(
        bitrateBps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L,
        durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
        width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0,
        height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0,
        frameRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull(),
    )

private fun mergeRetrieverMetadata(
    base: LocalMediaStreamInfo?,
    metadata: RetrieverMetadata,
): LocalMediaStreamInfo? {
    val hasAny = base != null ||
        metadata.bitrateBps > 0L ||
        metadata.durationMs > 0L ||
        (metadata.width > 0 && metadata.height > 0)
    if (!hasAny) {
        return null
    }
    return LocalMediaStreamInfo(
        videoCodec = base?.videoCodec,
        width = base?.width?.takeIf { it > 0 } ?: metadata.width,
        height = base?.height?.takeIf { it > 0 } ?: metadata.height,
        frameRate = base?.frameRate ?: metadata.frameRate,
        bitrateBps = base?.bitrateBps?.takeIf { it > 0L } ?: metadata.bitrateBps,
        hdrLabel = base?.hdrLabel,
        audioTracks = base?.audioTracks.orEmpty(),
        subtitleTrackCount = base?.subtitleTrackCount ?: 0,
        durationMs = base?.durationMs?.takeIf { it > 0L } ?: metadata.durationMs,
    )
}

private fun setExtractorSource(extractor: MediaExtractor, context: Context, uriString: String) {
    when {
        uriString.startsWith("content://", ignoreCase = true) ->
            extractor.setDataSource(context, Uri.parse(uriString), null)
        uriString.startsWith("file://", ignoreCase = true) -> {
            val path = URI(uriString).path ?: throw IllegalArgumentException("Missing file path")
            extractor.setDataSource(path)
        }
        else -> extractor.setDataSource(uriString)
    }
}

private fun MediaFormat.safeString(key: String): String? =
    if (containsKey(key)) runCatching { getString(key) }.getOrNull() else null

private fun MediaFormat.safeInt(key: String): Int =
    safeIntOrNull(key) ?: 0

private fun MediaFormat.safeIntOrNull(key: String): Int? =
    if (containsKey(key)) runCatching { getInteger(key) }.getOrNull() else null

private fun MediaFormat.safeLong(key: String): Long =
    if (containsKey(key)) {
        runCatching { getLong(key) }.getOrNull()
            ?: runCatching { getInteger(key).toLong() }.getOrNull()
            ?: 0L
    } else {
        0L
    }

private fun MediaFormat.safeFrameRate(): Float? {
    if (!containsKey(MediaFormat.KEY_FRAME_RATE)) return null
    return runCatching { getFloat(MediaFormat.KEY_FRAME_RATE) }.getOrNull()
        ?: runCatching { getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }.getOrNull()
}
