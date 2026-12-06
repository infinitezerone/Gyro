package dev.gyro.core.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.thumbnail.VideoThumbnailLoader
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

interface AppCacheRepository {
    suspend fun measureCacheBytes(): Long

    /** 清理磁盘与内存缩略图/字幕/着色器缓存，返回释放的字节数。 */
    suspend fun clearCache(): Long
}

@Singleton
class DefaultAppCacheRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
    private val thumbnailRepository: ThumbnailRepository,
) : AppCacheRepository {

    override suspend fun measureCacheBytes(): Long = withContext(ioDispatcher) {
        directorySize(context.cacheDir)
    }

    override suspend fun clearCache(): Long = withContext(ioDispatcher) {
        val beforeBytes = directorySize(context.cacheDir)
        context.cacheDir.listFiles()?.forEach { child ->
            runCatching { child.deleteRecursively() }
        }
        runCatching { VideoThumbnailLoader.get(context).memoryCache?.clear() }
        runCatching { VideoThumbnailLoader.get(context).diskCache?.clear() }
        runCatching { thumbnailRepository.release() }
        val afterBytes = directorySize(context.cacheDir)
        (beforeBytes - afterBytes).coerceAtLeast(0L)
    }

    private fun directorySize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        var total = 0L
        val stack = ArrayDeque<File>()
        stack.add(dir)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    stack.add(child)
                } else {
                    total += child.length()
                }
            }
        }
        return total
    }
}
