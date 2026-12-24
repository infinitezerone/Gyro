package dev.gyro.engine.trace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvCallTraceTest {

    @Test
    fun sanitizeValue_redactsSensitiveKeys() {
        assertEquals("<redacted>", MpvCallTrace.sanitizeValue("http-header-fields", "Authorization: Bearer x"))
        assertEquals("<redacted>", MpvCallTrace.sanitizeValue("referrer", "https://example.com/?token=x"))
        assertEquals("<redacted>", MpvCallTrace.sanitizeValue("authorization", "abc"))
    }

    @Test
    fun sanitizeValue_stripsUrlCredentialsAndQuery() {
        val url = "https://user:pass@example.com:8443/live/stream.m3u8?token=abc#frag"
        assertEquals("https://example.com:8443/live/stream.m3u8", MpvCallTrace.sanitizeValue("url", url))
    }

    @Test
    fun sanitizeValue_keepsPlainValuesAndCapsLength() {
        assertEquals("yes", MpvCallTrace.sanitizeValue("sub-use-margins", "yes"))
        val long = "a".repeat(300)
        val capped = MpvCallTrace.sanitizeValue(null, long)
        assertEquals(161, capped.length)
        assertTrue(capped.endsWith("…"))
    }

    @Test
    fun sanitizeArg_redactsHeaderAssignments() {
        assertEquals(
            "http-header-fields=<redacted>",
            MpvCallTrace.sanitizeArg("http-header-fields=Authorization: Bearer secret"),
        )
        assertEquals(
            "Authorization:<redacted>",
            MpvCallTrace.sanitizeArg("Authorization: Bearer secret"),
        )
    }

    @Test
    fun sanitizeArg_keepsControlArgumentsButStripesUrls() {
        assertEquals("loadfile", MpvCallTrace.sanitizeArg("loadfile"))
        assertEquals("start=+42.000", MpvCallTrace.sanitizeArg("start=+42.000"))
        assertEquals(
            "http://192.168.1.5:8096/movie.mkv",
            MpvCallTrace.sanitizeArg("http://user:pw@192.168.1.5:8096/movie.mkv?x=1"),
        )
    }

    @Test
    fun shouldEmitWrite_suppressesFastWritesUnlessVerboseEnabled() {
        val prevVerbose = MpvCallTrace.verboseWrites
        val prevSlow = MpvCallTrace.slowWriteMs
        try {
            MpvCallTrace.verboseWrites = false
            MpvCallTrace.slowWriteMs = 50L
            assertFalse(MpvCallTrace.shouldEmitWrite(0L))
            assertFalse(MpvCallTrace.shouldEmitWrite(49L))
            assertTrue(MpvCallTrace.shouldEmitWrite(50L))

            MpvCallTrace.verboseWrites = true
            assertTrue(MpvCallTrace.shouldEmitWrite(0L))
        } finally {
            MpvCallTrace.verboseWrites = prevVerbose
            MpvCallTrace.slowWriteMs = prevSlow
        }
    }
}
