package dev.gyro.core.data.download

import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.network.openlist.OpenListClient
import dev.gyro.core.network.webdav.WebDavClient
import dev.gyro.core.network.webdav.WebDavClientFactory
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.Headers
import okhttp3.OkHttpClient

/** Fresh transport details for one download attempt; the URL may be newly signed on every call. */
data class ResolvedDownloadRequest(
    val url: String,
    val headers: Headers,
    val client: OkHttpClient,
)

/**
 * Resolves a stable remote reference (source id + path) into a request for one attempt.
 * Must be called again for every resume: signed URLs such as OpenList's are never persisted.
 */
fun interface DownloadSourceResolver {
    suspend fun resolve(
        sourceId: String,
        sourceType: RemoteSourceType,
        path: String,
    ): ResolvedDownloadRequest
}

@Singleton
class RemoteDownloadSourceResolver @Inject constructor(
    private val sourceRepository: RemoteSourceRepository,
    private val openListClient: OpenListClient,
    private val webDavClientFactory: WebDavClientFactory,
) : DownloadSourceResolver {

    override suspend fun resolve(
        sourceId: String,
        sourceType: RemoteSourceType,
        path: String,
    ): ResolvedDownloadRequest {
        val source = sourceRepository.getSource(sourceId)
            ?: throw IOException("Remote source no longer exists: $sourceId")
        return when (source.type) {
            RemoteSourceType.WEBDAV -> ResolvedDownloadRequest(
                url = WebDavClient.buildUrl(
                    host = source.host,
                    port = source.port,
                    useTls = source.useTls,
                    basePath = source.basePath,
                    subPath = path,
                ).toString(),
                headers = Headers.headersOf(),
                client = webDavClientFactory.create(source),
            )

            RemoteSourceType.OPENLIST -> {
                val info = openListClient.getFile(source, path)
                val headers = Headers.Builder().apply {
                    info.headers.forEach { (name, value) -> addUnsafeNonAscii(name, value) }
                }.build()
                ResolvedDownloadRequest(
                    url = info.url,
                    headers = headers,
                    client = openListClient.openDownloadClient(source),
                )
            }

            RemoteSourceType.SMB -> throw IOException("SMB offline download is not supported yet")
        }
    }
}

