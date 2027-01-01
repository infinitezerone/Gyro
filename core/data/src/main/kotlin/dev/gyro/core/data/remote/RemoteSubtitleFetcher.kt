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
 * Discovery and download of companion subtitles for remote sources (WebDAV/SMB).
 *
 * Subtitles are only KB-sized, so they are downloaded into the app cache and handed to mpv as local files (sub-add):
 * - WebDAV track URLs cannot carry per-file auth headers, so a direct mpv request is rejected with 401;
 * - SMB is only reachable through the local relay, whose URL is a per-session random token invisible to the player.
 * Cache is laid out as `<cacheDir>/remote-subtitles/<sourceId>/` and skips downloading when both size and mtime match.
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

    /** Returns cached companion subtitle file URIs matching the name of [videoUri] (`gyrodav://`/`gyrosmb://`). */
    suspend fun fetchCompanionSubtitles(videoUri: Uri, videoDisplayName: String?): List<Uri> =
        withContext(ioDispatcher) {
            val uriString = videoUri.toString()
            val sourceId = RemoteUri.sourceId(uriString) ?: return@withContext emptyList()
            val videoPath = RemoteUri.path(uriString) ?: return@withContext emptyList()
            val source = sourceRepository.getSource(sourceId) ?: return@withContext emptyList()

            // Match on the real remote file name (without extension) rather than the display name, since displayTitle already strips the extension.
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
        // Best effort: record the remote mtime for the next skip-download check; failure only affects cache efficiency.
        cacheFile.setLastModified(entry.lastModifiedMs)
        return cacheFile
    }

    /** Deletes cached companion subtitles for the given remote source (called when removing a server configuration). */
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
