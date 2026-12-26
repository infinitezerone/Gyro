package dev.gyro.feature.downloads

import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.DownloadTask
import java.util.Locale

internal data class DownloadGroupKey(
    val key: String,
    val title: String,
)

internal sealed interface CompletedDownloadEntry {
    data class Folder(
        val key: String,
        val title: String,
        val tasks: List<DownloadTask>,
        val totalBytes: Long,
        val latestCompletedAtMs: Long,
    ) : CompletedDownloadEntry

    data class Single(
        val task: DownloadTask,
    ) : CompletedDownloadEntry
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

internal fun buildCompletedDownloadEntries(
    completedTasks: List<DownloadTask>,
    collectionFolderByUri: Map<String, Pair<String, String>>,
    sortField: DownloadsSortField,
    sortAscending: Boolean,
): List<CompletedDownloadEntry> {
    if (completedTasks.isEmpty()) return emptyList()

    val grouped = linkedMapOf<String, Pair<DownloadGroupKey, MutableList<DownloadTask>>>()
    val ungrouped = mutableListOf<DownloadTask>()

    for (task in completedTasks) {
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
            add(CompletedDownloadEntry.Single(task))
        }
        for ((_, bucket) in grouped) {
            val (group, tasks) = bucket
            if (tasks.size >= 2) {
                add(
                    CompletedDownloadEntry.Folder(
                        key = group.key,
                        title = group.title,
                        tasks = sortTasks(tasks, sortField, sortAscending),
                        totalBytes = tasks.sumOf { it.totalBytes.coerceAtLeast(0L) },
                        latestCompletedAtMs = tasks.maxOf { it.completedAtMs ?: it.updatedAtMs },
                    ),
                )
            } else {
                add(CompletedDownloadEntry.Single(tasks.first()))
            }
        }
    }

    val comparator: Comparator<CompletedDownloadEntry> = when (sortField) {
        DownloadsSortField.TIME -> compareBy {
            when (it) {
                is CompletedDownloadEntry.Folder -> it.latestCompletedAtMs
                is CompletedDownloadEntry.Single -> it.task.completedAtMs ?: it.task.updatedAtMs
            }
        }
        DownloadsSortField.NAME -> compareBy {
            when (it) {
                is CompletedDownloadEntry.Folder -> it.title.lowercase(Locale.ROOT)
                is CompletedDownloadEntry.Single -> it.task.fileName.lowercase(Locale.ROOT)
            }
        }
        DownloadsSortField.SIZE -> compareBy {
            when (it) {
                is CompletedDownloadEntry.Folder -> it.totalBytes
                is CompletedDownloadEntry.Single -> it.task.totalBytes.coerceAtLeast(0L)
            }
        }
    }
    return entries.sortedWith(if (sortAscending) comparator else comparator.reversed())
}
