package dev.gyro.core.common.time

import android.os.SystemClock
import javax.inject.Inject

/**
 * Unified time source abstraction decoupling `System.currentTimeMillis()` from `SystemClock.uptimeMillis()`,
 * so cache TTLs, library expiry checks, network relay idle reaping and HUD state machines can be tested deterministically.
 */
interface GyroClock {
    fun nowEpochMs(): Long
    fun uptimeMs(): Long

    companion object {
        val System: GyroClock = SystemGyroClock()
    }
}

class SystemGyroClock @Inject constructor() : GyroClock {
    override fun nowEpochMs(): Long = java.lang.System.currentTimeMillis()
    override fun uptimeMs(): Long = SystemClock.uptimeMillis()
}
