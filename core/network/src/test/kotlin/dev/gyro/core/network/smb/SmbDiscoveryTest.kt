package dev.gyro.core.network.smb

import dev.gyro.core.model.DiscoveredSmbHost
import org.junit.Assert.assertEquals
import org.junit.Test

class SmbDiscoveryTest {

    @Test
    fun `deduplicateHosts collapses duplicate host-port pairs and sorts by name`() {
        val hosts = listOf(
            DiscoveredSmbHost(name = "Synology-NAS", host = "192.168.1.20", port = 445),
            DiscoveredSmbHost(name = "fnOS", host = "192.168.1.10", port = 445),
            DiscoveredSmbHost(name = "Synology-Alias", host = "192.168.1.20", port = 445),
            DiscoveredSmbHost(name = "MacBook", host = "192.168.1.20", port = 1445),
        )

        val result = SmbDiscovery.deduplicateHosts(hosts)
        assertEquals(3, result.size)
        assertEquals(listOf("fnOS", "MacBook", "Synology-NAS"), result.map { it.name })
    }
}
