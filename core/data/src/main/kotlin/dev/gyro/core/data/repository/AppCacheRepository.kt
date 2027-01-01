package dev.gyro.core.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.storage.StorageBucketProvider
import dev.gyro.core.data.storage.measureDirectoryUsage
import dev.gyro.core.model.AppStorageReport
import dev.gyro.core.model.StorageBucketGroup
import dev.gyro.core.model.StorageBucketId
import dev.gyro.core.model.StorageBucketUsage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

interface AppCacheRepository {
    suspend fun measureCacheBytes(): Long

    /** Clears all temporary caches (user-saved resources untouched) and returns the freed byte count. */
    suspend fun clearCache(): Long

    suspend fun measureStorageReport(): AppStorageReport = AppStorageReport()

    suspend fun clearBucket(id: StorageBucketId): Long = 0L
}

@Singleton
class DefaultAppCacheRepository internal constructor(
    private val cacheDir: File,
    private val ioDispatcher: CoroutineDispatcher,
    private val providers: Set<@JvmSuppressWildcards StorageBucketProvider>,
) : AppCacheRepository {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
        providers: Set<@JvmSuppressWildcards StorageBucketProvider>,
    ) : this(
        cacheDir = context.cacheDir,
        ioDispatcher = ioDispatcher,
        providers = providers,
    )

    override suspend fun measureCacheBytes(): Long = withContext(ioDispatcher) {
        measureDirectoryUsage(cacheDir).first
    }

    override suspend fun measureStorageReport(): AppStorageReport = withContext(ioDispatcher) {
        val usages = ArrayList<StorageBucketUsage>(providers.size + 1)
        for (provider in providers) {
            usages.add(provider.measure())
        }
        val (otherBytes, otherCount) = measureOtherCacheUsage()
        if (otherBytes > 0L) {
            usages.add(
                StorageBucketUsage(
                    id = StorageBucketId.OTHER_CACHE,
                    group = StorageBucketGroup.CACHE,
                    bytes = otherBytes,
                    itemCount = otherCount,
                    clearable = true,
                ),
            )
        }
        usages.sortBy { it.id.ordinal }
        AppStorageReport(buckets = usages)
    }

    override suspend fun clearCache(): Long = withContext(ioDispatcher) {
        val beforeBytes = measureDirectoryUsage(cacheDir).first
        for (provider in providers) {
            if (provider.group == StorageBucketGroup.CACHE && provider.clearable) {
                provider.clear()
            }
        }
        clearOtherCacheEntries()
        val afterBytes = measureDirectoryUsage(cacheDir).first
        (beforeBytes - afterBytes).coerceAtLeast(0L)
    }

    override suspend fun clearBucket(id: StorageBucketId): Long = withContext(ioDispatcher) {
        if (id == StorageBucketId.OTHER_CACHE) {
            return@withContext clearOtherCacheEntries()
        }
        val provider = providers.firstOrNull { it.id == id } ?: return@withContext 0L
        if (!provider.clearable) return@withContext 0L
        provider.clear()
    }

    private fun claimedCacheSubdirs(): Set<String> =
        providers.asSequence()
            .filter { it.group == StorageBucketGroup.CACHE }
            .flatMap { it.claimedCacheSubdirs.asSequence() }
            .toSet()

    private fun measureOtherCacheUsage(): Pair<Long, Int> {
        val claimed = claimedCacheSubdirs()
        val children = cacheDir.listFiles() ?: return 0L to 0
        var totalBytes = 0L
        var totalCount = 0
        for (child in children) {
            if (child.name !in claimed) {
                val (bytes, count) = measureDirectoryUsage(child)
                totalBytes += bytes
                totalCount += count
            }
        }
        return totalBytes to totalCount
    }

    private fun clearOtherCacheEntries(): Long {
        val claimed = claimedCacheSubdirs()
        val before = measureOtherCacheUsage().first
        cacheDir.listFiles()?.forEach { child ->
            if (child.name !in claimed) {
                runCatching { child.deleteRecursively() }
            }
        }
        val after = measureOtherCacheUsage().first
        return (before - after).coerceAtLeast(0L)
    }
}
