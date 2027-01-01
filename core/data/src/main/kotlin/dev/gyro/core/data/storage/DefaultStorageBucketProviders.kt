package dev.gyro.core.data.storage

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.AiSubtitleModelManager
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.ExternalSubtitleStore
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.ThumbnailRepository
import coil3.ImageLoader
import coil3.disk.DiskCache
import dev.gyro.core.data.thumbnail.FilmstripDiskCache
import dev.gyro.core.data.thumbnail.LocalThumbnailLoader
import dev.gyro.core.data.thumbnail.RemoteThumbnailLoaderQualifier
import dev.gyro.core.data.thumbnail.ThumbnailDiskCache
import dev.gyro.core.model.StorageBucketGroup
import dev.gyro.core.model.StorageBucketId
import dev.gyro.core.model.StorageBucketUsage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ThumbnailCacheBucketProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
    private val thumbnailRepository: ThumbnailRepository,
    @LocalThumbnailLoader private val localThumbnailLoader: ImageLoader,
    @RemoteThumbnailLoaderQualifier private val remoteThumbnailLoader: ImageLoader,
    @FilmstripDiskCache private val filmstripDiskCache: DiskCache,
) : StorageBucketProvider {

    override val id: StorageBucketId = StorageBucketId.THUMBNAIL_CACHE
    override val group: StorageBucketGroup = StorageBucketGroup.CACHE
    override val clearable: Boolean = true
    override val claimedCacheSubdirs: Set<String> =
        setOf(
            "coil3_disk_cache",
            "coil3_remote_image_cache",
            "image_cache",
            // Legacy dir cleaned up on cache clear
            "stream_thumbnails",
            ThumbnailDiskCache.FILMSTRIP_DISK_CACHE_DIR_NAME,
        )

    override suspend fun measure(): StorageBucketUsage = withContext(ioDispatcher) {
        val dirs = resolveDirs()
        var bytes = 0L
        var count = 0
        for (dir in dirs) {
            val (dirBytes, dirCount) = measureDirectoryUsage(dir)
            bytes += dirBytes
            count += dirCount
        }
        StorageBucketUsage(
            id = id,
            group = group,
            bytes = bytes,
            itemCount = count,
            clearable = clearable,
        )
    }

    override suspend fun clear(): Long = withContext(ioDispatcher) {
        val before = measure().bytes
        runCatching { localThumbnailLoader.memoryCache?.clear() }
        runCatching { localThumbnailLoader.diskCache?.clear() }
        runCatching { remoteThumbnailLoader.memoryCache?.clear() }
        runCatching { remoteThumbnailLoader.diskCache?.clear() }
        runCatching { filmstripDiskCache.clear() }
        resolveDirs().forEach { clearDirectoryContents(it) }
        runCatching { thumbnailRepository.release() }
        val after = measure().bytes
        (before - after).coerceAtLeast(0L)
    }

    private fun resolveDirs(): List<File> {
        val cacheDirs = claimedCacheSubdirs.map { File(context.cacheDir, it) }
        val coilDiskDir = runCatching {
            localThumbnailLoader.diskCache?.directory?.toFile()
        }.getOrNull()
        return if (coilDiskDir != null && cacheDirs.none { it.absolutePath == coilDiskDir.absolutePath }) {
            cacheDirs + coilDiskDir
        } else {
            cacheDirs
        }
    }
}

@Singleton
class SubtitleCacheBucketProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : StorageBucketProvider {

    override val id: StorageBucketId = StorageBucketId.SUBTITLE_CACHE
    override val group: StorageBucketGroup = StorageBucketGroup.CACHE
    override val clearable: Boolean = true
    override val claimedCacheSubdirs: Set<String> =
        setOf("online_subtitles", "remote-subtitles", "sub_export", "ai_subtitles")

    override suspend fun measure(): StorageBucketUsage = withContext(ioDispatcher) {
        var bytes = 0L
        var count = 0
        for (name in claimedCacheSubdirs) {
            val (dirBytes, dirCount) = measureDirectoryUsage(File(context.cacheDir, name))
            bytes += dirBytes
            count += dirCount
        }
        StorageBucketUsage(
            id = id,
            group = group,
            bytes = bytes,
            itemCount = count,
            clearable = clearable,
        )
    }

    override suspend fun clear(): Long = withContext(ioDispatcher) {
        var freed = 0L
        for (name in claimedCacheSubdirs) {
            freed += clearDirectoryContents(File(context.cacheDir, name))
        }
        freed
    }
}

@Singleton
class ShaderCacheBucketProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : StorageBucketProvider {

    override val id: StorageBucketId = StorageBucketId.SHADER_CACHE
    override val group: StorageBucketGroup = StorageBucketGroup.CACHE
    override val clearable: Boolean = true
    override val claimedCacheSubdirs: Set<String> = setOf("mpv_shaders")

    override suspend fun measure(): StorageBucketUsage = withContext(ioDispatcher) {
        val (bytes, count) = measureDirectoryUsage(File(context.cacheDir, "mpv_shaders"))
        StorageBucketUsage(
            id = id,
            group = group,
            bytes = bytes,
            itemCount = count,
            clearable = clearable,
        )
    }

    override suspend fun clear(): Long = withContext(ioDispatcher) {
        clearDirectoryContents(File(context.cacheDir, "mpv_shaders"))
    }
}

@Singleton
class BrowserCacheBucketProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : StorageBucketProvider {

    override val id: StorageBucketId = StorageBucketId.BROWSER_CACHE
    override val group: StorageBucketGroup = StorageBucketGroup.CACHE
    override val clearable: Boolean = true
    override val claimedCacheSubdirs: Set<String> = setOf("WebView", "browser_favicons")

    override suspend fun measure(): StorageBucketUsage = withContext(ioDispatcher) {
        var bytes = 0L
        var count = 0
        for (name in claimedCacheSubdirs) {
            val (dirBytes, dirCount) = measureDirectoryUsage(File(context.cacheDir, name))
            bytes += dirBytes
            count += dirCount
        }
        StorageBucketUsage(
            id = id,
            group = group,
            bytes = bytes,
            itemCount = count,
            clearable = clearable,
        )
    }

    override suspend fun clear(): Long = withContext(ioDispatcher) {
        var freed = 0L
        for (name in claimedCacheSubdirs) {
            freed += clearDirectoryContents(File(context.cacheDir, name))
        }
        freed
    }
}

@Singleton
class ExternalSubtitlesBucketProvider @Inject constructor(
    private val externalSubtitleStore: ExternalSubtitleStore,
    private val playbackHistoryRepository: PlaybackHistoryRepository,
) : StorageBucketProvider {

    override val id: StorageBucketId = StorageBucketId.EXTERNAL_SUBTITLES
    override val group: StorageBucketGroup = StorageBucketGroup.USER_DATA
    override val clearable: Boolean = true

    override suspend fun measure(): StorageBucketUsage {
        val (bytes, count) = externalSubtitleStore.measureUsage()
        return StorageBucketUsage(
            id = id,
            group = group,
            bytes = bytes,
            itemCount = count,
            clearable = clearable,
        )
    }

    override suspend fun clear(): Long {
        val before = externalSubtitleStore.measureUsage().first
        playbackHistoryRepository.clearAllExternalSubtitles()
        val after = externalSubtitleStore.measureUsage().first
        return (before - after).coerceAtLeast(0L)
    }
}

@Singleton
class LocalDanmakuBucketProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : StorageBucketProvider {

    override val id: StorageBucketId = StorageBucketId.LOCAL_DANMAKU
    override val group: StorageBucketGroup = StorageBucketGroup.USER_DATA
    override val clearable: Boolean = true

    override suspend fun measure(): StorageBucketUsage = withContext(ioDispatcher) {
        val (bytes, count) = measureDirectoryUsage(File(context.filesDir, "danmaku_xml"))
        StorageBucketUsage(
            id = id,
            group = group,
            bytes = bytes,
            itemCount = count,
            clearable = clearable,
        )
    }

    override suspend fun clear(): Long = withContext(ioDispatcher) {
        clearDirectoryContents(File(context.filesDir, "danmaku_xml"))
    }
}

@Singleton
class AiSubtitleModelsBucketProvider @Inject constructor(
    private val modelManager: AiSubtitleModelManager,
) : StorageBucketProvider {

    override val id: StorageBucketId = StorageBucketId.AI_SUBTITLE_MODELS
    override val group: StorageBucketGroup = StorageBucketGroup.USER_DATA
    override val clearable: Boolean = true

    override suspend fun measure(): StorageBucketUsage {
        val (bytes, count) = modelManager.measureUsage()
        return StorageBucketUsage(
            id = id,
            group = group,
            bytes = bytes,
            itemCount = count,
            clearable = clearable,
        )
    }

    override suspend fun clear(): Long = modelManager.clearAll()
}

@Singleton
class OfflineDownloadsBucketProvider @Inject constructor(
    private val downloadRepository: DownloadRepository,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : StorageBucketProvider {

    override val id: StorageBucketId = StorageBucketId.OFFLINE_DOWNLOADS
    override val group: StorageBucketGroup = StorageBucketGroup.USER_DATA
    override val clearable: Boolean = false

    override suspend fun measure(): StorageBucketUsage = withContext(ioDispatcher) {
        val (bytes, count) = downloadRepository.measureOfflineUsage()
        StorageBucketUsage(
            id = id,
            group = group,
            bytes = bytes,
            itemCount = count,
            clearable = clearable,
        )
    }

    override suspend fun clear(): Long = 0L
}
