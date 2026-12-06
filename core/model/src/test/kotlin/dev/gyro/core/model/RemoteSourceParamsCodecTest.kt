package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSourceParamsCodecTest {

    @Test
    fun `round trip preserves fields incl escaping sensitive chars`() {
        val smb = RemoteSourceParams.Smb(share = "a\"b\nc\\d", domain = "WORKGROUP")
        assertEquals(smb, RemoteSourceParamsCodec.decode(RemoteSourceParamsCodec.encode(smb)))

        val webDav = RemoteSourceParams.WebDav(
            basePath = "/dav/",
            useTls = true,
            allowSelfSignedTls = true,
            customHeaders = "X-Auth: token",
        )
        assertEquals(webDav, RemoteSourceParamsCodec.decode(RemoteSourceParamsCodec.encode(webDav)))

        val openList = RemoteSourceParams.OpenList(
            basePath = "/Movies",
            useTls = true,
            allowSelfSignedTls = true,
        )
        assertEquals(openList, RemoteSourceParamsCodec.decode(RemoteSourceParamsCodec.encode(openList)))
    }

    @Test
    fun `missing keys fall back to defaults and unknown keys are ignored`() {
        assertEquals(RemoteSourceParams.Smb(), RemoteSourceParamsCodec.decode("""{"type":"smb"}"""))
        val decoded = RemoteSourceParamsCodec.decode("""{"type":"webdav","futureField":1,"basePath":"/dav"}""")
        assertEquals(RemoteSourceParams.WebDav(basePath = "/dav"), decoded)
    }

    @Test
    fun `corrupt content returns null for caller-side default fallback`() {
        assertNull(RemoteSourceParamsCodec.decode("not json"))
        assertNull(RemoteSourceParamsCodec.decode(""))
        assertNull(RemoteSourceParamsCodec.decode("""{"type":"unknown-proto"}"""))
    }

    @Test
    fun `kind maps back to source type`() {
        assertEquals(RemoteSourceType.SMB, RemoteSourceParams.Smb().kind)
        assertEquals(RemoteSourceType.WEBDAV, RemoteSourceParams.WebDav().kind)
        assertEquals(RemoteSourceType.OPENLIST, RemoteSourceParams.OpenList().kind)
    }
}
