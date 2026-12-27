package dev.gyro.core.model

import kotlinx.serialization.Serializable

/**
 * Scope for the shared search screen:
 * - [LOCAL]: local media library (Home Local tab or inside a folder)
 * - [PLAYLIST]: favorites / playlist entries (Home Playlist tab)
 */
@Serializable
enum class SearchScope {
    LOCAL,
    PLAYLIST,
}
