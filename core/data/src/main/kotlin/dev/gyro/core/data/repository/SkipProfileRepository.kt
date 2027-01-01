package dev.gyro.core.data.repository

import dev.gyro.core.model.SkipProfile

/**
 * Storage for skip-intro/outro markers.
 *
 * Only reads and writes by scope and never interprets the timeline -- deciding which range applies belongs
 * to `SkipTimeline`, keeping this layer pure and testable.
 */
interface SkipProfileRepository {

    /** Marker for the folder containing the current media; returns null when absent so the caller can fall back to the global default or chapter suggestions. */
    suspend fun resolve(scopeKey: String?): SkipProfile?

    suspend fun get(scopeKey: String): SkipProfile?

    suspend fun save(profile: SkipProfile)

    suspend fun delete(scopeKey: String)
}
