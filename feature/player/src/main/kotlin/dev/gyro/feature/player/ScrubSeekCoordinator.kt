package dev.gyro.feature.player

import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Throttles and deduplicates high-frequency scrub/filmstrip seek gestures before forwarding them
 * to the playback session:
 * - Fast flings wait for a trailing debounce window so in-flight network seeks are not aborted.
 * - Steady dragging caps dispatch rate to [SCRUB_SEEK_INTERVAL_MS].
 * - Same-frame jitter within [SEEK_SAME_FRAME_TOLERANCE_MS] on the same URI is suppressed.
 */
internal class ScrubSeekCoordinator(
    private val scope: CoroutineScope,
    private val activeUriProvider: () -> Uri?,
    private val issueSeek: (Long) -> Unit,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private var pendingJob: Job? = null
    private var lastSeekTimestampMs = 0L
    private var lastEventPosMs = 0L
    private var lastEventUptimeMs = 0L
    private var lastIssuedSeek: Pair<Uri?, Long>? = null

    fun onPreciseSeek(positionMs: Long, isScrubbing: Boolean) {
        val now = nowMs()
        if (!isScrubbing) {
            pendingJob?.cancel()
            lastSeekTimestampMs = now
            lastEventUptimeMs = 0L
            lastEventPosMs = positionMs
            issueIfNotDuplicate(positionMs)
            return
        }

        val timeDelta = (now - lastEventUptimeMs).coerceAtLeast(1L)
        val posDelta = abs(positionMs - lastEventPosMs)
        val isFirstEvent = (now - lastEventUptimeMs) > FIRST_EVENT_GAP_MS || lastEventUptimeMs == 0L
        val velocity = if (isFirstEvent) 0.0 else (posDelta.toDouble() / timeDelta.toDouble())

        lastEventUptimeMs = now
        lastEventPosMs = positionMs

        if (velocity > FAST_SCROLL_VELOCITY_THRESHOLD) {
            scheduleTrailingSeek(delayMs = SCRUB_FLING_DEBOUNCE_MS, positionMs = positionMs)
            return
        }

        val elapsed = now - lastSeekTimestampMs
        if (elapsed >= SCRUB_SEEK_INTERVAL_MS || lastSeekTimestampMs == 0L) {
            lastSeekTimestampMs = now
            pendingJob?.cancel()
            issueIfNotDuplicate(positionMs)
        } else {
            scheduleTrailingSeek(delayMs = SCRUB_SEEK_INTERVAL_MS - elapsed, positionMs = positionMs)
        }
    }

    fun reset() {
        pendingJob?.cancel()
        pendingJob = null
        lastSeekTimestampMs = 0L
        lastEventPosMs = 0L
        lastEventUptimeMs = 0L
        lastIssuedSeek = null
    }

    private fun scheduleTrailingSeek(delayMs: Long, positionMs: Long) {
        pendingJob?.cancel()
        pendingJob = scope.launch {
            delay(delayMs)
            lastSeekTimestampMs = nowMs()
            issueIfNotDuplicate(positionMs)
        }
    }

    private fun issueIfNotDuplicate(positionMs: Long) {
        val activeUri = activeUriProvider()
        val last = lastIssuedSeek
        if (last != null &&
            last.first == activeUri &&
            abs(last.second - positionMs) <= SEEK_SAME_FRAME_TOLERANCE_MS
        ) {
            return
        }
        lastIssuedSeek = activeUri to positionMs
        issueSeek(positionMs)
    }

    private companion object {
        const val FAST_SCROLL_VELOCITY_THRESHOLD = 4.0
        const val SCRUB_SEEK_INTERVAL_MS = 150L
        const val SCRUB_FLING_DEBOUNCE_MS = 200L
        const val FIRST_EVENT_GAP_MS = 250L
        const val SEEK_SAME_FRAME_TOLERANCE_MS = 25L
    }
}
