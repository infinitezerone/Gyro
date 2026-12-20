package dev.gyro.core.data.download

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.network.RemoteRangeReader
import dev.gyro.core.network.di.BaseHttpClient
import dev.gyro.core.network.openlist.OpenListRangeReader
import dev.gyro.core.network.smb.SmbBrowser
import dev.gyro.core.network.webdav.WebDavRangeReader
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import okhttp3.OkHttpClient

/**
 * Picks the protocol's existing range reader (the same ones the playback relay uses) and wraps
 * it in the download-engine adapter. The source is fetched fresh on every attempt, which is what
 * makes signed URLs renew after pause/reopen.
 */
@Singleton
class DefaultDownloadRangeReaderFactory @Inject constructor(
    private val sourceRepository: RemoteSourceRepository,
    private val webDavRangeReader: WebDavRangeReader,
    private val openListRangeReader: OpenListRangeReader,
    private val smbBrowser: SmbBrowser,
    @BaseHttpClient private val baseHttpClient: OkHttpClient,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : DownloadRangeReaderFactory {

    override suspend fun open(sourceId: String, path: String): DownloadRangeReader {
        val source = sourceRepository.getSource(sourceId)
            ?: throw IOException("Remote source no longer exists: $sourceId")
        val reader: RemoteRangeReader = when (source.type) {
            RemoteSourceType.WEBDAV -> webDavRangeReader
            RemoteSourceType.OPENLIST -> openListRangeReader
            RemoteSourceType.SMB -> smbBrowser
        }
        return RemoteRangeReaderDownloadAdapter(reader, source, path, ioDispatcher)
    }

    override suspend fun openUrl(url: String, headers: Map<String, String>): DownloadRangeReader =
        DirectHttpRangeReader(url = url, headers = headers, client = baseHttpClient, ioDispatcher = ioDispatcher)
}
