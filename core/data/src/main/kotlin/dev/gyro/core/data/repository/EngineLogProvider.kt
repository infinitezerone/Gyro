package dev.gyro.core.data.repository

/**
 * Exposes engine diagnostic logs and runtime probe metadata to `:core:data` / UI layers
 * without crossing `:core:engine` or `:core:engine-api` module boundaries.
 */
interface EngineLogProvider {
    fun getDiagnosticLogs(): String = ""
    fun clearDiagnosticLogs() {}
    fun setVerboseLogging(enabled: Boolean) {}
    fun getGpuRendererName(): String = ""
    fun getLastMediaSummary(): String = ""
}

object DefaultEngineLogProvider : EngineLogProvider
