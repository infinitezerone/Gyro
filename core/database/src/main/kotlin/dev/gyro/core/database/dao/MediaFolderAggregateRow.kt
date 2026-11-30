package dev.gyro.core.database.dao

/** Projection of the per-folder totals query in [MediaItemDao]. */
data class MediaFolderAggregateRow(
    /** 文件夹身份，用于分组与过滤；不能拿显示名代替。 */
    val folderId: String,
    val folderName: String,
    val videoCount: Int,
    val totalSizeBytes: Long,
    val latestModified: Long,
    val previewUriString: String? = null,
)
