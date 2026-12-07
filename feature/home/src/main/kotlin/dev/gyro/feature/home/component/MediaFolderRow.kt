package dev.gyro.feature.home.component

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

    fun toSettingsValue(): String = name

    companion object {
        fun fromSettingsValue(raw: String): FolderSortOrder =
            entries.firstOrNull { it.name == raw } ?: NAME_ASC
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
    /** 仅当同一屏出现同名文件夹时才有值：用来把两个「S1」区分开的父路径后缀。 */
    val folderPathHint: String? = null,
) {
    val typedFolderId: FolderId get() = FolderId(folderId)
}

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

/**
 * 同名文件夹的显示名去歧义。
 *
 * 只靠 `folderName`（叶子目录名）区分不了 `/Anime/Show1/S1` 与 `/Anime/Show2/S1`，
 * 两张卡片会一模一样。这里给冲突组里的每个成员算一个**能区分开的最短父路径后缀**：
 * 先比最后一级，撞了就往前扩一级，直到组内唯一。
 *
 * 身份不稳定或不可读的来源（SAF 的 document id 是不透明串）退化为短哈希，保证仍然可区分。
 * 只在真的出现重名时才产生提示，正常情况下副标题不变。
 */
fun List<LocalFolderSummary>.withFolderPathHints(): List<LocalFolderSummary> {
    val duplicated = groupingBy { it.folderName.trim().lowercase(Locale.US) }
        .eachCount()
        .filterValues { it > 1 }
        .keys
    if (duplicated.isEmpty()) return this

    // 每个成员的候选路径段；不可读的来源用它自己的短哈希当唯一段。
    val segmentsById = associate { summary ->
        summary.folderId to folderPathSegments(summary.folderId)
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
 * 卡片主标题：正常情况下就是目录名；只有同名冲突时补上父路径，成为 `Show1/S1`。
 *
 * 路径放主标题而不是副标题——副标题一行只有约 18 个字符的宽度，且默认从尾部省略，
 * 恰好会把用来区分的那一段截掉。主标题才是扫视时的第一落点，而且冲突时它替换掉的正是
 * 那个重复的名字，不会丢失信息。
 */
fun LocalFolderSummary.cardTitle(unknownTitle: String): String {
    val name = folderName.ifBlank { unknownTitle }
    val hint = folderPathHint ?: return name
    return "$hint/$name"
}

/**
 * 文件夹身份 → 给人看的标题。
 *
 * `ms:` 后面本来就是相对路径，去掉前缀即可；SAF 的 document id 不可读，回落到目录名；
 * `legacy:` 同理。调用方负责区分「全部视频」（身份为 null）。
 */
fun folderReadableLabel(folderId: String?, fallbackName: String?): String? = when {
    folderId.isNullOrBlank() -> fallbackName
    folderId.startsWith("ms:") -> folderId.removePrefix("ms:")
    folderId.startsWith("legacy:") -> folderId.removePrefix("legacy:")
    else -> fallbackName?.takeIf { it.isNotBlank() } ?: folderId
}

/**
 * MediaStore 的 key 就是相对路径，可以直接读；
 * SAF 的 document id 按官方口径是不透明标识，不去拆它，用短哈希替代显示。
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
