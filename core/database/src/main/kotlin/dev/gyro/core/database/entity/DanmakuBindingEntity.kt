package dev.gyro.core.database.entity

import androidx.room3.Entity
import androidx.room3.PrimaryKey

/**
 * Danmaku binding and offset memory for a single media item (keyed by normalized `mediaUri`):
 * - can bind a manually chosen Dandanplay episode, or a local `.xml` danmaku URI the user imported explicitly;
 * - remembers the per-video danmaku time offset [timeOffsetMs] (milliseconds) independently.
 */
@Entity(tableName = "danmaku_binding")
data class DanmakuBindingEntity(
    @PrimaryKey val mediaUri: String,
    val dandanAnimeId: Long?,
    val dandanAnimeTitle: String?,
    val dandanEpisodeId: Long?,
    val dandanEpisodeTitle: String?,
    val localXmlUri: String?,
    val timeOffsetMs: Long,
    val updatedAt: Long,
)
