package dev.gyro.core.data.remote

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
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
    ): CastMediaTarget = withContext(ioDispatcher) {
        when {
            RemoteUri.isRemoteUri(uri) -> resolveRemote(uri, title)
            uri.startsWith("content://", ignoreCase = true) -> resolveContent(uri, title)
            uri.startsWith("file://", ignoreCase = true) || uri.startsWith("/") -> resolveLocalFile(uri, title)
            uri.startsWith("http://", ignoreCase = true) || uri.startsWith("https://", ignoreCase = true) ->
                resolveHttp(uri, title, httpHeaders)
            else -> throw IllegalArgumentException("Unsupported cast media URI: $uri")
        }
    }

    private suspend fun resolveRemote(uri: String, title: String?): CastMediaTarget {
        val sourceId = RemoteUri.sourceId(uri)
            ?: throw IllegalArgumentException("Invalid remote URI: $uri")
        val source = sourceRepository.getSource(sourceId)
            ?: throw IllegalStateException("Remote source missing: $sourceId")
        val path = RemoteUri.path(uri).orEmpty()
        val fileName = path.substringAfterLast('/').ifBlank { title?.takeIf { it.isNotBlank() } ?: "video.mp4" }
        val effectiveTitle = title?.takeIf { it.isNotBlank() } ?: fileName
        return when (RemoteUri.type(uri)) {
            RemoteSourceType.SMB -> serveRemote(source, smbBrowser, path, fileName, effectiveTitle)
            RemoteSourceType.WEBDAV -> serveRemote(source, webDavRangeReader, path, fileName, effectiveTitle)
            RemoteSourceType.OPENLIST -> resolveOpenList(source, path, fileName, effectiveTitle)
            null -> throw IllegalArgumentException("Unknown remote scheme: $uri")
        }
    }

    private fun resolveOpenList(
        source: RemoteSource,
        path: String,
        fileName: String,
        title: String,
    ): CastMediaTarget {
        val info = openListClient.getFile(source, path)
        val requiresProxy = info.headers.isNotEmpty() || (source.useTls && source.allowSelfSignedTls)
        if (!requiresProxy) {
            return CastMediaTarget(
                url = info.url,
                mimeType = mimeTypeFromName(fileName),
                title = title,
                isProxied = false,
            )
        }
        return serveRemote(source, openListRangeReader, path, fileName, title)
    }

    private fun serveRemote(
        source: RemoteSource,
        reader: RemoteRangeReader,
        relPath: String,
        fileName: String,
        title: String,
    ): CastMediaTarget {
        val url = castMediaServer.startServing(
            CastStreamSource.Remote(
                source = source,
                reader = reader,
                relPath = relPath,
                fileName = fileName,
            )
        )
        return CastMediaTarget(
            url = url,
            mimeType = mimeTypeFromName(fileName),
            title = title,
            isProxied = true,
        )
    }

    private fun resolveContent(uriString: String, title: String?): CastMediaTarget {
        val resolver = context?.contentResolver
        val parsed = Uri.parse(uriString)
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
        val url = castMediaServer.startServing(
            CastStreamSource.LocalContent(
                uriString = uriString,
                fileName = fileName,
                mimeType = mimeType,
            )
        )
        return CastMediaTarget(
            url = url,
            mimeType = mimeType ?: mimeTypeFromName(fileName),
            title = title?.takeIf { it.isNotBlank() } ?: baseName,
            isProxied = true,
        )
    }

    private fun resolveLocalFile(uriString: String, title: String?): CastMediaTarget {
        val filePath = if (uriString.startsWith("file://", ignoreCase = true)) {
            runCatching { File(URI(uriString)).absolutePath }
                .getOrElse { URLDecoder.decode(uriString.removePrefix("file://"), "UTF-8") }
        } else {
            uriString
        }
        val fileName = File(filePath).name.ifBlank { "video.mp4" }
        val url = castMediaServer.startServing(
            CastStreamSource.LocalFile(
                filePath = filePath,
                fileName = fileName,
            )
        )
        return CastMediaTarget(
            url = url,
            mimeType = mimeTypeFromName(fileName),
            title = title?.takeIf { it.isNotBlank() } ?: fileName,
            isProxied = true,
        )
    }

    private fun resolveHttp(
        uriString: String,
        title: String?,
        httpHeaders: Map<String, String>,
    ): CastMediaTarget {
        val urlPath = runCatching { URI(uriString).path.orEmpty() }.getOrDefault("")
        val fileName = urlPath.substringAfterLast('/').ifBlank { "stream.mp4" }
        val effectiveTitle = title?.takeIf { it.isNotBlank() } ?: fileName
        if (httpHeaders.isEmpty()) {
            return CastMediaTarget(
                url = uriString,
                mimeType = mimeTypeFromName(fileName),
                title = effectiveTitle,
                isProxied = false,
            )
        }
        val proxiedUrl = castMediaServer.startServing(
            CastStreamSource.ProxiedHttp(
                url = uriString,
                headers = httpHeaders,
                fileName = fileName,
            )
        )
        return CastMediaTarget(
            url = proxiedUrl,
            mimeType = mimeTypeFromName(fileName),
            title = effectiveTitle,
            isProxied = true,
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
