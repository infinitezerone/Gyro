package dev.gyro.feature.player.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerSystemEffectsTest {

    @Test
    fun `selectHighRefreshMode picks 120Hz at current resolution on multi-mode display table`() {
        val candidates = listOf(
            DisplayModeCandidate(modeId = 1, width = 1272, height = 2772, refreshRate = 120.00001f),
            DisplayModeCandidate(modeId = 2, width = 1272, height = 2772, refreshRate = 60.000004f),
            DisplayModeCandidate(modeId = 3, width = 1272, height = 2772, refreshRate = 90.0f),
            DisplayModeCandidate(modeId = 4, width = 1272, height = 2772, refreshRate = 144.00002f),
            DisplayModeCandidate(modeId = 5, width = 1272, height = 2772, refreshRate = 165.0f),
            DisplayModeCandidate(modeId = 6, width = 1080, height = 2354, refreshRate = 120.00001f),
        )

        val selected = selectHighRefreshMode(
            currentWidth = 1272,
            currentHeight = 2772,
            candidates = candidates,
        )

        assertEquals(1, selected?.modeId)
        assertEquals(120.00001f, selected?.refreshRate)
    }

    @Test
    fun `selectHighRefreshMode picks 90Hz when 90Hz is highest within cap`() {
        val candidates = listOf(
            DisplayModeCandidate(modeId = 1, width = 1080, height = 2400, refreshRate = 60f),
            DisplayModeCandidate(modeId = 2, width = 1080, height = 2400, refreshRate = 90f),
        )

        val selected = selectHighRefreshMode(
            currentWidth = 1080,
            currentHeight = 2400,
            candidates = candidates,
        )

        assertEquals(2, selected?.modeId)
    }

    @Test
    fun `selectHighRefreshMode returns null on 60Hz-only panel`() {
        val candidates = listOf(
            DisplayModeCandidate(modeId = 1, width = 1080, height = 2400, refreshRate = 60f),
            DisplayModeCandidate(modeId = 2, width = 720, height = 1600, refreshRate = 120f),
        )

        val selected = selectHighRefreshMode(
            currentWidth = 1080,
            currentHeight = 2400,
            candidates = candidates,
        )

        assertNull(selected)
    }

    @Test
    fun `selectHighRefreshMode falls back to 144Hz when no high mode is at or below 120Hz`() {
        val candidates = listOf(
            DisplayModeCandidate(modeId = 1, width = 1272, height = 2772, refreshRate = 60f),
            DisplayModeCandidate(modeId = 2, width = 1272, height = 2772, refreshRate = 144f),
            DisplayModeCandidate(modeId = 3, width = 1272, height = 2772, refreshRate = 165f),
        )

        val selected = selectHighRefreshMode(
            currentWidth = 1272,
            currentHeight = 2772,
            candidates = candidates,
        )

        assertEquals(2, selected?.modeId)
    }
}
