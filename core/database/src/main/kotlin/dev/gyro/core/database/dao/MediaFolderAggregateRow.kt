package dev.gyro.core.database.dao

/** Projection of the per-folder totals query in [MediaItemDao]. */
data class MediaFolderAggregateRow(
    val folderName: String,
    val videoCount: Int,
    val totalSizeBytes: Long,
    val latestModified: Long,
    val previewUriString: String? = null,
)
