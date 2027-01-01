package dev.gyro.core.model

const val EXTERNAL_SUBTITLES_DIR_NAME = "external_subtitles"

/**
 * Reference to a manually loaded external subtitle persisted in app-private storage.
 *
 * [fileName] is a single flat file name inside `filesDir/external_subtitles/` (content-addressed
 * `<sha256_16>.<ext>`), never a directory path.
 */
data class PersistedExternalSubtitle(
    val fileName: String,
    val title: String? = null,
) {
    companion object {
        fun isValidFileName(fileName: String): Boolean {
            if (fileName.isBlank()) return false
            if (fileName.contains('/') || fileName.contains('\\') || fileName.contains("..")) return false
            if (fileName.any { it == '\t' || it == '\r' || it == '\n' }) return false
            return true
        }

        fun serialize(list: List<PersistedExternalSubtitle>): String {
            if (list.isEmpty()) return ""
            val dedup = LinkedHashMap<String, PersistedExternalSubtitle>(list.size)
            for (item in list) {
                if (!isValidFileName(item.fileName)) continue
                val cleanTitle = item.title
                    ?.replace("\r", " ")
                    ?.replace("\n", " ")
                    ?.replace("\t", " ")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                dedup.putIfAbsent(item.fileName, PersistedExternalSubtitle(item.fileName, cleanTitle))
            }
            return dedup.values.joinToString("\n") { sub ->
                if (sub.title != null) "${sub.fileName}\t${sub.title}" else sub.fileName
            }
        }

        fun parse(raw: String): List<PersistedExternalSubtitle> {
            if (raw.isBlank()) return emptyList()
            val dedup = LinkedHashMap<String, PersistedExternalSubtitle>()
            for (line in raw.lineSequence()) {
                val cleanLine = line.trimEnd('\r')
                if (cleanLine.isBlank()) continue
                val tabIndex = cleanLine.indexOf('\t')
                val fileName = (if (tabIndex >= 0) cleanLine.substring(0, tabIndex) else cleanLine).trim()
                if (!isValidFileName(fileName)) continue
                val title = if (tabIndex >= 0) {
                    cleanLine.substring(tabIndex + 1).trim().takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                dedup.putIfAbsent(fileName, PersistedExternalSubtitle(fileName, title))
            }
            return dedup.values.toList()
        }
    }
}

/**
 * Per-file playback adjustments worth remembering across sessions: A/V sync calibration and track
 * selection. mpv holds these as runtime properties; the app persists them next to the resume
 * position so every file reopens the way it was last left, not the way the previous file happened
 * to leave the engine.
 */
data class PerFilePlaybackState(
    val subtitleDelaySec: Double = 0.0,
    val audioDelaySec: Double = 0.0,
    /** Selected track IDs per file (`0` = explicitly disabled, `> 0` = selected track, `null` = unset). */
    val audioTrackId: Int? = null,
    val subtitleTrackId: Int? = null,
    /** Selected secondary subtitle track ID per file (`> 0` = selected track, `null` = unset/off). */
    val secondarySubtitleTrackId: Int? = null,
    /** Manually added external subtitles persisted in app-private storage for this file. */
    val externalSubtitles: List<PersistedExternalSubtitle> = emptyList(),
) {
    /** True when restoring this state would be a no-op; such rows need no reapply pass at all. */
    val isDefault: Boolean
        get() = subtitleDelaySec == 0.0 && audioDelaySec == 0.0 &&
            audioTrackId == null && subtitleTrackId == null &&
            secondarySubtitleTrackId == null &&
            externalSubtitles.isEmpty()
}

/**
 * Represents the persistent playback progress of a media item.
 */
data class PlaybackProgress(
    val uriString: String,
    val positionMs: Long,
    val durationMs: Long,
    val lastPlayedTimestamp: Long,
    val title: String = "",
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val isHdr: Boolean = false,
    val perFileState: PerFilePlaybackState? = null,
    val httpHeadersRaw: String = "",
    /** Canonical content identity; equals uriString for legacy rows that predate the identity key. */
    val identity: String = uriString,
) {
    val httpHeaders: Map<String, String>
        get() = CustomHttpHeaders.parse(httpHeadersRaw)

    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val isNetworkStream: Boolean
        get() = isNetworkStreamUri(uriString)

        /**
     * Remote/streaming playback: network stream protocol, or gyrodav / gyrosmb playback URIs from remote source browsing.
     * Such records do not exist in the local library (MediaStore), so home 'Continue watching' merging and recent filtering must include them.
     */
    val isRemotePlayback: Boolean
        get() = isNetworkStream || RemoteUri.isRemoteUri(uriString)

    /**
     * Mark as completed if played more than 95% or within 5 seconds of the end.
     */
    val isCompleted: Boolean
        get() = durationMs > 0L && (positionMs >= durationMs - 5_000L || progressFraction >= 0.95f)

    companion object {
        fun isNetworkStreamUri(uriString: String): Boolean =
            uriString.startsWith("http://", ignoreCase = true) ||
                uriString.startsWith("https://", ignoreCase = true) ||
                uriString.startsWith("rtsp://", ignoreCase = true) ||
                uriString.startsWith("rtmp://", ignoreCase = true) ||
                uriString.startsWith("rtmps://", ignoreCase = true) ||
                uriString.startsWith("mms://", ignoreCase = true) ||
                uriString.startsWith("mmsh://", ignoreCase = true) ||
                uriString.startsWith("ftp://", ignoreCase = true) ||
                uriString.startsWith("srt://", ignoreCase = true) ||
                uriString.startsWith("udp://", ignoreCase = true) ||
                uriString.startsWith("rtp://", ignoreCase = true) ||
                RemoteUri.type(uriString) == RemoteSourceType.OPENLIST
    }
}
