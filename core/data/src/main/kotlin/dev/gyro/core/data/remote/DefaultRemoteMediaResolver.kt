package dev.gyro.core.data.remote

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.network.RemoteRangeReader
import dev.gyro.core.network.RemoteRelayServer
import dev.gyro.core.network.openlist.OpenListClient
import dev.gyro.core.network.openlist.OpenListRangeReader
import dev.gyro.core.network.smb.SmbBrowser
import dev.gyro.core.network.webdav.WebDavRangeReader
import dev.gyro.core.network.webdav.WebDavClient
import dev.gyro.core.model.RemoteMediaResolver
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceHeaders
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.ResolvedRemoteTarget
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * In-app remote playback URI -> a target mpv can open:
 * - WebDAV: direct connections rewrite to the real http(s) URL with credentials injected via per-file `http-header-fields`;
 * sources with custom request headers go through the local relay (mpv per-file option strings cannot hold multiple headers);
 * - SMB: rewrites to a local Range relay URL;
 * - OpenList: fetches the real direct link and optional headers via `/api/fs/get`, then plays directly.
 * Credentials exist only in this loadfile's options, never in global engine state, logs or history.
 */
@Singleton
class DefaultRemoteMediaResolver @Inject constructor(
    private val sourceRepository: RemoteSourceRepository,
    private val relayServer: RemoteRelayServer,
    private val smbBrowser: SmbBrowser,
    private val webDavRangeReader: WebDavRangeReader,
    private val openListClient: OpenListClient,
    private val openListRangeReader: OpenListRangeReader,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : RemoteMediaResolver {

    override suspend fun resolve(uri: String): ResolvedRemoteTarget {
        val sourceId = RemoteUri.sourceId(uri)
            ?: throw IllegalArgumentException("Not a remote playback uri: $uri")
        val source = sourceRepository.getSource(sourceId)
            ?: throw IllegalStateException("Remote source missing: $sourceId")
        val path = RemoteUri.path(uri).orEmpty()
        return when (RemoteUri.type(uri)) {
            RemoteSourceType.WEBDAV -> resolveWebDav(source, path)
            RemoteSourceType.SMB -> resolveViaRelay(source, path, smbBrowser)
            RemoteSourceType.OPENLIST -> resolveOpenList(source, path)
            null -> throw IllegalArgumentException("Unknown remote scheme: $uri")
        }
    }

    private suspend fun resolveOpenList(source: RemoteSource, path: String): ResolvedRemoteTarget {
        val info = withContext(ioDispatcher) { openListClient.getFile(source, path) }
        val options = mutableListOf<Pair<String, String>>()
        val extraHeaders = mutableListOf<String>()
        for ((name, value) in info.headers) {
            when {
                name.equals("User-Agent", ignoreCase = true) -> options += "user-agent" to value
                name.equals("Referer", ignoreCase = true) -> options += "referrer" to value
                else -> extraHeaders += "$name: $value"
            }
        }
        if (extraHeaders.size > 1) {
            return resolveViaRelay(source, path, openListRangeReader)
        }
        if (extraHeaders.size == 1) {
            options += "http-header-fields" to extraHeaders.first()
        }
        if (source.useTls && source.allowSelfSignedTls) {
            options += "tls-verify" to "no"
        }
        return ResolvedRemoteTarget(targetUrl = info.url, perFileOptions = options)
    }

    private fun resolveWebDav(source: RemoteSource, path: String): ResolvedRemoteTarget {
        val url = WebDavClient.buildUrl(
            host = source.host,
            port = source.port,
            useTls = source.useTls,
            basePath = source.basePath,
            subPath = path,
        )
        val options = mutableListOf<Pair<String, String>>()
        if (source.username.isNotEmpty()) {
            val token = Base64.getEncoder()
                .encodeToString("${source.username}:${source.password}".toByteArray(Charsets.UTF_8))
            options += "http-header-fields" to "Authorization: Basic $token"
        }
        if (source.useTls && source.allowSelfSignedTls) {
            options += "tls-verify" to "no"
        }
        // Custom request headers go through the local relay: mpv per-file options cannot hold multiple headers (+= syntax does not
        // exist in libmpv's option parser, verified empirically); the relay injects headers with OkHttp, bypassing all escaping limits.
        if (RemoteSourceHeaders.parse(source.customHeaders).isNotEmpty()) {
            return resolveViaRelay(source, path, webDavRangeReader)
        }
        return ResolvedRemoteTarget(targetUrl = url.toString(), perFileOptions = options)
    }

    private fun resolveViaRelay(
        source: RemoteSource,
        path: String,
        reader: RemoteRangeReader,
    ): ResolvedRemoteTarget {
        val base = relayServer.ensureStarted(source, reader)
        val encodedPath = path.trim('/')
            .split('/')
            .filter { it.isNotEmpty() }
            .joinToString("/") { segment ->
                java.net.URLEncoder.encode(segment, Charsets.UTF_8.name()).replace("+", "%20")
            }
        val suffix = if (encodedPath.isEmpty()) "" else "/$encodedPath"
        return ResolvedRemoteTarget(targetUrl = "$base$suffix")
    }
}
