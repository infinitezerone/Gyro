package dev.gyro.core.data.repository

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.database.dao.BrowserBookmarkDao
import dev.gyro.core.database.entity.BrowserBookmarkEntity
import dev.gyro.core.model.BrowserBookmark
import dev.gyro.core.model.HttpUrlNormalizer
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Singleton
class DefaultBrowserBookmarkRepository @Inject constructor(
    private val dao: BrowserBookmarkDao,
    private val clock: GyroClock,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : BrowserBookmarkRepository {

    override fun observeBookmarks(): Flow<List<BrowserBookmark>> =
        dao.observeAll()
            .map { entities -> entities.map { it.toModel() } }
            .distinctUntilChanged()
            .flowOn(ioDispatcher)

    override fun observeIsBookmarked(url: String): Flow<Boolean> {
        val trimmedUrl = url.trim()
        val normalizedUrl = HttpUrlNormalizer.normalizeHttpUrlOrNull(trimmedUrl)?.url ?: return flowOf(false)
        return dao.observeIsBookmarked(normalizedUrl).distinctUntilChanged()
    }

    override suspend fun addBookmark(url: String, title: String) {
        val trimmedUrl = url.trim()
        if (trimmedUrl.isEmpty()) return
        val normalized = HttpUrlNormalizer.normalizeHttpUrlOrNull(trimmedUrl) ?: return
        val effectiveTitle = title.trim().ifBlank { normalized.host }
        val entry = BrowserBookmarkEntity(
            url = normalized.url,
            title = effectiveTitle,
            host = normalized.host,
            createdAtMs = clock.nowEpochMs(),
        )
        withContext(ioDispatcher) {
            dao.upsert(entry)
        }
    }

    override suspend fun deleteByUrl(url: String) {
        val trimmedUrl = url.trim()
        if (trimmedUrl.isEmpty()) return
        val normalizedUrl = HttpUrlNormalizer.normalizeHttpUrlOrNull(trimmedUrl)?.url
        withContext(ioDispatcher) {
            if (normalizedUrl != null) {
                dao.deleteByUrl(normalizedUrl)
            }
            if (normalizedUrl != trimmedUrl) {
                dao.deleteByUrl(trimmedUrl)
            }
        }
    }

    override suspend fun toggleBookmark(url: String, title: String): Boolean {
        val trimmedUrl = url.trim()
        if (trimmedUrl.isEmpty()) return false
        val normalized = HttpUrlNormalizer.normalizeHttpUrlOrNull(trimmedUrl) ?: return false
        return withContext(ioDispatcher) {
            val existsNormalized = dao.observeIsBookmarked(normalized.url).first()
            val existsRaw = normalized.url != trimmedUrl && dao.observeIsBookmarked(trimmedUrl).first()
            if (existsNormalized || existsRaw) {
                dao.deleteByUrl(normalized.url)
                if (normalized.url != trimmedUrl) {
                    dao.deleteByUrl(trimmedUrl)
                }
                false
            } else {
                dao.upsert(
                    BrowserBookmarkEntity(
                        url = normalized.url,
                        title = title.trim().ifBlank { normalized.host },
                        host = normalized.host,
                        createdAtMs = clock.nowEpochMs(),
                    ),
                )
                true
            }
        }
    }
}
