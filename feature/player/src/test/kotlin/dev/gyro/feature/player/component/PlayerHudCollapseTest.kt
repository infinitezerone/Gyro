package dev.gyro.feature.player.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerHudCollapseTest {

    @Test
    fun initialVolumeAndBrightnessStartExpanded() {
        val vol = LevelHudMorphState().onHudUpdate(LevelHudKind.VOLUME, nowMs = 1_000L)
        assertEquals(LevelHudKind.VOLUME, vol.activeKind)
        assertFalse(vol.isCompact)

        val bri = LevelHudMorphState().onHudUpdate(LevelHudKind.BRIGHTNESS, nowMs = 2_000L)
        assertEquals(LevelHudKind.BRIGHTNESS, bri.activeKind)
        assertFalse(bri.isCompact)
    }

    @Test
    fun staysExpandedBeforeFixedCollapseDelay() {
        var state = LevelHudMorphState().onHudUpdate(LevelHudKind.VOLUME, nowMs = 1_000L)
        state = state.onHudUpdate(
            LevelHudKind.VOLUME,
            nowMs = 1_000L + LEVEL_HUD_COLLAPSE_DELAY_MS - 1L
        )
        assertFalse(state.isCompact)
    }

    @Test
    fun collapsesAtFixedDelayRegardlessOfDelta() {
        var state = LevelHudMorphState().onHudUpdate(LevelHudKind.BRIGHTNESS, nowMs = 1_000L)
        state = state.onHudUpdate(
            LevelHudKind.BRIGHTNESS,
            nowMs = 1_000L + LEVEL_HUD_COLLAPSE_DELAY_MS
        )
        assertTrue(state.isCompact)

        state = state.onHudUpdate(LevelHudKind.BRIGHTNESS, nowMs = 2_000L)
        assertTrue(state.isCompact)
    }

    @Test
    fun idlePreservesCompactForExitFadeOutThenNextSessionResetsExpanded() {
        var state = LevelHudMorphState().onHudUpdate(LevelHudKind.VOLUME, nowMs = 1_000L)
        state = state.onHudUpdate(
            LevelHudKind.VOLUME,
            nowMs = 1_000L + LEVEL_HUD_COLLAPSE_DELAY_MS
        )
        assertTrue(state.isCompact)

        val exiting = state.onHudUpdate(LevelHudKind.NONE, nowMs = 2_000L)
        assertEquals(LevelHudKind.NONE, exiting.activeKind)
        assertTrue(exiting.isCompact)

        val nextSession = exiting.onHudUpdate(LevelHudKind.VOLUME, nowMs = 3_000L)
        assertEquals(LevelHudKind.VOLUME, nextSession.activeKind)
        assertFalse(nextSession.isCompact)
    }

    @Test
    fun switchingDirectlyBetweenVolumeAndBrightnessResetsExpanded() {
        var state = LevelHudMorphState().onHudUpdate(LevelHudKind.VOLUME, nowMs = 1_000L)
        state = state.onHudUpdate(
            LevelHudKind.VOLUME,
            nowMs = 1_000L + LEVEL_HUD_COLLAPSE_DELAY_MS
        )
        assertTrue(state.isCompact)

        val switched = state.onHudUpdate(LevelHudKind.BRIGHTNESS, nowMs = 1_500L)
        assertEquals(LevelHudKind.BRIGHTNESS, switched.activeKind)
        assertFalse(switched.isCompact)
    }
}
