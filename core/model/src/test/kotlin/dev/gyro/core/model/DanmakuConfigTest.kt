package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuConfigTest {

    @Test
    fun defaultConfigHasNoImplicitOnlineEndpoint() {
        val config = DanmakuConfig()

        assertEquals("", config.configuredEndpoint)
        assertFalse(config.isConfigured)
        assertFalse(config.hasCredentials)
    }

    @Test
    fun configuredEndpointTrimsAndDropsTrailingSlash() {
        val config = DanmakuConfig(endpoint = " https://dav.example.com/danmaku/ ")

        assertTrue(config.isConfigured)
        assertEquals("https://dav.example.com/danmaku", config.configuredEndpoint)
    }
}
