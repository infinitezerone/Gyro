package dev.gyro.feature.home.component

import dev.gyro.core.model.VideoMediaItem
import java.util.Locale

enum class FolderSortField {
    NAME,
    LATEST_MODIFIED,
    VIDEO_COUNT,
    TOTAL_SIZE;

    fun defaultOrder(): FolderSortOrder = when (this) {
        NAME -> FolderSortOrder.NAME_ASC
        LATEST_MODIFIED -> FolderSortOrder.LATEST_MODIFIED_DESC
        VIDEO_COUNT -> FolderSortOrder.VIDEO_COUNT_DESC
        TOTAL_SIZE -> FolderSortOrder.TOTAL_SIZE_DESC
    }
}

/**
 * 文件夹列表排序维度。
 */
enum class FolderSortOrder {
    NAME_ASC,
    NAME_DESC,
    LATEST_MODIFIED_DESC,
    LATEST_MODIFIED_ASC,
    VIDEO_COUNT_DESC,
    VIDEO_COUNT_ASC,
    TOTAL_SIZE_DESC,
    TOTAL_SIZE_ASC;

    val field: FolderSortField
        get() = when (this) {
            NAME_ASC, NAME_DESC -> FolderSortField.NAME
            LATEST_MODIFIED_DESC, LATEST_MODIFIED_ASC -> FolderSortField.LATEST_MODIFIED
            VIDEO_COUNT_DESC, VIDEO_COUNT_ASC -> FolderSortField.VIDEO_COUNT
            TOTAL_SIZE_DESC, TOTAL_SIZE_ASC -> FolderSortField.TOTAL_SIZE
        }

    val isAscending: Boolean
        get() = when (this) {
            NAME_ASC, LATEST_MODIFIED_ASC, VIDEO_COUNT_ASC, TOTAL_SIZE_ASC -> true
            NAME_DESC, LATEST_MODIFIED_DESC, VIDEO_COUNT_DESC, TOTAL_SIZE_DESC -> false
        }

    fun toggleDirection(): FolderSortOrder = when (this) {
        NAME_ASC -> NAME_DESC
        NAME_DESC -> NAME_ASC
        LATEST_MODIFIED_DESC -> LATEST_MODIFIED_ASC
        LATEST_MODIFIED_ASC -> LATEST_MODIFIED_DESC
        VIDEO_COUNT_DESC -> VIDEO_COUNT_ASC
        VIDEO_COUNT_ASC -> VIDEO_COUNT_DESC
        TOTAL_SIZE_DESC -> TOTAL_SIZE_ASC
        TOTAL_SIZE_ASC -> TOTAL_SIZE_DESC
    }
}

/**
 * 本地媒体目录摘要模型，按目录聚合视频数量、累计体积与最新修改时间。
 */
data class LocalFolderSummary(
    val folderId: String,
    val folderName: String,
    val videoCount: Int,
    val totalSizeBytes: Long,
    val latestModified: Long,
    val previewUriString: String? = null,
)

/**
 * 按目录名聚合并依 [sortOrder] 排列本地视频目录，同分值时按名称 A-Z 稳定兜底。
 */
fun buildLocalFolderSummaries(
    videos: List<VideoMediaItem>,
    sortOrder: FolderSortOrder = FolderSortOrder.NAME_ASC,
): List<LocalFolderSummary> {
    if (videos.isEmpty()) return emptyList()
    return sortLocalFolderSummaries(
        videos
            .groupBy { it.folderKey ?: it.folderName }
            .map { (folderId, items) ->
                LocalFolderSummary(
                    folderId = folderId,
                    folderName = items.first().folderName,
                    videoCount = items.size,
                    totalSizeBytes = items.sumOf { it.sizeBytes.coerceAtLeast(0L) },
                    latestModified = items.maxOfOrNull { it.dateModified } ?: 0L,
                    previewUriString = items.firstOrNull()?.uriString,
                )
            },
        sortOrder,
    )
}

/** Orders already-built folder rows; used when the rows come from SQL instead of a video list. */
fun sortLocalFolderSummaries(
    summaries: List<LocalFolderSummary>,
    sortOrder: FolderSortOrder,
): List<LocalFolderSummary> {
    val comparator = when (sortOrder) {
        FolderSortOrder.NAME_ASC -> compareBy<LocalFolderSummary> { it.folderName.lowercase(Locale.US) }
        FolderSortOrder.NAME_DESC -> compareByDescending<LocalFolderSummary> { it.folderName.lowercase(Locale.US) }
        FolderSortOrder.LATEST_MODIFIED_DESC ->
            compareByDescending<LocalFolderSummary> { it.latestModified }
                .thenBy { it.folderName.lowercase(Locale.US) }
        FolderSortOrder.LATEST_MODIFIED_ASC ->
            compareBy<LocalFolderSummary> { it.latestModified }
                .thenBy { it.folderName.lowercase(Locale.US) }
        FolderSortOrder.VIDEO_COUNT_DESC ->
            compareByDescending<LocalFolderSummary> { it.videoCount }
                .thenBy { it.folderName.lowercase(Locale.US) }
        FolderSortOrder.VIDEO_COUNT_ASC ->
            compareBy<LocalFolderSummary> { it.videoCount }
                .thenBy { it.folderName.lowercase(Locale.US) }
        FolderSortOrder.TOTAL_SIZE_DESC ->
            compareByDescending<LocalFolderSummary> { it.totalSizeBytes }
                .thenBy { it.folderName.lowercase(Locale.US) }
        FolderSortOrder.TOTAL_SIZE_ASC ->
            compareBy<LocalFolderSummary> { it.totalSizeBytes }
                .thenBy { it.folderName.lowercase(Locale.US) }
    }
    return summaries.sortedWith(comparator)
}

/**
 * 格式化累计目录体积（如 `4.2 GB`、`256.0 MB`），与 [VideoMediaItem.formattedSize] 保持一致。
 */
fun formatTotalSize(bytes: Long): String {
    if (bytes <= 0L) return "--"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.1f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
        else -> String.format(Locale.US, "%.0f KB", kb)
    }
}
