package dev.gyro.core.database.entity

import androidx.room3.Entity
import androidx.room3.Index

/**
 * One video the app knows about, from any source, persisted so the library survives process death.
 *
 * The rows are the source of truth for the home screen: a cold start reads this table instead of
 * re-querying MediaStore or walking granted SAF folders. [isVisible] is a soft delete — a row that a
 * sync no longer found stays behind so playback history and favorites keep resolving to a real
 * metadata row instead of a dangling uri.
 */
@Entity(
    tableName = "media_item",
    primaryKeys = ["uri"],
    indices = [
        Index(value = ["source"]),
        Index(value = ["isVisible"]),
        Index(value = ["dateModified"]),
    ],
)
data class MediaItemEntity(
    val uri: String,
    /** [MediaSource.MEDIASTORE] or [MediaSource.SAF]; a string so new sources need no migration. */
    val source: String,
    /** MediaStore row id; 0 for SAF documents, which are identified by their tree/document uri. */
    val mediaId: Long,
    val displayName: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val dateModified: Long,
    val folderName: String,
        /**
     * Stable identifier of the containing folder: MediaStore uses RELATIVE_PATH while SAF leaves it empty and derives it from the uri.
     * Both the library and folder settings group by it; never use `folderName`, which only holds the leaf name.
     */
    val folderKey: String? = null,
    val mimeType: String?,
    val isVisible: Boolean,
    /** When the metadata in this row last changed (not when it was last seen). */
    val metadataUpdatedAt: Long,
)

/** Stable identifiers for the scanners that feed [MediaItemEntity]. */
object MediaSource {
    const val MEDIASTORE = "mediastore"
    const val SAF = "saf"
}
