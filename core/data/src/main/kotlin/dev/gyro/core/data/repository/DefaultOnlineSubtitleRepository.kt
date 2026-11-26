package dev.gyro.core.data.repository

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.OnlineSubtitleSearchResult
import dev.gyro.core.network.subtitle.OnlineSubtitleProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultOnlineSubtitleRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
    private val providers: Set<@JvmSuppressWildcards OnlineSubtitleProvider>,
) : OnlineSubtitleRepository {

    override suspend fun search(query: String): OnlineSubtitleSearchResult = withContext(ioDispatcher) {
        if (query.isBlank()) {
            return@withContext OnlineSubtitleSearchResult.Success(emptyList())
        }
        val aggregated = mutableListOf<OnlineSubtitleItem>()
        val seenUrls = HashSet<String>()
        var anySuccess = false
        var lastError: Throwable? = null

        for (provider in providers) {
            try {
                val items = provider.search(query)
                anySuccess = true
                for (item in items) {
                    if (seenUrls.add(item.downloadUrl)) {
                        aggregated.add(item)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                lastError = t
            }
        }

        if (anySuccess || providers.isEmpty()) {
            OnlineSubtitleSearchResult.Success(aggregated)
        } else {
            OnlineSubtitleSearchResult.Error(lastError?.message ?: "Network error")
        }
    }

    override suspend fun downloadToCache(item: OnlineSubtitleItem): Uri? = withContext(ioDispatcher) {
        val provider = providers.firstOrNull { it.name == item.sourceName }
            ?: providers.firstOrNull()
            ?: return@withContext null

        val cacheDir = File(context.cacheDir, CACHE_DIR_NAME)
        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            return@withContext null
        }

        trimCache(cacheDir)

        val safeBase = item.fileName
            .substringBeforeLast('.')
            .replace(Regex("""[^A-Za-z0-9._\-\u4E00-\u9FFF]+"""), "_")
            .trim('_')
            .take(48)
            .ifBlank { "subtitle" }
        val hash8 = Integer.toHexString(item.downloadUrl.hashCode()).padStart(8, '0').take(8)
        val ext = item.extension.lowercase().ifBlank { "srt" }
        val targetFile = File(cacheDir, "${safeBase}_${hash8}.$ext")

        if (provider.download(item, targetFile) && targetFile.exists() && targetFile.length() > 0L) {
            Uri.fromFile(targetFile)
        } else {
            null
        }
    }

    private fun trimCache(cacheDir: File) {
        val files = cacheDir.listFiles()?.filter { it.isFile } ?: return
        if (files.size < MAX_CACHED_FILES) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_CACHED_FILES + 1)
            .forEach { it.delete() }
    }

    companion object {
        private const val CACHE_DIR_NAME = "online_subtitles"
        private const val MAX_CACHED_FILES = 50
    }
}
