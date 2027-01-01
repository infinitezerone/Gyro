package dev.gyro.feature.player.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerBufferingIndicatorHostTest {

    @Test
    fun isNetworkMediaScheme_distinguishesLocalAndRemote() {
        assertFalse(isNetworkMediaScheme(null))
        assertFalse(isNetworkMediaScheme("file"))
        assertFalse(isNetworkMediaScheme("FILE"))
        assertFalse(isNetworkMediaScheme("content"))
        assertFalse(isNetworkMediaScheme("Content"))
        assertTrue(isNetworkMediaScheme("http"))
        assertTrue(isNetworkMediaScheme("https"))
        assertTrue(isNetworkMediaScheme("smb"))
        assertTrue(isNetworkMediaScheme("webdav"))
    }

    @Test
    fun localBufferingDelay_matchesOneSecondThreshold() {
        assertEquals(1_000L, LOCAL_BUFFERING_SPINNER_DELAY_MS)
    }
}
