package dev.gyro.core.ui

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.MediaDetailRow
import dev.gyro.core.designsystem.component.MediaDetailSection
import dev.gyro.core.designsystem.component.formatMediaDateTime
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.time.formatDuration
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.net.URI
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

data class AudioTrackSummary(
    val codec: String,
    val channelCount: Int,
    val sampleRateHz: Int,
    val language: String?,
)

data class LocalMediaStreamInfo(
    val videoCodec: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val frameRate: Float? = null,
    val bitrateBps: Long = 0L,
    val hdrLabel: String? = null,
    val audioTracks: List<AudioTrackSummary> = emptyList(),
    val subtitleTrackCount: Int = 0,
    val durationMs: Long = 0L,
)

private class ProbeCacheEntry(val info: LocalMediaStreamInfo?)

private const val PROBE_THREAD_KEEP_ALIVE_SECONDS = 30L

private val streamInfoCache = LruCache<String, ProbeCacheEntry>(64)
private val probeDispatcher = ThreadPoolExecutor(
    1,
    1,
    PROBE_THREAD_KEEP_ALIVE_SECONDS,
    TimeUnit.SECONDS,
    LinkedBlockingQueue(),
) { runnable ->
    Thread(runnable, "gyro-media-probe").apply { isDaemon = true }
}.apply {
    allowCoreThreadTimeOut(true)
}.asCoroutineDispatcher()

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

fun formatChannelLayout(channels: Int): String? = when {
    channels <= 0 -> null
    channels == 1 -> "1.0"
    channels == 2 -> "2.0"
    channels == 6 -> "5.1"
    channels == 8 -> "7.1"
    else -> "${channels}ch"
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

fun formatBitrate(bps: Long): String? {
    if (bps <= 0L) return null
    return if (bps >= 1_000_000L) {
        String.format(Locale.US, "%.1f Mbps", bps / 1_000_000.0)
    } else {
        "${(bps / 1_000L).coerceAtLeast(1L)} kbps"
    }
}

fun formatFrameRate(fps: Float?): String? {
    if (fps == null || !fps.isFinite() || fps <= 0f) return null
    val rounded = kotlin.math.round(fps)
    return if (kotlin.math.abs(fps - rounded) < 0.01f) {
        "${rounded.toInt()} fps"
    } else {
        String.format(Locale.US, "%.2f fps", fps)
    }
}

fun formatAudioTrackSummary(track: AudioTrackSummary): String = buildList {
    add(track.codec)
    formatChannelLayout(track.channelCount)?.let(::add)
    if (track.sampleRateHz > 0) {
        val khz = track.sampleRateHz / 1000.0
        val label = if (track.sampleRateHz % 1000 == 0) {
            "${track.sampleRateHz / 1000} kHz"
        } else {
            String.format(Locale.US, "%.1f kHz", khz)
        }
        add(label)
    }
    sanitizeLanguageCode(track.language)?.let(::add)
}.joinToString(" · ")

private val IGNORED_LANGUAGE_CODES = setOf("und", "unk", "zxx", "mul")

internal fun sanitizeLanguageCode(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (trimmed.lowercase(Locale.US) in IGNORED_LANGUAGE_CODES) return null
    val validChars = trimmed.all { it in 'a'..'z' || it in 'A'..'Z' || it == '-' || it == '_' }
    val hasLetter = trimmed.any { it in 'a'..'z' || it in 'A'..'Z' }
    return if (validChars && hasLetter) trimmed.uppercase(Locale.US) else null
}

private fun isLocalProbableUri(uriString: String): Boolean =
    uriString.startsWith("content://", ignoreCase = true) ||
        uriString.startsWith("file://", ignoreCase = true) ||
        uriString.startsWith("/")

suspend fun probeLocalMediaStream(context: Context, uriString: String): LocalMediaStreamInfo? {
    val trimmed = uriString.trim()
    if (trimmed.isEmpty() || !isLocalProbableUri(trimmed)) return null
    streamInfoCache.get(trimmed)?.let { return it.info }

    val appContext = context.applicationContext
    val probed = withContext(probeDispatcher) {
        val fromExtractor = extractWithMediaExtractor(appContext, trimmed)
        val result = if (fromExtractor == null || fromExtractor.bitrateBps <= 0L || fromExtractor.durationMs <= 0L) {
            mergeWithRetriever(appContext, trimmed, fromExtractor)
        } else {
            fromExtractor
        }
        result
    }
    streamInfoCache.put(trimmed, ProbeCacheEntry(probed))
    return probed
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

/**
 * Returns `(streamInfo, isLoading)` for a local `content://` or `file://` URI, backed by an
 * in-memory LRU cache so reopening the same details dialog renders instantaneously.
 */
@Composable
fun rememberLocalMediaStreamInfo(uriString: String?): Pair<LocalMediaStreamInfo?, Boolean> {
    val context = LocalContext.current.applicationContext
    val trimmed = uriString?.trim()?.takeIf { it.isNotEmpty() && isLocalProbableUri(it) }
    val cached = trimmed?.let { streamInfoCache.get(it) }
    val state by produceState(
        initialValue = if (cached != null) cached.info to false else null to (trimmed != null),
        key1 = trimmed,
    ) {
        if (trimmed == null) {
            value = null to false
            return@produceState
        }
        streamInfoCache.get(trimmed)?.let {
            value = it.info to false
            return@produceState
        }
        value = probeLocalMediaStream(context, trimmed) to false
    }
    return state
}

@Composable
fun buildStreamDetailSections(
    streamInfo: LocalMediaStreamInfo?,
    width: Int = 0,
    height: Int = 0,
    durationMs: Long = 0L,
): List<MediaDetailSection> {
    val effectiveWidth = width.takeIf { it > 0 } ?: (streamInfo?.width ?: 0)
    val effectiveHeight = height.takeIf { it > 0 } ?: (streamInfo?.height ?: 0)
    val effectiveDuration = durationMs.takeIf { it > 0L } ?: (streamInfo?.durationMs ?: 0L)
    val videoRows = listOfNotNull(
        if (effectiveWidth > 0 && effectiveHeight > 0) {
            MediaDetailRow(stringResource(R.string.video_details_resolution), "$effectiveWidth × $effectiveHeight")
        } else {
            null
        },
        if (effectiveDuration > 0L) {
            MediaDetailRow(stringResource(R.string.video_details_duration), formatDuration(effectiveDuration))
        } else {
            null
        },
        streamInfo?.videoCodec?.let {
            MediaDetailRow(stringResource(R.string.media_details_video_codec), it)
        },
        formatFrameRate(streamInfo?.frameRate)?.let {
            MediaDetailRow(stringResource(R.string.media_details_frame_rate), it)
        },
        formatBitrate(streamInfo?.bitrateBps ?: 0L)?.let {
            MediaDetailRow(stringResource(R.string.media_details_bitrate), it)
        },
        streamInfo?.hdrLabel?.let {
            MediaDetailRow(stringResource(R.string.media_details_hdr), it)
        },
    )
    val audioRows = buildList {
        val tracks = streamInfo?.audioTracks.orEmpty()
        tracks.forEachIndexed { index, track ->
            val label = if (tracks.size == 1) {
                stringResource(R.string.media_details_audio_tracks)
            } else {
                stringResource(R.string.media_details_audio_track_fmt, index + 1)
            }
            add(MediaDetailRow(label, formatAudioTrackSummary(track)))
        }
    }
    val subCount = streamInfo?.subtitleTrackCount ?: 0
    val subtitleRows = if (subCount > 0) {
        listOf(
            MediaDetailRow(
                stringResource(R.string.media_details_subtitle_count),
                stringResource(R.string.media_details_subtitle_count_fmt, subCount),
            ),
        )
    } else {
        emptyList()
    }
    return buildList {
        if (videoRows.isNotEmpty()) {
            add(MediaDetailSection(stringResource(R.string.media_details_section_video), videoRows))
        }
        if (audioRows.isNotEmpty()) {
            add(MediaDetailSection(stringResource(R.string.media_details_section_audio), audioRows))
        }
        if (subtitleRows.isNotEmpty()) {
            add(MediaDetailSection(stringResource(R.string.media_details_section_subtitles), subtitleRows))
        }
    }
}

@Composable
fun buildPlaybackDetailSection(progress: PlaybackProgress?): MediaDetailSection? {
    if (progress == null) return null
    val progressValue = when {
        progress.isCompleted -> stringResource(R.string.media_details_watch_completed)
        progress.durationMs > 0L -> {
            val pct = (progress.progressFraction * 100f).toInt().coerceIn(0, 100)
            "${formatDuration(progress.positionMs)} / ${formatDuration(progress.durationMs)} ($pct%)"
        }
        progress.positionMs > 0L -> formatDuration(progress.positionMs)
        else -> null
    }
    val rows = listOfNotNull(
        progressValue?.let {
            MediaDetailRow(stringResource(R.string.media_details_watch_progress), it)
        },
        formatMediaDateTime(progress.lastPlayedTimestamp)?.let {
            MediaDetailRow(stringResource(R.string.media_details_last_played), it)
        },
    )
    if (rows.isEmpty()) return null
    return MediaDetailSection(stringResource(R.string.media_details_section_playback), rows)
}
