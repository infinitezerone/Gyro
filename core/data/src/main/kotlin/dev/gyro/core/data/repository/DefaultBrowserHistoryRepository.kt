package dev.gyro.core.data.repository

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.database.dao.BrowserHistoryDao
import dev.gyro.core.database.entity.BrowserHistoryEntity
import dev.gyro.core.model.BrowserHistoryEntry
import java.net.URI
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Singleton
class DefaultBrowserHistoryRepository @Inject constructor(
    private val dao: BrowserHistoryDao,
    private val clock: GyroClock,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : BrowserHistoryRepository {

    override fun observeHistory(): Flow<List<BrowserHistoryEntry>> =
        dao.observeAll()
            .map { entities -> entities.map { it.toModel() } }
            .distinctUntilChanged()

    override fun searchHistory(query: String): Flow<List<BrowserHistoryEntry>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return observeHistory()
        return dao.search(escapeLike(trimmed))
            .map { entities -> entities.map { it.toModel() } }
            .distinctUntilChanged()
    }

    override suspend fun recordVisit(url: String, title: String) {
        val trimmedUrl = url.trim()
        if (trimmedUrl.isEmpty()) return
        val normalized = normalizeHttpUrl(trimmedUrl) ?: return
        val effectiveTitle = title.trim().ifBlank { normalized.host }
        val entry = BrowserHistoryEntity(
            url = normalized.url,
            title = effectiveTitle,
            host = normalized.host,
            visitedAtMs = clock.nowEpochMs(),
        )
        withContext(ioDispatcher) {
            dao.upsert(entry)
        }
    }

    override suspend fun deleteByUrl(url: String) {
        val trimmedUrl = url.trim()
        if (trimmedUrl.isEmpty()) return
        val normalizedUrl = normalizeHttpUrl(trimmedUrl)?.url
        withContext(ioDispatcher) {
            if (normalizedUrl != null) {
                dao.deleteByUrl(normalizedUrl)
            }
            if (normalizedUrl != trimmedUrl) {
                dao.deleteByUrl(trimmedUrl)
            }
        }
    }

    override suspend fun clearAll() {
        withContext(ioDispatcher) {
            dao.clearAll()
        }
    }
}

private data class NormalizedHttpUrl(
    val url: String,
    val host: String,
)

private fun normalizeHttpUrl(rawUrl: String): NormalizedHttpUrl? {
    val parsed = runCatching { URI(rawUrl) }.getOrNull() ?: return null
    val scheme = parsed.scheme?.lowercase(Locale.ROOT) ?: return null
    if (scheme != "http" && scheme != "https") return null
    val host = parsed.host?.takeIf { it.isNotBlank() }?.lowercase(Locale.ROOT) ?: return null
    val port = parsed.port
    val portPart = when {
        port == -1 -> ""
        scheme == "http" && port == 80 -> ""
        scheme == "https" && port == 443 -> ""
        else -> ":$port"
    }
    val userInfoPart = parsed.rawUserInfo?.let { "$it@" }.orEmpty()
    val pathPart = parsed.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
    val queryPart = parsed.rawQuery?.let { "?$it" }.orEmpty()
    val normalized = "$scheme://$userInfoPart$host$portPart$pathPart$queryPart"
    return NormalizedHttpUrl(url = normalized, host = host)
}

private fun escapeLike(raw: String): String = raw
    .replace("\\", "\\\\")
    .replace("%", "\\%")
    .replace("_", "\\_")
