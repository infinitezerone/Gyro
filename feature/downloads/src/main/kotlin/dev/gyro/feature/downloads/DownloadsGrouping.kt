package dev.gyro.feature.downloads

import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import java.util.Locale

internal data class DownloadGroupKey(
    val key: String,
    val title: String,
)

internal sealed interface DownloadEntry {
    data class Folder(
        val key: String,
        val title: String,
        val tasks: List<DownloadTask>,
        val totalBytes: Long,
        val downloadedBytes: Long,
        val completedCount: Int,
        val activeCount: Int,
        val hasRunningTasks: Boolean,
        val hasFailedTasks: Boolean,
        val latestActivityAtMs: Long,
    ) : DownloadEntry {
        val progressFraction: Float?
            get() = if (activeCount > 0 && totalBytes > 0L) {
                (downloadedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
            } else {
                null
            }
    }

    data class Single(
        val task: DownloadTask,
    ) : DownloadEntry
}

internal data class ActiveQueueSummary(
    val totalCount: Int,
    val downloadingCount: Int,
    val queuedCount: Int,
    val pausedCount: Int,
    val failedCount: Int,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val bytesPerSecond: Long,
    val etaSeconds: Long?,
    val waitingForWifi: Boolean,
) {
    val hasRunning: Boolean get() = downloadingCount > 0 || queuedCount > 0
    val hasResumable: Boolean get() = pausedCount > 0 || failedCount > 0
    val allResumableFailed: Boolean get() = failedCount > 0 && pausedCount == 0
    val progressFraction: Float?
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            null
        }
}

internal fun resolveDownloadGroup(
    task: DownloadTask,
    collectionFolderByUri: Map<String, Pair<String, String>>,
): DownloadGroupKey? {
    collectionFolderByUri[task.remoteUri]?.let { (folderId, folderTitle) ->
        val trimmed = folderTitle.trim()
        if (trimmed.isNotEmpty()) {
            return DownloadGroupKey(key = "collection:$folderId", title = trimmed)
        }
    }
    if (task.sourceKind != DownloadSourceKind.HTTP_URL) {
        val normalized = task.path.trimEnd('/')
        val parent = normalized.substringBeforeLast('/', "")
        val name = parent.substringAfterLast('/').trim()
        if (name.isNotEmpty()) {
            return DownloadGroupKey(key = "remote:${task.sourceId}:$parent", title = name)
        }
    }
    return null
}

/**
 * Groups all download tasks (active and completed) into a stable offline library tree.
 * Tasks belonging to a collection or remote folder always live inside their folder even when
 * only one item exists; ungrouped direct HTTP URLs stay flat as [DownloadEntry.Single].
 */
internal fun buildDownloadEntries(
    tasks: List<DownloadTask>,
    collectionFolderByUri: Map<String, Pair<String, String>>,
    sortField: DownloadsSortField,
    sortAscending: Boolean,
): List<DownloadEntry> {
    if (tasks.isEmpty()) return emptyList()

    val grouped = linkedMapOf<String, Pair<DownloadGroupKey, MutableList<DownloadTask>>>()
    val ungrouped = mutableListOf<DownloadTask>()

    for (task in tasks) {
        val group = resolveDownloadGroup(task, collectionFolderByUri)
        if (group == null) {
            ungrouped += task
        } else {
            val bucket = grouped.getOrPut(group.key) { group to mutableListOf() }
            bucket.second += task
        }
    }

    val entries = buildList {
        for (task in ungrouped) {
            add(DownloadEntry.Single(task))
        }
        for ((_, bucket) in grouped) {
            add(folderEntry(bucket, sortField, sortAscending))
        }
    }
    return entries.sortedWith(downloadEntryComparator(sortField, sortAscending))
}

private fun folderEntry(
    bucket: Pair<DownloadGroupKey, MutableList<DownloadTask>>,
    sortField: DownloadsSortField,
    sortAscending: Boolean,
): DownloadEntry.Folder {
    val (group, groupTasks) = bucket
    val sortedTasks = sortTasks(groupTasks, sortField, sortAscending)
    val completedCount = sortedTasks.count { it.status == DownloadStatus.COMPLETED }
    return DownloadEntry.Folder(
        key = group.key,
        title = group.title,
        tasks = sortedTasks,
        totalBytes = sortedTasks.sumOf { it.totalBytes.coerceAtLeast(0L) },
        downloadedBytes = sortedTasks.sumOf { downloadedBytesForTask(it) },
        completedCount = completedCount,
        activeCount = sortedTasks.size - completedCount,
        hasRunningTasks = sortedTasks.any {
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
        },
        hasFailedTasks = sortedTasks.any { it.status == DownloadStatus.FAILED },
        latestActivityAtMs = sortedTasks.maxOf { it.completedAtMs ?: it.updatedAtMs },
    )
}

private fun downloadedBytesForTask(task: DownloadTask): Long =
    if (task.status == DownloadStatus.COMPLETED && task.totalBytes > 0L) {
        task.totalBytes
    } else {
        task.downloadedBytes.coerceAtLeast(0L)
    }

private fun downloadEntryComparator(
    sortField: DownloadsSortField,
    sortAscending: Boolean,
): Comparator<DownloadEntry> {
    val comparator: Comparator<DownloadEntry> = when (sortField) {
        DownloadsSortField.TIME -> compareBy {
            when (it) {
                is DownloadEntry.Folder -> it.latestActivityAtMs
                is DownloadEntry.Single -> it.task.completedAtMs ?: it.task.updatedAtMs
            }
        }
        DownloadsSortField.NAME -> compareBy {
            when (it) {
                is DownloadEntry.Folder -> it.title.lowercase(Locale.ROOT)
                is DownloadEntry.Single -> it.task.fileName.lowercase(Locale.ROOT)
            }
        }
        DownloadsSortField.SIZE -> compareBy {
            when (it) {
                is DownloadEntry.Folder -> it.totalBytes
                is DownloadEntry.Single -> it.task.totalBytes.coerceAtLeast(0L)
            }
        }
    }
    return if (sortAscending) comparator else comparator.reversed()
}

internal fun summarizeActiveQueue(
    activeTasks: List<DownloadTask>,
    speeds: Map<String, DownloadSpeed>,
    waitingForWifi: Boolean,
): ActiveQueueSummary? {
    if (activeTasks.isEmpty()) return null
    var downloadingCount = 0
    var queuedCount = 0
    var pausedCount = 0
    var failedCount = 0
    var downloadedBytes = 0L
    var totalBytes = 0L
    var bytesPerSecond = 0L
    var allKnownTotals = true

    for (task in activeTasks) {
        when (task.status) {
            DownloadStatus.DOWNLOADING -> {
                downloadingCount++
                bytesPerSecond += speeds[task.id]?.bytesPerSecond?.coerceAtLeast(0L) ?: 0L
            }
            DownloadStatus.QUEUED -> queuedCount++
            DownloadStatus.PAUSED -> pausedCount++
            DownloadStatus.FAILED -> failedCount++
            DownloadStatus.COMPLETED -> continue
        }
        downloadedBytes += task.downloadedBytes.coerceAtLeast(0L)
        if (task.totalBytes > 0L) {
            totalBytes += task.totalBytes
        } else {
            allKnownTotals = false
        }
    }

    val remainingBytes = (totalBytes - downloadedBytes).coerceAtLeast(0L)
    val etaSeconds = if (allKnownTotals && bytesPerSecond > 0L && remainingBytes > 0L) {
        (remainingBytes / bytesPerSecond).coerceAtLeast(1L)
    } else {
        null
    }

    return ActiveQueueSummary(
        totalCount = activeTasks.size,
        downloadingCount = downloadingCount,
        queuedCount = queuedCount,
        pausedCount = pausedCount,
        failedCount = failedCount,
        downloadedBytes = downloadedBytes,
        totalBytes = if (allKnownTotals) totalBytes else 0L,
        bytesPerSecond = bytesPerSecond,
        etaSeconds = etaSeconds,
        waitingForWifi = waitingForWifi && (downloadingCount > 0 || queuedCount > 0),
    )
}
