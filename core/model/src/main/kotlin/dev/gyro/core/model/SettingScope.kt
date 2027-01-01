package dev.gyro.core.model

/**
 * Lifetime scope of an in-player setting control.
 *
 * - [FILE]: belongs to the current media file and resets on every file transition.
 * - [SESSION]: preserved across episode switches within the same player session; restored to its
 *   effective baseline when the session ends (`stop` / `release`).
 * - [GLOBAL]: persisted in [UserSettings] and applied across sessions.
 */
enum class SettingScope {
    FILE,
    SESSION,
    GLOBAL,
}
