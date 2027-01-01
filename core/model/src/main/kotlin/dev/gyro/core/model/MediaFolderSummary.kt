package dev.gyro.core.model

/**
 * Per-folder totals for the library's folder rows.
 *
 * Derived in SQL rather than from a list of videos, because the rendered list is paged and no longer
 * holds every file.
 */
data class MediaFolderSummary(
    /** Strongly typed folder identity used for selection and filtering; same-named distinct folders must stay separate. */
    val folderId: FolderId,
    val folderName: String,
    val videoCount: Int,
    val totalSizeBytes: Long,
    val latestModified: Long,
    val previewUriString: String? = null,
)
