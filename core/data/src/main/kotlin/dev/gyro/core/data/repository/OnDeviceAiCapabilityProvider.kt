package dev.gyro.core.data.repository

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.model.OnDeviceAiCapability
import dev.gyro.core.model.OnDeviceAiCapabilityEvaluator
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Detects whether the device can run on-device AI subtitle models, grading capability from the official `MEDIA_PERFORMANCE_CLASS`
 * and actual hardware signals (ARM64, RAM, CPU `dotprod` support, free storage).
 */
interface OnDeviceAiCapabilityProvider {
    fun probe(): OnDeviceAiCapability
}

@Singleton
class DefaultOnDeviceAiCapabilityProvider @Inject constructor(
    @ApplicationContext private val context: Context,
) : OnDeviceAiCapabilityProvider {

    override fun probe(): OnDeviceAiCapability {
        val isArm64 = Build.SUPPORTED_ABIS.any { it.equals("arm64-v8a", ignoreCase = true) }
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        val hasMemoryInfo = runCatching {
            activityManager?.getMemoryInfo(memoryInfo)
            activityManager != null
        }.getOrDefault(false)

        val totalRamMb = if (hasMemoryInfo) memoryInfo.totalMem / BYTES_PER_MB else 0L
        val availableRamMb = if (hasMemoryInfo) memoryInfo.availMem / BYTES_PER_MB else 0L
        val isLowRamDevice = runCatching { activityManager?.isLowRamDevice == true }.getOrDefault(false)

        val mediaPerformanceClass = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.VERSION.MEDIA_PERFORMANCE_CLASS
        } else {
            0
        }
        val hasDotProd = readCpuHasDotProd()
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val availableStorageMb = runCatching {
            StatFs(context.filesDir.absolutePath).availableBytes / BYTES_PER_MB
        }.getOrDefault(-1L)

        val tier = OnDeviceAiCapabilityEvaluator.classifyTier(
            isArm64 = isArm64,
            totalRamMb = totalRamMb,
            isLowRamDevice = isLowRamDevice,
            mediaPerformanceClass = mediaPerformanceClass,
            hasDotProd = hasDotProd,
        )

        return OnDeviceAiCapability(
            isArm64 = isArm64,
            totalRamMb = totalRamMb,
            availableRamMb = availableRamMb,
            isLowRamDevice = isLowRamDevice,
            availableStorageMb = availableStorageMb,
            mediaPerformanceClass = mediaPerformanceClass,
            hasDotProd = hasDotProd,
            cpuCores = cpuCores,
            tier = tier,
        )
    }

    private fun readCpuHasDotProd(): Boolean = runCatching {
        val cpuInfo = File("/proc/cpuinfo")
        if (!cpuInfo.isFile) return@runCatching false
        cpuInfo.useLines { lines ->
            lines.any { line ->
                line.startsWith("Features", ignoreCase = true) &&
                    line.split(':', ' ', '\t').any { token ->
                        token.equals("asimddp", ignoreCase = true)
                    }
            }
        }
    }.getOrDefault(false)

    private companion object {
        const val BYTES_PER_MB = 1024L * 1024L
    }
}
