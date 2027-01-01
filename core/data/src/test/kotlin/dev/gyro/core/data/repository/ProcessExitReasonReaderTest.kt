package dev.gyro.core.data.repository

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessExitReasonReaderTest {

    @Test
    fun formatExitReasonSummary_includesMetadataAndRedactsSecrets() {
        val summary = ProcessExitReasonReader.formatExitReasonSummary(
            reasonLabel = "NATIVE CRASH",
            timestampMs = 1_700_000_000_000L,
            description = "SIGSEGV opening /storage/emulated/0/Movies/private.mkv",
            pssKb = 256L * 1024L,
            rssKb = 384L * 1024L,
            status = 11,
            traceSnippet = "backtrace url=https://user:pw@192.168.1.10/video.mp4?token=secret",
        )

        assertTrue(summary.contains("=== System Exit Record ==="))
        assertTrue(summary.contains("Reason: NATIVE CRASH (status=11)"))
        assertTrue(summary.contains("Memory: PSS=256 MB, RSS=384 MB"))
        assertFalse(summary.contains("private.mkv"))
        assertFalse(summary.contains("pw"))
        assertFalse(summary.contains("192.168.1.10"))
        assertFalse(summary.contains("secret"))
    }
}
