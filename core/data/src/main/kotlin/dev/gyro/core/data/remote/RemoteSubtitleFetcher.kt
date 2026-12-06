package dev.gyro.core.data.remote

import android.content.Context
import android.net.Uri
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.network.openlist.OpenListClient
import dev.gyro.core.network.smb.SmbBrowser
import dev.gyro.core.network.RemoteBrowserDispatcher
import dev.gyro.core.network.webdav.WebDavClient
import dev.gyro.core.network.webdav.WebDavClientFactory
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.SubtitleFileTypes
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * 远程（WebDAV/SMB）配套字幕的发现与下载。
 *
 * 字幕只有 KB 级，直接下载到应用缓存后以本地文件交给 mpv（sub-add）：
 * - WebDAV 的轨道级 URL 无法携带 per-file 认证头，mpv 裸连会被 401 拒掉；
 * - SMB 只能经本地中继访问，而中继 URL 是随会话的随机 token，对播放器不可见。
 * 缓存按 `<cacheDir>/remote-subtitles/<sourceId>/` 组织，大小与修改时间都命中时免下载。
 */
@Singleton
class RemoteSubtitleFetcher @Inject constructor(
    private val sourceRepository: RemoteSourceRepository,
    private val browserDispatcher: RemoteBrowserDispatcher,
    private val smbBrowser: SmbBrowser,
    private val webDavClientFactory: WebDavClientFactory,
    private val openListClient: OpenListClient,
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) {

    /** 返回与 [videoUri]（`gyrodav://`/`gyrosmb://`）同名配套的已缓存字幕文件 URI 列表。 */
    suspend fun fetchCompanionSubtitles(videoUri: Uri, videoDisplayName: String?): List<Uri> =
        withContext(ioDispatcher) {
            val uriString = videoUri.toString()
            val sourceId = RemoteUri.sourceId(uriString) ?: return@withContext emptyList()
            val videoPath = RemoteUri.path(uriString) ?: return@withContext emptyList()
            val source = sourceRepository.getSource(sourceId) ?: return@withContext emptyList()

            // 匹配基准取远程真实文件名（去掉扩展名），而非显示名——displayTitle 已剥掉扩展名。
            val videoBase = SubtitleFileTypes.videoBaseName(videoPath.substringAfterLast('/'))
            if (videoBase.isEmpty()) return@withContext emptyList()
            val parentPath = videoPath.substringBeforeLast('/', missingDelimiterValue = "")

            val matches = try {
                browserDispatcher.browserFor(source.type)
                    .list(source, parentPath)
                    .filter { entry -> !entry.isDirectory && SubtitleFileTypes.isMatchingSubtitle(entry.name, videoBase) }
            } catch (t: Throwable) {
                Log.w(TAG, "Remote subtitle discovery failed for $uriString: ${t.message}")
                return@withContext emptyList()
            }
            if (matches.isEmpty()) return@withContext emptyList()

            val dirHash = RemoteUri.stableItemId(sourceId, parentPath).toULong().toString(16)
            val cacheDir = File(File(File(context.cacheDir, CACHE_DIR_NAME), sourceId), dirHash)
                .apply { mkdirs() }
            val results = mutableListOf<Uri>()
            for (entry in matches) {
                try {
                    results.add(Uri.fromFile(fetch(source, entry, cacheDir)))
                } catch (t: Throwable) {
                    Log.w(TAG, "Remote subtitle download failed: ${entry.path}: ${t.message}")
                }
            }
            if (results.isNotEmpty()) {
                Log.i(TAG, "Fetched ${results.size} remote companion subtitle(s) for $videoBase")
            }
            results
        }

    private suspend fun fetch(source: RemoteSource, entry: RemoteFileEntry, cacheDir: File): File {
        val cacheFile = File(cacheDir, entry.name)
        if (cacheFile.isFile && cacheFile.length() == entry.sizeBytes && cacheFile.lastModified() == entry.lastModifiedMs) {
            return cacheFile
        }
        when (source.type) {
            RemoteSourceType.SMB -> {
                val size = smbBrowser.fileSize(source, entry.path)
                if (size <= 0L) throw IllegalStateException("Remote subtitle missing: ${entry.path}")
                cacheFile.outputStream().use { out ->
                    smbBrowser.streamRange(source, entry.path, 0L, size, out)
                }
            }

            RemoteSourceType.WEBDAV -> {
                val httpUrl = WebDavClient.buildUrl(
                    host = source.host,
                    port = source.port,
                    useTls = source.useTls,
                    basePath = source.basePath,
                    subPath = entry.path,
                )
                val client = webDavClientFactory.create(source)
                client.newCall(Request.Builder().url(httpUrl).build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("HTTP ${response.code} fetching subtitle ${entry.path}")
                    }
                    val body = response.body ?: throw IllegalStateException("Empty subtitle body")
                    body.byteStream().use { input ->
                        cacheFile.outputStream().use { out -> input.copyTo(out) }
                    }
                }
            }

            RemoteSourceType.OPENLIST -> {
                val info = openListClient.getFile(source, entry.path)
                val reqBuilder = Request.Builder().url(info.url)
                for ((name, value) in info.headers) {
                    reqBuilder.header(name, value)
                }
                val client = openListClient.openDownloadClient(source)
                client.newCall(reqBuilder.build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("HTTP ${response.code} fetching subtitle ${entry.path}")
                    }
                    val body = response.body ?: throw IllegalStateException("Empty subtitle body")
                    body.byteStream().use { input ->
                        cacheFile.outputStream().use { out -> input.copyTo(out) }
                    }
                }
            }
        }
        // 最佳努力：写入远端修改时间，供下次免下载判断；失败只影响缓存效率。
        cacheFile.setLastModified(entry.lastModifiedMs)
        return cacheFile
    }

    /** 清理指定远程来源缓存的配套字幕文件（删除服务器配置时调用）。 */
    suspend fun clearSourceCache(sourceId: String) {
        if (sourceId.isBlank()) return
        withContext(ioDispatcher) {
            File(File(context.cacheDir, CACHE_DIR_NAME), sourceId).deleteRecursively()
        }
    }

    private companion object {
        const val TAG = "Gyro/RemoteSub"
        const val CACHE_DIR_NAME = "remote-subtitles"
    }
}
