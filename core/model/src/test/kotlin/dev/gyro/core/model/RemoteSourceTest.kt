package dev.gyro.core.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSourceTest {

    @Test
    fun `isPrivateOrLocalHost identifies lan and loopback hosts vs public domains`() {
        assertTrue(RemoteSource.isPrivateOrLocalHost("192.168.1.10"))
        assertTrue(RemoteSource.isPrivateOrLocalHost("10.0.0.5"))
        assertTrue(RemoteSource.isPrivateOrLocalHost("172.16.4.2"))
        assertTrue(RemoteSource.isPrivateOrLocalHost("Synology.local"))
        assertTrue(RemoteSource.isPrivateOrLocalHost("localhost"))

        assertFalse(RemoteSource.isPrivateOrLocalHost("nas.example.com"))
        assertFalse(RemoteSource.isPrivateOrLocalHost("172.32.0.1"))
        assertFalse(RemoteSource.isPrivateOrLocalHost("8.8.8.8"))
    }
}
