package dev.gyro.core.model

/**
 * Per-folder totals for the library's folder rows.
 *
 * Derived in SQL rather than from a list of videos, because the rendered list is paged and no longer
 * holds every file.
 */
data class MediaFolderSummary(
    /** 文件夹身份，用于选中与过滤；同名的不同文件夹必须分开。 */
    val folderId: String,
    val folderName: String,
    val videoCount: Int,
    val totalSizeBytes: Long,
    val latestModified: Long,
    val previewUriString: String? = null,
) {
    /** 强类型文件夹身份，用于导航与过滤边界。 */
    val typedFolderId: FolderId get() = FolderId(folderId)
}
