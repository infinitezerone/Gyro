package dev.gyro.core.model

/**
 * Per-file playback adjustments worth remembering across sessions: A/V sync calibration, playback
 * speed and track selection. mpv holds these as runtime properties; the app persists them next to
 * the resume position so every file reopens the way it was last left, not the way the previous
 * file happened to leave the engine. A-B loop is session-only and intentionally not restored.
 */
data class PerFilePlaybackState(
    val subtitleDelaySec: Double = 0.0,
    val audioDelaySec: Double = 0.0,
    val speed: Float = 1.0f,
    /** Deprecated storage field retained for DB schema compatibility; A-B loop is no longer persisted. */
    val abLoopASeconds: Double = -1.0,
    val abLoopBSeconds: Double = -1.0,
    /** Selected track IDs per file (`0` = explicitly disabled, `> 0` = selected track, `null` = unset). */
    val audioTrackId: Int? = null,
    val subtitleTrackId: Int? = null,
) {
    /** True when restoring this state would be a no-op; such rows need no reapply pass at all. */
    val isDefault: Boolean
        get() = subtitleDelaySec == 0.0 && audioDelaySec == 0.0 &&
            speed == 1.0f &&
            audioTrackId == null && subtitleTrackId == null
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
) {
    val httpHeaders: Map<String, String>
        get() = CustomHttpHeaders.parse(httpHeadersRaw)

    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val isNetworkStream: Boolean
        get() = isNetworkStreamUri(uriString)

    /**
     * 远程/流式播放：网络流协议，或远程来源浏览页产生的 gyrodav / gyrosmb 播放 URI。
     * 这两类记录不存在于本地媒体库（MediaStore），首页「继续观看」合并与「最近」过滤都要纳入。
     */
    val isRemotePlayback: Boolean
        get() = isNetworkStream ||
            uriString.startsWith("gyrodav://", ignoreCase = true) ||
            uriString.startsWith("gyrosmb://", ignoreCase = true) ||
            uriString.startsWith("gyroopenlist://", ignoreCase = true)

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
                uriString.startsWith("gyroopenlist://", ignoreCase = true)
    }
}
