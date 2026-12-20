package dev.gyro.core.database.entity

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import dev.gyro.core.model.PerFilePlaybackState
import dev.gyro.core.model.PersistedExternalSubtitle
import dev.gyro.core.model.PlaybackProgress

@Entity(
    tableName = "playback_history",
    indices = [Index(value = ["updatedAt"])],
)
data class PlaybackHistoryEntity(
    val uriString: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val title: String = "",
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val isHdr: Boolean = false,
    // Per-file playback state, nullable so pre-v3 rows (and rows saved without adjustments) map
    // to a null PerFilePlaybackState instead of a default-valued one.
    val subtitleDelaySec: Double? = null,
    val audioDelaySec: Double? = null,
    val audioTrackId: Int? = null,
    val subtitleTrackId: Int? = null,
    val secondarySubtitleTrackId: Int? = null,
    val externalSubtitlesRaw: String? = null,
    val httpHeadersRaw: String = "",
    /** Canonical playback identity (see MediaIdentity). Defaults to the legacy uri-string key. */
    @PrimaryKey val identity: String = uriString,
) {
    fun toModel(): PlaybackProgress = PlaybackProgress(
        uriString = uriString,
        positionMs = positionMs,
        durationMs = durationMs,
        lastPlayedTimestamp = updatedAt,
        title = title,
        videoWidth = videoWidth,
        videoHeight = videoHeight,
        isHdr = isHdr,
        perFileState = perFileStateOrNull(),
        httpHeadersRaw = httpHeadersRaw,
        identity = identity,
    )

    companion object {
        fun fromModel(progress: PlaybackProgress, title: String = ""): PlaybackHistoryEntity =
            PlaybackHistoryEntity(
                uriString = progress.uriString,
                positionMs = progress.positionMs,
                durationMs = progress.durationMs,
                updatedAt = progress.lastPlayedTimestamp,
                title = title.ifBlank { progress.title },
                videoWidth = progress.videoWidth,
                videoHeight = progress.videoHeight,
                isHdr = progress.isHdr,
                subtitleDelaySec = progress.perFileState?.subtitleDelaySec,
                audioDelaySec = progress.perFileState?.audioDelaySec,
                audioTrackId = progress.perFileState?.audioTrackId,
                subtitleTrackId = progress.perFileState?.subtitleTrackId,
                secondarySubtitleTrackId = progress.perFileState?.secondarySubtitleTrackId,
                externalSubtitlesRaw = progress.perFileState?.externalSubtitles
                    ?.takeIf { it.isNotEmpty() }
                    ?.let(PersistedExternalSubtitle::serialize),
                httpHeadersRaw = progress.httpHeadersRaw,
                identity = progress.identity.ifBlank { progress.uriString },
            )

        private fun PlaybackHistoryEntity.hasPerFileState(): Boolean {
            if (!externalSubtitlesRaw.isNullOrBlank()) return true
            return listOf<Any?>(
                subtitleDelaySec,
                audioDelaySec,
                audioTrackId,
                subtitleTrackId,
                secondarySubtitleTrackId,
            ).any { it != null }
        }

        private fun PlaybackHistoryEntity.perFileStateOrNull(): PerFilePlaybackState? {
            if (!hasPerFileState()) return null
            return PerFilePlaybackState(
                subtitleDelaySec = subtitleDelaySec ?: 0.0,
                audioDelaySec = audioDelaySec ?: 0.0,
                audioTrackId = audioTrackId,
                subtitleTrackId = subtitleTrackId,
                secondarySubtitleTrackId = secondarySubtitleTrackId,
                externalSubtitles = PersistedExternalSubtitle.parse(externalSubtitlesRaw.orEmpty()),
            )
        }
    }
}
