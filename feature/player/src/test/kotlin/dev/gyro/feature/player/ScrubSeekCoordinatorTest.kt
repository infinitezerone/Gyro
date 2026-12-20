package dev.gyro.feature.player

import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScrubSeekCoordinatorTest {

    private fun mockUri(value: String): Uri = mockk {
        every { this@mockk.toString() } returns value
    }

    @Test
    fun `suppresses duplicate jitter within same frame tolerance unless URI switches`() =
        runTest(StandardTestDispatcher()) {
            var nowMs = 1_000L
            var currentUri: Uri? = mockUri("file:///ep1.mp4")
            val issued = mutableListOf<Long>()
            val coordinator = ScrubSeekCoordinator(
                scope = backgroundScope,
                activeUriProvider = { currentUri },
                issueSeek = { issued += it },
                nowMs = { nowMs },
            )

            coordinator.onPreciseSeek(10_000L, isScrubbing = true)
            assertEquals(listOf(10_000L), issued)

            // Small jitter <= 25ms on the same URI is suppressed even on release commit.
            nowMs += 200L
            coordinator.onPreciseSeek(10_020L, isScrubbing = false)
            assertEquals(listOf(10_000L), issued)

            // Switching to a new URI clears same-frame suppression.
            currentUri = mockUri("file:///ep2.mp4")
            nowMs += 200L
            coordinator.onPreciseSeek(10_010L, isScrubbing = false)
            assertEquals(listOf(10_000L, 10_010L), issued)
        }

    @Test
    fun `debounces fast fling and throttles steady drag cadence`() =
        runTest(StandardTestDispatcher()) {
            var nowMs = 1_000L
            val uri = mockUri("file:///movie.mkv")
            val issued = mutableListOf<Long>()
            val coordinator = ScrubSeekCoordinator(
                scope = backgroundScope,
                activeUriProvider = { uri },
                issueSeek = { issued += it },
                nowMs = { nowMs },
            )

            // First touch issues immediately.
            coordinator.onPreciseSeek(1_000L, isScrubbing = true)
            assertEquals(listOf(1_000L), issued)

            // Fast fling (delta 20_000ms over 10ms -> velocity 2000 > 4.0) defers by 200ms.
            nowMs += 10L
            coordinator.onPreciseSeek(21_000L, isScrubbing = true)
            assertEquals(listOf(1_000L), issued)

            advanceTimeBy(199L)
            runCurrent()
            assertEquals(listOf(1_000L), issued)

            nowMs += 200L
            advanceTimeBy(1L)
            runCurrent()
            assertEquals(listOf(1_000L, 21_000L), issued)
        }
}
