package dev.gyro.feature.library

import dev.gyro.core.model.FolderId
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

/** Folder list sort dimension. */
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

    fun toSettingsValue(): String = name

    companion object {
        fun fromSettingsValue(raw: String): FolderSortOrder =
            entries.firstOrNull { it.name == raw } ?: NAME_ASC
    }
}

/** Local media directory summary model aggregating video count, total size and latest modification time per directory. */
data class LocalFolderSummary(
    val folderId: FolderId,
    val folderName: String,
    val videoCount: Int,
    val totalSizeBytes: Long,
    val latestModified: Long,
    val previewUriString: String? = null,
    /** Non-null only when same-named folders appear on the same screen: the parent-path suffix that tells two 'S1' folders apart. */
    val folderPathHint: String? = null,
)

/** Aggregates local video directories by directory name and orders them by [sortOrder], with a stable A-Z name tie-break. */
fun buildLocalFolderSummaries(
    videos: List<VideoMediaItem>,
    sortOrder: FolderSortOrder = FolderSortOrder.NAME_ASC,
): List<LocalFolderSummary> {
    if (videos.isEmpty()) return emptyList()
    return sortLocalFolderSummaries(
        videos
            .groupBy { it.typedFolderId }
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

/**
 * Disambiguates display names of same-named folders.
 *
 * `folderName` (the leaf directory name) alone cannot tell `/Anime/Show1/S1` from `/Anime/Show2/S1` --
 * both cards would look identical. For each member of a conflicting group this computes the **shortest distinguishing parent-path suffix**:
 * compare the last level first, extend one level up on collision, until unique within the group.
 *
 * Sources with unstable or unreadable identity (SAF document ids are opaque strings) fall back to a short hash, staying distinguishable.
 * A hint is produced only on real name collisions; otherwise the subtitle is unchanged.
 */
fun List<LocalFolderSummary>.withFolderPathHints(): List<LocalFolderSummary> {
    val duplicated = groupingBy { it.folderName.trim().lowercase(Locale.US) }
        .eachCount()
        .filterValues { it > 1 }
        .keys
    if (duplicated.isEmpty()) return this

    // Candidate path segments per member; unreadable sources use their own short hash as the unique segment.
    val segmentsById = associate { summary ->
        summary.folderId to folderPathSegments(summary.folderId.value)
    }

    return map { summary ->
        val key = summary.folderName.trim().lowercase(Locale.US)
        if (key !in duplicated) return@map summary
        val own = segmentsById[summary.folderId].orEmpty()
        val others = filter { it.folderId != summary.folderId && it.folderName.trim().lowercase(Locale.US) == key }
            .map { segmentsById[it.folderId].orEmpty() }
        summary.copy(folderPathHint = shortestDistinguishingSuffix(own, others))
    }
}

/**
 * Card main title: normally the directory name; on a name collision the parent path is appended, making it `Show1/S1`.
 *
 * The path goes in the title rather than the subtitle -- a subtitle line only fits about 18 characters and truncates from the tail,
 * which would cut off exactly the distinguishing segment. The title is the first stop when scanning, and in a collision it replaces
 * the duplicated name itself, losing no information.
 */
fun LocalFolderSummary.cardTitle(unknownTitle: String): String {
    val name = folderName.ifBlank { unknownTitle }
    val hint = folderPathHint ?: return name
    return "$hint/$name"
}

/**
 * Folder identity -> human-readable title.
 *
 * `ms:` is already a relative path, so drop the prefix; SAF document ids are unreadable, so fall back to the directory name;
 * same for `legacy:`. Callers are responsible for distinguishing 'All videos' (null identity).
 */
fun folderReadableLabel(folderId: String?, fallbackName: String?): String? = when {
    folderId.isNullOrBlank() -> fallbackName
    folderId.startsWith("ms:") -> folderId.removePrefix("ms:")
    folderId.startsWith("legacy:") -> folderId.removePrefix("legacy:")
    else -> fallbackName?.takeIf { it.isNotBlank() } ?: folderId
}

/**
 * MediaStore keys are relative paths and can be read directly;
 * SAF document ids are opaque by official definition, so they are not parsed and a short hash is shown instead.
 */
private fun folderPathSegments(folderId: String): List<String> = when {
    folderId.startsWith("ms:") -> folderId.removePrefix("ms:")
        .split('/')
        .filter { it.isNotBlank() }
        .dropLast(1)
    folderId.startsWith("legacy:") -> emptyList()
    else -> listOf("#" + folderId.hashCode().toUInt().toString(16).padStart(8, '0').takeLast(4))
}

private fun shortestDistinguishingSuffix(own: List<String>, others: List<List<String>>): String? {
    if (own.isEmpty()) return null
    for (length in 1..own.size) {
        val candidate = own.takeLast(length)
        if (others.none { it.takeLast(length) == candidate }) return candidate.joinToString("/")
    }
    return own.joinToString("/")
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

/** Formats the total directory size (e.g. `4.2 GB`, `256.0 MB`), consistent with [VideoMediaItem.formattedSize]. */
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
