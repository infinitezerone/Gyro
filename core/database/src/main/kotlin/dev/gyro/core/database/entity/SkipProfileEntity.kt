package dev.gyro.core.database.entity

import androidx.room3.Entity
import androidx.room3.PrimaryKey

/**
 * Skip-intro/outro marker record, unique by scope key.
 *
 * Scope is a single level: the folder containing the media. Ranges are stored as two endpoints rather than a length -- intro may not
 * start at 0 and outro may not reach the end of the duration. Either range being `null` means it is not set.
 */
@Entity(tableName = "skip_profile")
data class SkipProfileEntity(
    @PrimaryKey val scopeKey: String,
    val introStartMs: Long?,
    val introEndMs: Long?,
    val outroStartMs: Long?,
    val outroEndMs: Long?,
    val source: String,
    val updatedAt: Long,
)
