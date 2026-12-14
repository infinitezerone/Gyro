package dev.gyro.feature.settings.storage

import dev.gyro.core.data.repository.AppCacheRepository
import dev.gyro.core.model.AppStorageReport
import dev.gyro.core.model.StorageBucketGroup
import dev.gyro.core.model.StorageBucketId
import dev.gyro.core.model.StorageBucketUsage
import dev.gyro.core.testing.util.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StorageManagementViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class FakeAppCacheRepository : AppCacheRepository {
        var buckets = mutableMapOf(
            StorageBucketId.THUMBNAIL_CACHE to StorageBucketUsage(
                id = StorageBucketId.THUMBNAIL_CACHE,
                group = StorageBucketGroup.CACHE,
                bytes = 1024L,
                itemCount = 4,
            ),
            StorageBucketId.SUBTITLE_CACHE to StorageBucketUsage(
                id = StorageBucketId.SUBTITLE_CACHE,
                group = StorageBucketGroup.CACHE,
                bytes = 512L,
                itemCount = 2,
            ),
            StorageBucketId.EXTERNAL_SUBTITLES to StorageBucketUsage(
                id = StorageBucketId.EXTERNAL_SUBTITLES,
                group = StorageBucketGroup.USER_DATA,
                bytes = 2048L,
                itemCount = 3,
                clearable = true,
            ),
        )

        override suspend fun measureCacheBytes(): Long =
            buckets.values.filter { it.group == StorageBucketGroup.CACHE }.sumOf { it.bytes }

        override suspend fun measureStorageReport(): AppStorageReport =
            AppStorageReport(buckets = buckets.values.sortedBy { it.id.ordinal })

        override suspend fun clearCache(): Long {
            var freed = 0L
            buckets.entries.forEach { (id, usage) ->
                if (usage.group == StorageBucketGroup.CACHE && usage.clearable) {
                    freed += usage.bytes
                    buckets[id] = usage.copy(bytes = 0L, itemCount = 0)
                }
            }
            return freed
        }

        override suspend fun clearBucket(id: StorageBucketId): Long {
            val usage = buckets[id] ?: return 0L
            if (!usage.clearable) return 0L
            val freed = usage.bytes
            buckets[id] = usage.copy(bytes = 0L, itemCount = 0)
            return freed
        }
    }

    @Test
    fun refresh_clearAllCache_andClearBucket_updateReportAndReportFreedBytes() = runTest {
        val repo = FakeAppCacheRepository()
        val viewModel = StorageManagementViewModel(repo)

        viewModel.refresh()
        advanceUntilIdle()

        assertEquals(1536L, viewModel.report.value?.totalCacheBytes)
        assertEquals(2048L, viewModel.report.value?.totalUserDataBytes)

        var freedAll = -1L
        viewModel.clearAllCache { freedAll = it }
        advanceUntilIdle()

        assertEquals(1536L, freedAll)
        assertFalse(viewModel.isClearing.value)
        assertEquals(0L, viewModel.report.value?.totalCacheBytes)
        assertEquals(2048L, viewModel.report.value?.totalUserDataBytes)

        var freedBucket = -1L
        viewModel.clearBucket(StorageBucketId.EXTERNAL_SUBTITLES) { freedBucket = it }
        advanceUntilIdle()

        assertEquals(2048L, freedBucket)
        assertFalse(viewModel.isClearing.value)
        assertEquals(0L, viewModel.report.value?.totalUserDataBytes)
    }
}
