package dev.gyro.core.data.repository

import dev.gyro.core.model.EngineCoreInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Exposes build-time and runtime core version/backend metadata to UI layers
 * without leaking `:core:engine` or `:core:engine-api` across module boundaries.
 */
interface EngineCoreInfoProvider {
    val engineCoreInfo: StateFlow<EngineCoreInfo>
    val appVersionName: String
}

object DefaultEngineCoreInfoProvider : EngineCoreInfoProvider {
    override val engineCoreInfo: StateFlow<EngineCoreInfo> = MutableStateFlow(EngineCoreInfo())
    override val appVersionName: String = ""
}
