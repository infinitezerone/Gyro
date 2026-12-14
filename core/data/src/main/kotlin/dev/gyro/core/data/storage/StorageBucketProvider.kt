package dev.gyro.core.data.storage

import dev.gyro.core.model.StorageBucketGroup
import dev.gyro.core.model.StorageBucketId
import dev.gyro.core.model.StorageBucketUsage
import java.io.File

/**
 * Extensible SPI for reporting and clearing an app-owned storage bucket via Hilt `@IntoSet`
 * multibinding. Feature or domain modules can contribute additional buckets without coupling
 * `:core:data` to higher layers.
 */
interface StorageBucketProvider {
    val id: StorageBucketId
    val group: StorageBucketGroup
    val clearable: Boolean

    /**
     * Top-level directory names under `context.cacheDir` owned by this provider so residual
     * `OTHER_CACHE` accounting never double-counts them.
     */
    val claimedCacheSubdirs: Set<String>
        get() = emptySet()

    suspend fun measure(): StorageBucketUsage

    suspend fun clear(): Long
}

fun measureDirectoryUsage(dir: File?): Pair<Long, Int> {
    if (dir == null || !dir.exists()) return 0L to 0
    if (dir.isFile) return dir.length() to 1
    var totalBytes = 0L
    var fileCount = 0
    val stack = ArrayDeque<File>()
    stack.add(dir)
    while (stack.isNotEmpty()) {
        val current = stack.removeLast()
        val children = current.listFiles() ?: continue
        for (child in children) {
            if (child.isDirectory) {
                stack.add(child)
            } else if (child.isFile) {
                totalBytes += child.length()
                fileCount++
            }
        }
    }
    return totalBytes to fileCount
}

fun clearDirectoryContents(dir: File?): Long {
    if (dir == null || !dir.exists()) return 0L
    val before = measureDirectoryUsage(dir).first
    if (dir.isFile) {
        runCatching { dir.delete() }
    } else {
        dir.listFiles()?.forEach { child ->
            runCatching { child.deleteRecursively() }
        }
    }
    val after = measureDirectoryUsage(dir).first
    return (before - after).coerceAtLeast(0L)
}
