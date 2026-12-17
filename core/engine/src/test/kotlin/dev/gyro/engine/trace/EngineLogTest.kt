package dev.gyro.engine.trace

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineLogTest {

    @Test
    fun recordsBoundedRingBufferAndClears() {
        EngineLog.clear()
        for (i in 1..510) {
            EngineLog.i("Tag", "entry-$i")
        }
        val snapshot = EngineLog.snapshot()
        assertFalse(snapshot.contains("entry-1\n"))
        assertTrue(snapshot.contains("I/Tag: entry-11"))
        assertTrue(snapshot.contains("I/Tag: entry-510"))

        EngineLog.clear()
        assertTrue(EngineLog.snapshot().isEmpty())
    }
}
