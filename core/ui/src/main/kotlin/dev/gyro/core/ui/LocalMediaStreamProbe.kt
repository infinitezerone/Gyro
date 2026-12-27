package dev.gyro.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.stringResource
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.overlay.MediaDetailRow
import dev.gyro.core.designsystem.component.overlay.MediaDetailSection
import dev.gyro.core.designsystem.component.overlay.formatMediaDateTime
import dev.gyro.core.model.AudioTrackSummary
import dev.gyro.core.model.LocalMediaStreamInfo
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.time.formatDuration
import java.util.Locale

fun formatChannelLayout(channels: Int): String? = when {
    channels <= 0 -> null
    channels == 1 -> "1.0"
    channels == 2 -> "2.0"
    channels == 6 -> "5.1"
    channels == 8 -> "7.1"
    else -> "${channels}ch"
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

/**
 * UI-layer abstraction for probing local media stream metadata without coupling `:core:ui` to
 * `:core:data`. Installed once from `:app` during application startup.
 */
interface MediaStreamProbeClient {
    fun isLocalProbableUri(uriString: String): Boolean
    fun peekCache(uriString: String): MediaStreamProbeCacheEntry?
    suspend fun probe(uriString: String): LocalMediaStreamInfo?
}

/** Distinguishes a cache miss (`null` entry) from a cached negative probe result (`info == null`). */
data class MediaStreamProbeCacheEntry(val info: LocalMediaStreamInfo?)

object LocalMediaStreamProbeHost {
    @Volatile
    private var installed: MediaStreamProbeClient? = null

    fun install(client: MediaStreamProbeClient) {
        installed = client
    }

    fun currentOrNull(): MediaStreamProbeClient? = installed
}

/**
 * Returns `(streamInfo, isLoading)` for a local `content://` or `file://` URI by delegating to
 * the [MediaStreamProbeClient] installed in [LocalMediaStreamProbeHost].
 */
@Composable
fun rememberLocalMediaStreamInfo(uriString: String?): Pair<LocalMediaStreamInfo?, Boolean> {
    val prober = LocalMediaStreamProbeHost.currentOrNull()
    val trimmed = uriString?.trim()?.takeIf {
        prober != null && it.isNotEmpty() && prober.isLocalProbableUri(it)
    }
    val cached = if (prober != null && trimmed != null) prober.peekCache(trimmed) else null
    val state by produceState(
        initialValue = when {
            prober == null || trimmed == null -> null to false
            cached != null -> cached.info to false
            else -> null to true
        },
        key1 = prober,
        key2 = trimmed,
    ) {
        if (prober == null || trimmed == null) {
            value = null to false
            return@produceState
        }
        prober.peekCache(trimmed)?.let {
            value = it.info to false
            return@produceState
        }
        value = prober.probe(trimmed) to false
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
