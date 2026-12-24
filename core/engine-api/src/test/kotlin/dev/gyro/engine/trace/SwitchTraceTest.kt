package dev.gyro.engine.trace

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwitchTraceTest {

    @After
    fun tearDown() {
        SwitchTrace.resetForTest()
    }

    @Test
    fun summary_containsOrderedMilestonesAndTotal() {
        SwitchTrace.start("LOAD_URI", "uri=test")
        SwitchTrace.log("RESOLVE_PATH_DONE")
        SwitchTrace.end("SHUTTER_REVEALED")

        val summary = SwitchTrace.snapshotSummary()
        assertTrue(summary.startsWith("SUMMARY total="))
        val loadIdx = summary.indexOf("LOAD_URI@0")
        val resolveIdx = summary.indexOf("RESOLVE_PATH_DONE@")
        val revealIdx = summary.indexOf("SHUTTER_REVEALED@")
        assertTrue(loadIdx >= 0)
        assertTrue(resolveIdx > loadIdx)
        assertTrue(revealIdx > resolveIdx)
    }

    @Test
    fun summary_resetsOnNewStartAndCapsEntries() {
        SwitchTrace.start("FIRST_LOAD")
        repeat(80) { i ->
            SwitchTrace.log("STAGE_$i")
        }
        val capped = SwitchTrace.snapshotSummary()
        assertTrue(capped.contains("(+17 dropped)"))

        SwitchTrace.start("SECOND_LOAD")
        val fresh = SwitchTrace.snapshotSummary()
        assertTrue(fresh.contains("SECOND_LOAD@0"))
        assertFalse(fresh.contains("FIRST_LOAD"))
        assertFalse(fresh.contains("dropped"))
    }
}
