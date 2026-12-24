package dev.gyro.feature.player.surface

import org.junit.Assert.assertEquals
import org.junit.Test

class ContentFrameRateControllerTest {

    @Test
    fun `apply votes normalized broadcast fps once gate is open`() {
        var gateOpen = false
        val votes = mutableListOf<Float>()
        val controller = ContentFrameRateController(
            currentSurface = { null },
            gateOpen = { gateOpen },
            voteSink = { votes += it },
        )

        controller.apply(23.976f)
        assertEquals(emptyList<Float>(), votes)

        gateOpen = true
        controller.onGateOpen()
        assertEquals(listOf(23.976f), votes)

        controller.apply(30f)
        assertEquals(listOf(23.976f, 29.97f), votes)
    }

    @Test
    fun `yield to ui animation clears vote to zero and restores content fps`() {
        val votes = mutableListOf<Float>()
        val controller = ContentFrameRateController(
            currentSurface = { null },
            gateOpen = { true },
            voteSink = { votes += it },
        )

        controller.apply(23.976f)
        controller.setYieldToUiAnimation(true)
        controller.setYieldToUiAnimation(false)

        assertEquals(listOf(23.976f, 0f, 23.976f), votes)
    }

    @Test
    fun `apply while yielding defers new vote until yield ends`() {
        val votes = mutableListOf<Float>()
        val controller = ContentFrameRateController(
            currentSurface = { null },
            gateOpen = { true },
            voteSink = { votes += it },
        )

        controller.apply(23.976f)
        controller.setYieldToUiAnimation(true)
        controller.apply(59.94f)
        assertEquals(listOf(23.976f, 0f), votes)

        controller.setYieldToUiAnimation(false)
        assertEquals(listOf(23.976f, 0f, 59.94f), votes)
    }

    @Test
    fun `yielding before gate opens holds off voting until yield ends`() {
        var gateOpen = false
        val votes = mutableListOf<Float>()
        val controller = ContentFrameRateController(
            currentSurface = { null },
            gateOpen = { gateOpen },
            voteSink = { votes += it },
        )

        controller.apply(23.976f)
        controller.setYieldToUiAnimation(true)
        assertEquals(emptyList<Float>(), votes)

        gateOpen = true
        controller.onGateOpen()
        assertEquals(emptyList<Float>(), votes)

        controller.setYieldToUiAnimation(false)
        assertEquals(listOf(23.976f), votes)
    }

    @Test
    fun `repeated yield toggles are idempotent`() {
        val votes = mutableListOf<Float>()
        val controller = ContentFrameRateController(
            currentSurface = { null },
            gateOpen = { true },
            voteSink = { votes += it },
        )

        controller.apply(30f)
        controller.setYieldToUiAnimation(false)
        controller.setYieldToUiAnimation(true)
        controller.setYieldToUiAnimation(true)
        controller.setYieldToUiAnimation(false)
        controller.setYieldToUiAnimation(false)

        assertEquals(listOf(29.97f, 0f, 29.97f), votes)
    }

    @Test
    fun `unsupported 75fps VFR average rounds up to lowest supported display rate`() {
        val votes = mutableListOf<Float>()
        val controller = ContentFrameRateController(
            currentSurface = { null },
            gateOpen = { true },
            supportedDisplayRates = { listOf(60f, 90f, 120f, 144f, 165f) },
            voteSink = { votes += it },
        )

        controller.apply(75.07f)
        controller.apply(23.976f)
        controller.apply(30f)

        assertEquals(listOf(90f, 23.976f, 29.97f), votes)
    }

    @Test
    fun `empty supported display rates keeps normalized fps`() {
        assertEquals(75f, resolveDisplayAlignedFrameRate(75f, emptyList()), 0.001f)
    }

    @Test
    fun `resolveEffectiveContentFps clears vote to zero when paused or stopped`() {
        assertEquals(23.976f, resolveEffectiveContentFps(23.976f, isPlaying = true), 0.001f)
        assertEquals(0f, resolveEffectiveContentFps(23.976f, isPlaying = false), 0.001f)
    }
}
