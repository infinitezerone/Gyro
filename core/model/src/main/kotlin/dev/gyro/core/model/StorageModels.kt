package dev.gyro.core.model

/**
 * High-level classification for app-managed storage buckets:
 * - [CACHE]: disposable files that can be recreated automatically; included in "Clear all cache".
 * - [USER_DATA]: user-owned or per-file persisted resources; never cleared by "Clear all cache".
 */
enum class StorageBucketGroup {
    CACHE,
    USER_DATA,
}

/**
 * Canonical identifiers for Gyro's managed storage buckets in display order.
 */
enum class StorageBucketId {
    THUMBNAIL_CACHE,
    SUBTITLE_CACHE,
    SHADER_CACHE,
    BROWSER_CACHE,
    OTHER_CACHE,
    EXTERNAL_SUBTITLES,
    LOCAL_DANMAKU,
    CUSTOM_SHADERS,
    AI_SUBTITLE_MODELS,
    OFFLINE_DOWNLOADS,
}

/**
 * Snapshot of a single storage bucket's disk footprint and capabilities.
 */
data class StorageBucketUsage(
    val id: StorageBucketId,
    val group: StorageBucketGroup,
    val bytes: Long,
    val itemCount: Int = 0,
    val clearable: Boolean = true,
)

/**
 * Aggregated storage breakdown across all registered [StorageBucketGroup] buckets.
 */
data class AppStorageReport(
    val buckets: List<StorageBucketUsage> = emptyList(),
) {
    val totalCacheBytes: Long
        get() = buckets.filter { it.group == StorageBucketGroup.CACHE }.sumOf { it.bytes }

    val totalUserDataBytes: Long
        get() = buckets.filter { it.group == StorageBucketGroup.USER_DATA }.sumOf { it.bytes }

    val totalManagedBytes: Long
        get() = totalCacheBytes + totalUserDataBytes

    fun bucket(id: StorageBucketId): StorageBucketUsage? = buckets.firstOrNull { it.id == id }
}
