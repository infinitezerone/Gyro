package dev.gyro.feature.history

import androidx.annotation.StringRes
import dev.gyro.core.designsystem.R
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Coarse chronological grouping used across Playback and Browser history lists.
 */
enum class HistoryDateBucket {
    TODAY,
    YESTERDAY,
    EARLIER,
}

/**
 * A non-empty chronological section preserving item order within its bucket.
 */
data class HistoryBucketGroup<T>(
    val bucket: HistoryDateBucket,
    val items: List<T>,
)

@StringRes
fun HistoryDateBucket.labelRes(): Int = when (this) {
    HistoryDateBucket.TODAY -> R.string.history_bucket_today
    HistoryDateBucket.YESTERDAY -> R.string.history_bucket_yesterday
    HistoryDateBucket.EARLIER -> R.string.history_bucket_earlier
}

/**
 * Classifies [timestampMs] relative to [nowMs] in [zoneId].
 *
 * Zero or negative timestamps classify as [HistoryDateBucket.EARLIER]; future timestamps
 * (such as mild clock skew) stay in [HistoryDateBucket.TODAY].
 */
fun classifyHistoryBucket(
    timestampMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): HistoryDateBucket {
    if (timestampMs <= 0L) return HistoryDateBucket.EARLIER
    val itemDate = Instant.ofEpochMilli(timestampMs).atZone(zoneId).toLocalDate()
    val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
    return when {
        !itemDate.isBefore(today) -> HistoryDateBucket.TODAY
        itemDate == today.minusDays(1) -> HistoryDateBucket.YESTERDAY
        else -> HistoryDateBucket.EARLIER
    }
}

/**
 * Groups [items] into `[TODAY, YESTERDAY, EARLIER]`, omitting empty buckets and preserving the
 * caller's relative ordering inside each bucket.
 */
fun <T> groupByHistoryBucket(
    items: List<T>,
    timestampOf: (T) -> Long,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): List<HistoryBucketGroup<T>> {
    if (items.isEmpty()) return emptyList()
    val buckets = linkedMapOf<HistoryDateBucket, MutableList<T>>(
        HistoryDateBucket.TODAY to mutableListOf(),
        HistoryDateBucket.YESTERDAY to mutableListOf(),
        HistoryDateBucket.EARLIER to mutableListOf(),
    )
    for (item in items) {
        val bucket = classifyHistoryBucket(timestampOf(item), nowMs = nowMs, zoneId = zoneId)
        buckets.getValue(bucket).add(item)
    }
    return buckets.entries
        .filter { it.value.isNotEmpty() }
        .map { (bucket, groupedItems) -> HistoryBucketGroup(bucket = bucket, items = groupedItems) }
}

private val TIME_ONLY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val MONTH_DAY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd", Locale.ROOT)

/**
 * Formats a history timestamp as `HH:mm` for today/yesterday or `MM-dd` for earlier records.
 * Returns `null` when [timestampMs] is invalid (`<= 0`).
 */
fun formatHistoryItemTime(
    timestampMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): String? {
    if (timestampMs <= 0L) return null
    val bucket = classifyHistoryBucket(timestampMs, nowMs = nowMs, zoneId = zoneId)
    val zoned = Instant.ofEpochMilli(timestampMs).atZone(zoneId)
    return when (bucket) {
        HistoryDateBucket.TODAY,
        HistoryDateBucket.YESTERDAY,
        -> zoned.format(TIME_ONLY_FORMATTER)
        HistoryDateBucket.EARLIER -> zoned.format(MONTH_DAY_FORMATTER)
    }
}

/**
 * Formats a compact video resolution label (e.g. `4K`, `1440p`, `1080p`, `720p`) from dimensions.
 * Handles landscape, portrait (`1080x1920`), and ultrawide cinema (`1920x800`, `3840x1600`).
 */
fun formatResolutionLabel(width: Int, height: Int): String? = when {
    width > 0 && height > 0 -> formatDualDimensionResolution(width, height)
    height > 0 -> formatHeightOnlyResolution(height)
    width > 0 -> formatWidthOnlyResolution(width)
    else -> null
}

private fun formatDualDimensionResolution(width: Int, height: Int): String {
    val longSide = maxOf(width, height)
    val shortSide = minOf(width, height)
    return when {
        shortSide >= 2160 || longSide >= 3840 -> "4K"
        shortSide >= 1440 || (longSide >= 2560 && shortSide >= 1200) -> "1440p"
        shortSide >= 1080 || longSide >= 1920 -> "1080p"
        shortSide >= 720 || longSide >= 1280 -> "720p"
        else -> "${shortSide}p"
    }
}

private fun formatHeightOnlyResolution(height: Int): String = when {
    height >= 2160 -> "4K"
    height >= 1440 -> "1440p"
    height >= 1080 -> "1080p"
    height >= 720 -> "720p"
    else -> "${height}p"
}

private fun formatWidthOnlyResolution(width: Int): String? = when {
    width >= 3840 -> "4K"
    width >= 2560 -> "1440p"
    width >= 1920 -> "1080p"
    width >= 1280 -> "720p"
    else -> null
}

/**
 * Returns a clean, `www.`-stripped host label for display and monogram generation.
 */
fun extractHistoryHost(host: String, url: String): String {
    val rawHost = host.trim().ifBlank {
        runCatching { URI(url).host.orEmpty() }.getOrDefault("")
    }
    return rawHost.trim().lowercase(Locale.ROOT).removePrefix("www.")
}
