package dev.gyro.core.database.dao

/** Projection of the per-folder totals query in [MediaItemDao]. */
data class MediaFolderAggregateRow(
    /** Folder identity used for grouping and filtering; never substitute the display name. */
    val folderId: String,
    val folderName: String,
    val videoCount: Int,
    val totalSizeBytes: Long,
    val latestModified: Long,
    val previewUriString: String? = null,
)
