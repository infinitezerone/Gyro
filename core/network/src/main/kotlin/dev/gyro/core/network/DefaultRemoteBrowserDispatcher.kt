package dev.gyro.core.network

import dev.gyro.core.network.openlist.OpenListBrowser
import dev.gyro.core.network.smb.SmbBrowser
import dev.gyro.core.network.webdav.WebDavBrowser
import dev.gyro.core.model.RemoteSourceType
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultRemoteBrowserDispatcher @Inject constructor(
    private val webDavBrowser: WebDavBrowser,
    private val smbBrowser: SmbBrowser,
    private val openListBrowser: OpenListBrowser,
) : RemoteBrowserDispatcher {

    override suspend fun browserFor(type: RemoteSourceType): RemoteBrowser = when (type) {
        RemoteSourceType.WEBDAV -> webDavBrowser
        RemoteSourceType.SMB -> smbBrowser
        RemoteSourceType.OPENLIST -> openListBrowser
    }

    override fun invalidateSource(sourceId: String) {
        webDavBrowser.invalidateSource(sourceId)
        smbBrowser.invalidateSource(sourceId)
        openListBrowser.invalidateSource(sourceId)
    }
}
