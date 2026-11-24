package dev.gyro.engine

import dev.gyro.core.model.UserSettings

/**
 * Common lifecycle contract for internal domain controllers managed by [GyroPlayerEngine].
 */
interface EngineSubsystem {
    fun registerObservers() {}
    fun onEvent(event: MpvEvent) {}
    fun reset() {}
    fun onEngineInitialized(settings: UserSettings, userOptions: Map<String, String>) {}
    fun onConfigChanged(
        previousSettings: UserSettings,
        newSettings: UserSettings,
        previousUserOptions: Map<String, String>,
        newUserOptions: Map<String, String>
    ) {}
}
