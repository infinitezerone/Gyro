package dev.gyro.core.testing.time

import dev.gyro.core.common.time.GyroClock
import java.util.concurrent.atomic.AtomicLong

/** Controllable test clock: lets unit tests advance epoch and monotonic time deterministically without `Thread.sleep`. */
class FakeGyroClock(
    initialEpochMs: Long = 1_700_000_000_000L,
    initialUptimeMs: Long = 10_000L,
) : GyroClock {
    private val epochMs = AtomicLong(initialEpochMs)
    private val uptimeMsValue = AtomicLong(initialUptimeMs)

    override fun nowEpochMs(): Long = epochMs.get()
    override fun uptimeMs(): Long = uptimeMsValue.get()

    fun setEpochMs(value: Long) {
        epochMs.set(value)
    }

    fun setUptimeMs(value: Long) {
        uptimeMsValue.set(value)
    }

    fun advanceBy(deltaMs: Long) {
        epochMs.addAndGet(deltaMs)
        uptimeMsValue.addAndGet(deltaMs)
    }
}
