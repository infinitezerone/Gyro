package dev.gyro.feature.player

import dev.gyro.engine.model.PlaybackState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiSubtitlePlaybackGateTest {

    @Test
    fun firstFile_waitsForReadyAndTracksBeforeActivating() {
        val gate = AiSubtitlePlaybackGate()

        assertFalse(gate.onUpdate("http://example/a.mp4", PlaybackState.BUFFERING, hasTracks = false))
        assertFalse(gate.onUpdate("http://example/a.mp4", PlaybackState.READY, hasTracks = false))
        assertTrue(gate.onUpdate("http://example/a.mp4", PlaybackState.READY, hasTracks = true))
        assertTrue(gate.onUpdate("http://example/a.mp4", PlaybackState.BUFFERING, hasTracks = true))
    }

    @Test
    fun switchFile_dropsFirstStaleTickThenRecoversForSlowOrConflatedFastLoad() {
        val gate = AiSubtitlePlaybackGate()
        assertFalse(gate.onUpdate("http://example/a.mp4", PlaybackState.BUFFERING, hasTracks = false))
        assertTrue(gate.onUpdate("http://example/a.mp4", PlaybackState.READY, hasTracks = true))

        // URI flips while previous file's READY snapshot is still emitted: drop that single tick.
        assertFalse(gate.onUpdate("http://example/b.mp4", PlaybackState.READY, hasTracks = true))
        // Slow load path: waits for BUFFERING -> READY(hasTracks).
        assertFalse(gate.onUpdate("http://example/b.mp4", PlaybackState.BUFFERING, hasTracks = false))
        assertFalse(gate.onUpdate("http://example/b.mp4", PlaybackState.READY, hasTracks = false))
        assertTrue(gate.onUpdate("http://example/b.mp4", PlaybackState.READY, hasTracks = true))

        // Fast localhost switch where BUFFERING is conflated straight into READY: must not stall.
        assertFalse(gate.onUpdate("http://example/c.mp4", PlaybackState.READY, hasTracks = true))
        assertTrue(gate.onUpdate("http://example/c.mp4", PlaybackState.READY, hasTracks = true))
    }

    @Test
    fun terminalStates_resetActiveGate() {
        val gate = AiSubtitlePlaybackGate()
        assertFalse(gate.onUpdate("http://example/a.mp4", PlaybackState.BUFFERING, hasTracks = false))
        assertTrue(gate.onUpdate("http://example/a.mp4", PlaybackState.READY, hasTracks = true))

        assertFalse(gate.onUpdate("http://example/a.mp4", PlaybackState.ENDED, hasTracks = true))
        assertFalse(gate.onUpdate("http://example/a.mp4", PlaybackState.IDLE, hasTracks = false))
        assertFalse(gate.onUpdate("http://example/a.mp4", PlaybackState.ERROR, hasTracks = false))
        assertFalse(gate.onUpdate(null, PlaybackState.READY, hasTracks = true))
    }
}
