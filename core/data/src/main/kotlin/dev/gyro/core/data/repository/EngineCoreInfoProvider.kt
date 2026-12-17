package dev.gyro.core.data.repository

import dev.gyro.core.model.AudioPassthroughStatus
import dev.gyro.core.model.EngineCoreInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map

/**
 * Exposes build-time and runtime core version/backend metadata to UI layers
 * without leaking `:core:engine` or `:core:engine-api` across module boundaries.
 */
interface EngineCoreInfoProvider {
    val engineCoreInfo: StateFlow<EngineCoreInfo>
    val appVersionName: String

    fun observeAudioPassthroughStatus(enabled: Flow<Boolean>): Flow<AudioPassthroughStatus> =
        enabled.map { AudioPassthroughStatus(enabled = it) }
}

object DefaultEngineCoreInfoProvider : EngineCoreInfoProvider {
    override val engineCoreInfo: StateFlow<EngineCoreInfo> = MutableStateFlow(EngineCoreInfo())
    override val appVersionName: String = ""
}
