package dev.gyro.core.database.entity

import androidx.room3.Entity
import androidx.room3.PrimaryKey

/**
 * Sync watermark per [MediaItemEntity.source].
 *
 * [lastSyncedAt] is what lets the UI tell "never scanned" (show a loading state) from "scanned and
 * genuinely empty" — the library table alone cannot express that difference. [lastGeneration] holds
 * the MediaStore generation the last scan observed, so an unchanged provider skips the scan entirely.
 */
@Entity(tableName = "media_sync_state")
data class MediaSyncStateEntity(
    @PrimaryKey val source: String,
    val lastSyncedAt: Long,
    val lastGeneration: Long,
)
