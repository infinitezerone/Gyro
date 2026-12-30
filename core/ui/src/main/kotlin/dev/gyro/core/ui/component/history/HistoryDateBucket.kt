package dev.gyro.core.ui.component.history

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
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
 * Returns a clean, `www.`-stripped host label for display and monogram generation.
 */
fun extractHistoryHost(host: String, url: String): String {
    val rawHost = host.trim().ifBlank {
        runCatching { URI(url).host.orEmpty() }.getOrDefault("")
    }
    return rawHost.trim().lowercase(Locale.ROOT).removePrefix("www.")
}

@Composable
fun HistoryBucketHeader(
    bucket: HistoryDateBucket,
    count: Int,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(bucket.labelRes())
    Text(
        text = if (count > 0) "$label · $count" else label,
        style = GyroTypography.SectionHeader,
        color = GyroColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp),
    )
}
