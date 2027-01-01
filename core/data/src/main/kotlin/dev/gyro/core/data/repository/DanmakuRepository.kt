package dev.gyro.core.data.repository

import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.DanmakuEpisodeCandidate
import dev.gyro.core.model.DanmakuResult

/**
 * Danmaku loading, binding persistence and search repository: aggregates local `.xml` danmaku and Dandanplay online danmaku.
 *
 * All public suspend methods are main-safe and fail-open (network or parse errors surface via [DanmakuResult.errorMessage]).
 */
interface DanmakuRepository {

        /**
     * Loads danmaku for the current media:
     * 1. If a persisted binding exists (manually chosen episode or local `.xml`), load by binding first;
     * 2. Otherwise look for a same-named `.xml` in the same directory;
     * 3. Finally search Dandanplay by cleaned file title and episode number.
     */
    suspend fun loadForMedia(
        mediaUri: String,
        mediaTitle: String?,
        config: DanmakuConfig = DanmakuConfig(),
    ): DanmakuResult

    /** Searches Dandanplay by manual keyword and loads the top result (also returning all candidates so the user can correct it). */
    suspend fun searchAndLoad(
        mediaUri: String,
        query: String,
        episode: Int? = null,
        config: DanmakuConfig = DanmakuConfig(),
    ): DanmakuResult

    /** Loads danmaku text for a manually chosen candidate episode and persists it as the current media's override binding. */
    suspend fun loadFromCandidate(
        mediaUri: String,
        candidate: DanmakuEpisodeCandidate,
        allCandidates: List<DanmakuEpisodeCandidate>,
        config: DanmakuConfig = DanmakuConfig(),
    ): DanmakuResult

    /** Parses danmaku from a local `.xml` URI (`content://` or `file://`); persists a binding when [mediaUri] is provided. */
    suspend fun loadFromXmlUri(
        xmlUri: String,
        mediaUri: String? = null,
    ): DanmakuResult

    /** Persists the danmaku time offset (ms) for the current media. */
    suspend fun saveTimeOffset(mediaUri: String, offsetMs: Long)

    /** Clears the manual danmaku binding for the current media (keeping or resetting auto-matching). */
    suspend fun clearBinding(mediaUri: String)
}
