package dev.gyro.core.network.smb

import dev.gyro.core.model.DiscoveredSmbHost
import dev.gyro.core.model.RemoteSourceType
import org.junit.Assert.assertEquals
import org.junit.Test

class SmbDiscoveryTest {

    @Test
    fun `deduplicateHosts collapses duplicate type-host-port triples and sorts by name`() {
        val hosts = listOf(
            DiscoveredSmbHost(name = "Synology-NAS", host = "192.168.1.20", port = 445),
            DiscoveredSmbHost(name = "fnOS", host = "192.168.1.10", port = 445),
            DiscoveredSmbHost(name = "Synology-Alias", host = "192.168.1.20", port = 445),
            DiscoveredSmbHost(
                name = "Synology-WebDAV",
                host = "192.168.1.20",
                port = 5005,
                type = RemoteSourceType.WEBDAV,
            ),
            DiscoveredSmbHost(
                name = "MacBook",
                host = "192.168.1.20",
                port = 445,
                type = RemoteSourceType.WEBDAV,
            ),
        )

        val result = SmbDiscovery.deduplicateHosts(hosts)
        assertEquals(4, result.size)
        assertEquals(listOf("fnOS", "MacBook", "Synology-NAS", "Synology-WebDAV"), result.map { it.name })
    }

    @Test
    fun `cleanServiceType cleans leading dots and ensures trailing dot`() {
        assertEquals("_smb._tcp.", SmbDiscovery.cleanServiceType("._smb._tcp"))
        assertEquals("_smb._tcp.", SmbDiscovery.cleanServiceType("._smb._tcp."))
        assertEquals("_smb._tcp.", SmbDiscovery.cleanServiceType("_smb._tcp"))
        assertEquals("_smb._tcp.", SmbDiscovery.cleanServiceType("_smb._tcp."))
        assertEquals("_smb._tcp.", SmbDiscovery.cleanServiceType(""))
        assertEquals("_smb._tcp.", SmbDiscovery.cleanServiceType(null))
    }

    @Test
    fun `parseWsDiscoveryName extracts computer name from scopes or xml tags`() {
        val sampleXmlWithScopes = """
            <soap:Envelope xmlns:soap="http://www.w3.org/2003/05/soap-envelope" xmlns:wsa="http://schemas.xmlsoap.org/ws/2004/08/addressing" xmlns:wsd="http://schemas.xmlsoap.org/ws/2005/04/discovery">
              <soap:Body>
                <wsd:ProbeMatches>
                  <wsd:ProbeMatch>
                    <wsd:Scopes>
                      http://www.microsoft.com/windows/netbios/name/GAMING-PC
                    </wsd:Scopes>
                  </wsd:ProbeMatch>
                </wsd:ProbeMatches>
              </soap:Body>
            </soap:Envelope>
        """.trimIndent()
        assertEquals("GAMING-PC", SmbDiscovery.parseWsDiscoveryName(sampleXmlWithScopes))

        val sampleXmlWithTag = """
            <soap:Envelope xmlns:soap="http://www.w3.org/2003/05/soap-envelope">
              <soap:Body>
                <wsd:ProbeMatches>
                  <wsd:ProbeMatch>
                    <pub:ComputerName>LIVING-ROOM-PC</pub:ComputerName>
                  </wsd:ProbeMatch>
                </wsd:ProbeMatches>
              </soap:Body>
            </soap:Envelope>
        """.trimIndent()
        assertEquals("LIVING-ROOM-PC", SmbDiscovery.parseWsDiscoveryName(sampleXmlWithTag))
    }
}
