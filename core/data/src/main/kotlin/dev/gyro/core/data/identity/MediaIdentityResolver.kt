package dev.gyro.core.data.identity

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.subtitle.VideoFingerprintExtractor
import dev.gyro.core.database.dao.DownloadTaskDao
import dev.gyro.core.database.entity.DownloadTaskEntity
import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.MediaIdentity
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.RemoteUri
import java.util.concurrent.ConcurrentHashMap
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Resolves any playback URI to the canonical media identity used for progress storage.
 *
 * - remote source / direct URL -> the stable source reference (sourceId + path) or URL itself.
 * - completed download copy -> the source identity stored on its download task.
 * - ordinary local file -> content fingerprint (size + video hashes), not its path/URI.
 *
 * Returns null when no identity can be derived (e.g. a tiny/unreadable local file); callers then
 * fall back to the legacy uri string so no existing history is lost.
 */
fun interface MediaIdentityResolver {
    suspend fun resolve(uriString: String): String?

    /**
     * Non-blocking lookup used on the load path: stable references are calculated inline, local
     * fingerprints only come from the in-memory cache. Never performs file I/O.
     */
    fun resolveCachedOrStable(uriString: String): String? =
        MediaIdentity.fromStableReference(uriString)
}

@Singleton
class DefaultMediaIdentityResolver @Inject constructor(
    private val downloadTaskDao: DownloadTaskDao,
    private val fingerprintExtractor: VideoFingerprintExtractor,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : MediaIdentityResolver {

    private val cache = ConcurrentHashMap<String, String>()

    override fun resolveCachedOrStable(uriString: String): String? {
        val key = uriString.trim()
        if (key.isEmpty()) return null
        return cache[key] ?: MediaIdentity.fromStableReference(key)
    }

    override suspend fun resolve(uriString: String): String? {
        val key = uriString.trim()
        if (key.isEmpty()) return null
        cache[key]?.let { return it }
        val resolved = withContext(ioDispatcher) { compute(key) }
        if (resolved != null) cache.putIfAbsent(key, resolved)
        return resolved
    }

    private suspend fun compute(uriString: String): String? {
        MediaIdentity.fromStableReference(uriString)?.let { return it }

        if (uriString.startsWith("file:", ignoreCase = true)) {
            val path = runCatching { URI(uriString).path }.getOrNull()
            if (!path.isNullOrEmpty()) {
                val task = downloadTaskDao.findByLocalPath(path)
                if (task != null) return identityOfTask(task)
            }
        }

        val fingerprint = fingerprintExtractor.extract(uriString) ?: return null
        return MediaIdentity.fromFingerprint(fingerprint)
    }

    private fun identityOfTask(task: DownloadTaskEntity): String? =
        when (DownloadSourceKind.entries.firstOrNull { it.name == task.sourceType }) {
            DownloadSourceKind.HTTP_URL -> MediaIdentity.fromStableReference(task.path) ?: task.path
            DownloadSourceKind.WEBDAV -> RemoteUri.build(RemoteSourceType.WEBDAV, task.sourceId, task.path)
            DownloadSourceKind.OPENLIST -> RemoteUri.build(RemoteSourceType.OPENLIST, task.sourceId, task.path)
            DownloadSourceKind.SMB -> RemoteUri.build(RemoteSourceType.SMB, task.sourceId, task.path)
            null -> null
        }
}
