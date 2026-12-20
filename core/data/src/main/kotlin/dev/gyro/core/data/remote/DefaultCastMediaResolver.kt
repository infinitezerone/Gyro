package dev.gyro.core.data.remote

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.CastMediaResolver
import dev.gyro.core.model.CastMediaTarget
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.network.RemoteRangeReader
import dev.gyro.core.network.cast.CastMediaServer
import dev.gyro.core.network.cast.CastStreamSource
import dev.gyro.core.network.openlist.OpenListClient
import dev.gyro.core.network.openlist.OpenListRangeReader
import dev.gyro.core.network.smb.SmbBrowser
import dev.gyro.core.network.webdav.WebDavRangeReader
import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Resolves any media URI playable by Gyro into a LAN-reachable [CastMediaTarget] for DLNA TVs:
 * - Plain `http(s)://` without custom headers is sent directly to the TV;
 * - Header-protected `http(s)://`, `content://`, `file://`, `gyrosmb://`, `gyrodav://`, and
 *   restricted `gyroopenlist://` streams are served via [CastMediaServer].
 * - Optional local companion [subtitlePath] files are served alongside on [CastMediaServer].
 */
@Singleton
class DefaultCastMediaResolver internal constructor(
    private val context: Context?,
    private val sourceRepository: RemoteSourceRepository,
    private val castMediaServer: CastMediaServer,
    private val smbBrowser: SmbBrowser,
    private val webDavRangeReader: WebDavRangeReader,
    private val openListClient: OpenListClient,
    private val openListRangeReader: OpenListRangeReader,
    private val ioDispatcher: CoroutineDispatcher,
    @Suppress("UNUSED_PARAMETER") testMode: Boolean,
) : CastMediaResolver {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        sourceRepository: RemoteSourceRepository,
        castMediaServer: CastMediaServer,
        smbBrowser: SmbBrowser,
        webDavRangeReader: WebDavRangeReader,
        openListClient: OpenListClient,
        openListRangeReader: OpenListRangeReader,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
    ) : this(
        context = context,
        sourceRepository = sourceRepository,
        castMediaServer = castMediaServer,
        smbBrowser = smbBrowser,
        webDavRangeReader = webDavRangeReader,
        openListClient = openListClient,
        openListRangeReader = openListRangeReader,
        ioDispatcher = ioDispatcher,
        testMode = false,
    )

    override suspend fun resolveForCast(
        uri: String,
        title: String?,
        httpHeaders: Map<String, String>,
        subtitlePath: String?,
    ): CastMediaTarget = withContext(ioDispatcher) {
        when {
            RemoteUri.isRemoteUri(uri) -> resolveRemote(uri, title, subtitlePath)
            uri.startsWith("content://", ignoreCase = true) -> resolveContent(uri, title, subtitlePath)
            uri.startsWith("file://", ignoreCase = true) || uri.startsWith("/") ->
                resolveLocalFile(uri, title, subtitlePath)
            uri.startsWith("http://", ignoreCase = true) || uri.startsWith("https://", ignoreCase = true) ->
                resolveHttp(uri, title, httpHeaders, subtitlePath)
            else -> throw IllegalArgumentException("Unsupported cast media URI: $uri")
        }
    }

    private suspend fun resolveRemote(uri: String, title: String?, subtitlePath: String?): CastMediaTarget {
        val sourceId = RemoteUri.sourceId(uri)
            ?: throw IllegalArgumentException("Invalid remote URI: $uri")
        val source = sourceRepository.getSource(sourceId)
            ?: throw IllegalStateException("Remote source missing: $sourceId")
        val path = RemoteUri.path(uri).orEmpty()
        val fileName = path.substringAfterLast('/').ifBlank { title?.takeIf { it.isNotBlank() } ?: "video.mp4" }
        val effectiveTitle = title?.takeIf { it.isNotBlank() } ?: fileName
        return when (RemoteUri.type(uri)) {
            RemoteSourceType.SMB -> serveRemote(source, smbBrowser, path, fileName, effectiveTitle, subtitlePath)
            RemoteSourceType.WEBDAV -> serveRemote(source, webDavRangeReader, path, fileName, effectiveTitle, subtitlePath)
            RemoteSourceType.OPENLIST -> resolveOpenList(source, path, fileName, effectiveTitle, subtitlePath)
            null -> throw IllegalArgumentException("Unknown remote scheme: $uri")
        }
    }

    private fun resolveOpenList(
        source: RemoteSource,
        path: String,
        fileName: String,
        title: String,
        subtitlePath: String?,
    ): CastMediaTarget {
        val info = openListClient.getFile(source, path)
        val requiresProxy = info.headers.isNotEmpty() || (source.useTls && source.allowSelfSignedTls)
        if (!requiresProxy) {
            return directTargetWithOptionalSubtitle(
                directUrl = info.url,
                mimeType = mimeTypeFromName(fileName),
                title = title,
                subtitlePath = subtitlePath,
            )
        }
        return serveRemote(source, openListRangeReader, path, fileName, title, subtitlePath)
    }

    private fun serveRemote(
        source: RemoteSource,
        reader: RemoteRangeReader,
        relPath: String,
        fileName: String,
        title: String,
        subtitlePath: String?,
    ): CastMediaTarget = serveViaProxy(
        streamSource = CastStreamSource.Remote(
            source = source,
            reader = reader,
            relPath = relPath,
            fileName = fileName,
        ),
        mimeType = mimeTypeFromName(fileName),
        title = title,
        subtitlePath = subtitlePath,
    )

    private fun resolveContent(uriString: String, title: String?, subtitlePath: String?): CastMediaTarget {
        val resolver = context?.contentResolver
        val parsed = uriString.toUri()
        val displayName = resolver?.let { cr ->
            runCatching {
                cr.query(parsed, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && cursor.moveToFirst() && !cursor.isNull(idx)) cursor.getString(idx) else null
                }
            }.getOrNull()
        }
        val mimeType = resolver?.let { runCatching { it.getType(parsed) }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
        val baseName = displayName?.takeIf { it.isNotBlank() }
            ?: title?.takeIf { it.isNotBlank() }
            ?: "video"
        val fileName = if (baseName.contains('.')) baseName else "$baseName.${extensionForMime(mimeType)}"
        return serveViaProxy(
            streamSource = CastStreamSource.LocalContent(
                uriString = uriString,
                fileName = fileName,
                mimeType = mimeType,
            ),
            mimeType = mimeType ?: mimeTypeFromName(fileName),
            title = title?.takeIf { it.isNotBlank() } ?: baseName,
            subtitlePath = subtitlePath,
        )
    }

    private fun resolveLocalFile(uriString: String, title: String?, subtitlePath: String?): CastMediaTarget {
        val filePath = if (uriString.startsWith("file://", ignoreCase = true)) {
            runCatching { File(URI(uriString)).absolutePath }
                .getOrElse { URLDecoder.decode(uriString.removePrefix("file://"), "UTF-8") }
        } else {
            uriString
        }
        val fileName = File(filePath).name.ifBlank { "video.mp4" }
        return serveViaProxy(
            streamSource = CastStreamSource.LocalFile(
                filePath = filePath,
                fileName = fileName,
            ),
            mimeType = mimeTypeFromName(fileName),
            title = title?.takeIf { it.isNotBlank() } ?: fileName,
            subtitlePath = subtitlePath,
        )
    }

    private fun resolveHttp(
        uriString: String,
        title: String?,
        httpHeaders: Map<String, String>,
        subtitlePath: String?,
    ): CastMediaTarget {
        val urlPath = runCatching { URI(uriString).path.orEmpty() }.getOrDefault("")
        val fileName = urlPath.substringAfterLast('/').ifBlank { "stream.mp4" }
        val effectiveTitle = title?.takeIf { it.isNotBlank() } ?: fileName
        if (httpHeaders.isEmpty()) {
            return directTargetWithOptionalSubtitle(
                directUrl = uriString,
                mimeType = mimeTypeFromName(fileName),
                title = effectiveTitle,
                subtitlePath = subtitlePath,
            )
        }
        return serveViaProxy(
            streamSource = CastStreamSource.ProxiedHttp(
                url = uriString,
                headers = httpHeaders,
                fileName = fileName,
            ),
            mimeType = mimeTypeFromName(fileName),
            title = effectiveTitle,
            subtitlePath = subtitlePath,
        )
    }

    private fun serveViaProxy(
        streamSource: CastStreamSource,
        mimeType: String,
        title: String,
        subtitlePath: String?,
    ): CastMediaTarget {
        val urls = castMediaServer.startServingSession(
            streamSource = streamSource,
            subtitleFilePath = subtitlePath,
        )
        return CastMediaTarget(
            url = urls.mediaUrl ?: error("Cast media URL missing"),
            mimeType = mimeType,
            title = title,
            isProxied = true,
            subtitleUrl = urls.subtitleUrl,
            subtitleMimeType = urls.subtitleMimeType,
        )
    }

    private fun directTargetWithOptionalSubtitle(
        directUrl: String,
        mimeType: String,
        title: String,
        subtitlePath: String?,
    ): CastMediaTarget {
        val hasSubtitleFile = !subtitlePath.isNullOrBlank() && File(subtitlePath).isFile
        if (!hasSubtitleFile) {
            return CastMediaTarget(
                url = directUrl,
                mimeType = mimeType,
                title = title,
                isProxied = false,
            )
        }
        val urls = castMediaServer.startServingSession(
            streamSource = null,
            subtitleFilePath = subtitlePath,
        )
        return CastMediaTarget(
            url = directUrl,
            mimeType = mimeType,
            title = title,
            isProxied = urls.subtitleUrl != null,
            subtitleUrl = urls.subtitleUrl,
            subtitleMimeType = urls.subtitleMimeType,
        )
    }

    private companion object {
        private fun mimeTypeFromName(name: String): String =
            when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
                "mkv" -> "video/x-matroska"
                "mp4", "m4v" -> "video/mp4"
                "webm" -> "video/webm"
                "ts", "m2ts" -> "video/mp2t"
                "avi" -> "video/x-msvideo"
                "mov" -> "video/quicktime"
                "flv" -> "video/x-flv"
                "m3u8" -> "application/vnd.apple.mpegurl"
                else -> "video/mp4"
            }

        private fun extensionForMime(mimeType: String?): String = when (mimeType?.lowercase(Locale.US)) {
            "video/x-matroska" -> "mkv"
            "video/webm" -> "webm"
            "video/quicktime" -> "mov"
            "video/x-msvideo" -> "avi"
            "video/mp2t" -> "ts"
            else -> "mp4"
        }
    }
}
