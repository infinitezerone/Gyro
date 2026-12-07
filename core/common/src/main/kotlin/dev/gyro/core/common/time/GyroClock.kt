package dev.gyro.core.common.time

import android.os.SystemClock
import javax.inject.Inject

/**
 * 统一时间源抽象，解耦 `System.currentTimeMillis()` 与 `SystemClock.uptimeMillis()`，
 * 使缓存 TTL、片库过期判断、网络中继空闲回收与 HUD 状态机支持确定性测试。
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
