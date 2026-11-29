package dev.gyro.core.network.smb

import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmbBrowserTest {

    @Test
    fun `toSmbPath converts slashes to backslashes and trims edges`() {
        assertEquals("", SmbBrowser.toSmbPath(""))
        assertEquals("", SmbBrowser.toSmbPath("/"))
        assertEquals("Movies\\Action\\demo.mkv", SmbBrowser.toSmbPath("/Movies/Action/demo.mkv"))
        assertEquals("Movies\\demo.mkv", SmbBrowser.toSmbPath("Movies/demo.mkv/"))
    }

    @Test
    fun `resolveShareAndRelativePath handles explicit and blank share sources`() {
        val explicit = RemoteSource(
            id = "s1",
            type = RemoteSourceType.SMB,
            name = "NAS",
            host = "192.168.1.10",
            port = 445,
            params = RemoteSourceParams.Smb(share = "/media/"),
        )
        assertEquals("media" to "", SmbBrowser.resolveShareAndRelativePath(explicit, ""))
        assertEquals("media" to "Movies/a.mkv", SmbBrowser.resolveShareAndRelativePath(explicit, "/Movies/a.mkv"))

        val autoShare = explicit.copy(params = RemoteSourceParams.Smb())
        assertNull(SmbBrowser.resolveShareAndRelativePath(autoShare, ""))
        assertNull(SmbBrowser.resolveShareAndRelativePath(autoShare, "/"))
        assertEquals("Movies" to "", SmbBrowser.resolveShareAndRelativePath(autoShare, "/Movies"))
        assertEquals("Movies" to "Action/a.mkv", SmbBrowser.resolveShareAndRelativePath(autoShare, "/Movies/Action/a.mkv"))
    }
}
