package dev.gyro.core.database.entity

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import dev.gyro.core.model.PerFilePlaybackState
import dev.gyro.core.model.PlaybackProgress

@Entity(
    tableName = "playback_history",
    indices = [Index(value = ["updatedAt"])],
)
data class PlaybackHistoryEntity(
    @PrimaryKey val uriString: String,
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
    val speed: Float? = null,
    val abLoopASeconds: Double? = null,
    val abLoopBSeconds: Double? = null,
    val audioTrackId: Int? = null,
    val subtitleTrackId: Int? = null,
    val httpHeadersRaw: String = "",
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
                speed = progress.perFileState?.speed,
                abLoopASeconds = progress.perFileState?.abLoopASeconds,
                abLoopBSeconds = progress.perFileState?.abLoopBSeconds,
                audioTrackId = progress.perFileState?.audioTrackId,
                subtitleTrackId = progress.perFileState?.subtitleTrackId,
                httpHeadersRaw = progress.httpHeadersRaw,
            )

        private fun PlaybackHistoryEntity.perFileStateOrNull(): PerFilePlaybackState? {
            if (subtitleDelaySec == null && audioDelaySec == null && speed == null &&
                abLoopASeconds == null && abLoopBSeconds == null &&
                audioTrackId == null && subtitleTrackId == null
            ) {
                return null
            }
            return PerFilePlaybackState(
                subtitleDelaySec = subtitleDelaySec ?: 0.0,
                audioDelaySec = audioDelaySec ?: 0.0,
                speed = speed ?: 1.0f,
                abLoopASeconds = abLoopASeconds ?: -1.0,
                abLoopBSeconds = abLoopBSeconds ?: -1.0,
                audioTrackId = audioTrackId,
                subtitleTrackId = subtitleTrackId,
            )
        }
    }
}
