package dev.gyro.feature.remote.protocol

import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.feature.remote.PasswordInputState
import dev.gyro.feature.remote.RemoteSourceForm
import dev.gyro.feature.remote.RemoteTestError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteProtocolSpecTest {

    @Test
    fun forScheme_preservesOpenListForHttpAndHttpsWhileRoutingDavToWebDav() {
        assertEquals(SmbProtocolSpec, RemoteProtocolSpec.forScheme("smb", RemoteSourceType.WEBDAV))
        assertEquals(OpenListProtocolSpec, RemoteProtocolSpec.forScheme("http", RemoteSourceType.OPENLIST))
        assertEquals(OpenListProtocolSpec, RemoteProtocolSpec.forScheme("https", RemoteSourceType.OPENLIST))
        assertEquals(WebDavProtocolSpec, RemoteProtocolSpec.forScheme("davs", RemoteSourceType.OPENLIST))
        assertEquals(WebDavProtocolSpec, RemoteProtocolSpec.forScheme("https", RemoteSourceType.SMB))
        assertNull(RemoteProtocolSpec.forScheme("ftp", RemoteSourceType.WEBDAV))
    }

    @Test
    fun toggleTls_swapsStandardPortsAndPreservesCustomPorts() {
        assertNull(SmbProtocolSpec.toggleTls(RemoteSourceForm(params = RemoteSourceParams.Smb()), true))

        val webDavTls = WebDavProtocolSpec.toggleTls(
            RemoteSourceForm(params = RemoteSourceParams.WebDav(useTls = false), port = "80"),
            useTls = true,
        )
        assertEquals("443", webDavTls?.port)
        assertTrue((webDavTls?.params as RemoteSourceParams.WebDav).useTls)

        val openListTls = requireNotNull(
            OpenListProtocolSpec.toggleTls(
                RemoteSourceForm(params = RemoteSourceParams.OpenList(useTls = false), port = "5244"),
                useTls = true,
            ),
        )
        assertEquals("443", openListTls.port)
        assertTrue((openListTls.params as RemoteSourceParams.OpenList).useTls)

        val openListBack = requireNotNull(OpenListProtocolSpec.toggleTls(openListTls, useTls = false))
        assertEquals("5244", openListBack.port)
        assertFalse((openListBack.params as RemoteSourceParams.OpenList).useTls)

        val customPort = OpenListProtocolSpec.toggleTls(
            RemoteSourceForm(params = RemoteSourceParams.OpenList(useTls = false), port = "15244"),
            useTls = true,
        )
        assertEquals("15244", customPort?.port)
        assertTrue((customPort?.params as RemoteSourceParams.OpenList).useTls)
    }

    @Test
    fun parseHostUrl_extractsProtocolDefaultsCredentialsAndPath() {
        val smb = RemoteAddressParser.parseHostUrl(
            RemoteSourceForm(params = RemoteSourceParams.WebDav()),
            "smb://alice:secret@nas.local/Movies/2026",
        )
        assertNotNull(smb)
        assertEquals(RemoteSourceType.SMB, smb?.type)
        assertEquals("nas.local", smb?.host)
        assertEquals("445", smb?.port)
        assertEquals("Movies", smb?.share)
        assertEquals("alice", smb?.username)
        assertEquals(PasswordInputState.Editing("secret"), smb?.passwordState)

        val openList = RemoteAddressParser.parseHostUrl(
            RemoteSourceForm(params = RemoteSourceParams.OpenList()),
            "https://alist.example.com/Library",
        )
        assertNotNull(openList)
        assertEquals(RemoteSourceType.OPENLIST, openList?.type)
        assertEquals("443", openList?.port)
        assertEquals("/Library", openList?.basePath)
        assertTrue(openList?.useTls == true)
    }

    @Test
    fun parseBareAddress_handlesUncIpv6AndRejectsUnbracketedIpv6() {
        val unc = RemoteAddressParser.parseBareAddress(
            RemoteSourceForm(params = RemoteSourceParams.Smb()),
            "\\\\192.168.1.10\\Anime\\Frieren",
        )
        assertEquals("192.168.1.10", unc?.host)
        assertEquals("Anime", unc?.share)

        val ipv6 = RemoteAddressParser.parseBareAddress(
            RemoteSourceForm(params = RemoteSourceParams.OpenList()),
            "[::1]:5244/movies/",
        )
        assertEquals("::1", ipv6?.host)
        assertEquals("5244", ipv6?.port)
        assertEquals("/movies", ipv6?.basePath)

        assertNull(
            RemoteAddressParser.parseBareAddress(
                RemoteSourceForm(params = RemoteSourceParams.Smb()),
                "fe80::1",
            ),
        )
    }

    @Test
    fun validateProtocolFields_checksCustomHeadersOnlyForWebDav() {
        val badWebDav = RemoteSourceForm(
            params = RemoteSourceParams.WebDav(customHeaders = "InvalidHeaderWithoutColon"),
        )
        assertTrue(WebDavProtocolSpec.validateProtocolFields(badWebDav) is RemoteTestError.HeaderFormat)
        assertNull(SmbProtocolSpec.validateProtocolFields(RemoteSourceForm(params = RemoteSourceParams.Smb())))
        assertNull(OpenListProtocolSpec.validateProtocolFields(RemoteSourceForm(params = RemoteSourceParams.OpenList())))
    }

    @Test
    fun allProtocols_coverEveryRemoteSourceTypeWithValidDefaults() {
        assertEquals(RemoteSourceType.entries.toSet(), RemoteProtocolSpec.all.map { it.type }.toSet())
        RemoteSourceType.entries.forEach { type ->
            val spec = RemoteProtocolSpec.forType(type)
            assertEquals(type, spec.type)
            assertTrue("Missing schemes for $type", spec.supportedSchemes.isNotEmpty())
            assertTrue("Invalid default port for $type", spec.defaultPort(false) in 1..65535)
            assertTrue("Invalid TLS port for $type", spec.defaultPort(true) in 1..65535)
        }
    }
}
