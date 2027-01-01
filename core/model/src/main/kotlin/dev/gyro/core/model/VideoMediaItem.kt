package dev.gyro.core.model

import dev.gyro.core.model.time.formatDuration
import java.util.Locale

/** Local video media item data model */
data class VideoMediaItem(
    val id: Long,
    val uriString: String,
    val displayName: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val dateModified: Long,
    val folderName: String,
    val mimeType: String? = null,
        /**
     * Stable identifier of the containing folder, provided by the data source (MediaStore uses RELATIVE_PATH, SAF uses the parent document id).
     *
     * Empty means the source did not provide one and the caller must derive it from the uri. Never substitute [folderName]:
     * that is only the leaf directory name, so same-named subdirectories under different parents collide.
     */
    val folderKey: String? = null,
    val thumbnailUrl: String? = null,
    /** Per-item HTTP headers (for M3U entries: `#EXTVLCOPT` User-Agent / Referer). */
    val httpHeaders: Map<String, String> = emptyMap(),
) {
        /**
     * Folder identity fully consistent with library grouping, hiding and skip calibration.
     *
     * Rows without folderKey (legacy data, provider missing columns) degrade to `legacy:<dir name>`;
     * the prefix must match SQL's `COALESCE(folderKey, 'legacy:' || folderName)`,
     * otherwise the same directory computes different keys for list filtering and hiding.
     */
    val folderId: String get() = folderKey ?: "legacy:$folderName"

    /** Strongly typed folder identity for navigation and filtering boundaries. */
    val typedFolderId: FolderId get() = FolderId(folderId)

    /** URI string alias for direct string access */
    val uri: String get() = uriString

    /** Formats duration (e.g. 05:24 or 01:23:45) */
    val formattedDuration: String
        get() = formatDuration(durationMs)

    /** Formats file size (e.g. 125.4 MB, 1.2 GB) */
    val formattedSize: String
        get() {
            if (sizeBytes <= 0) return "--"
            val kb = sizeBytes / 1024.0
            val mb = kb / 1024.0
            val gb = mb / 1024.0
            return when {
                gb >= 1.0 -> String.format(Locale.US, "%.1f GB", gb)
                mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
                else -> String.format(Locale.US, "%.0f KB", kb)
            }
        }

    /** Resolution badge (e.g. 4K, 2K, 1080P, 720P) */
    val resolutionBadge: String?
        get() = formatResolutionLabel(width, height, uppercaseP = true)
}
