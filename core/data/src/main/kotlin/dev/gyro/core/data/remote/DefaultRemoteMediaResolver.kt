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
 * 应用内远程播放 URI → mpv 可打开的目标：
 * - WebDAV：直连改写为真实 http(s) URL，凭据以 per-file `http-header-fields` 注入；
 *   带自定义请求头的来源改走本地中继（mpv per-file 选项串装不下多头部）；
 * - SMB：改写为本地 Range 中继 URL；
 * - OpenList：通过 `/api/fs/get` 获取真实直链与可选请求头后直连播放。
 * 凭据只存在于本次 loadfile 的选项里，不进全局引擎状态、不进日志与历史。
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
        // 自定义请求头时改走本地中继：mpv per-file 选项串不支持多头部（+= 语法在此
        // libmpv 的选项解析里不存在，已实测），中继侧用 OkHttp 注入头部，绕开一切转义限制。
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
