package dev.gyro.feature.player

import dev.gyro.core.data.repository.SkipProfileRepository
import dev.gyro.core.model.SkipProfile

/** Test calibration repository: returns nothing by default; tests can pre-seed a key-to-profile mapping. */
internal class FakeSkipProfileRepository(
    private val profiles: Map<String, SkipProfile> = emptyMap(),
) : SkipProfileRepository {

    val saved = mutableListOf<SkipProfile>()
    val deleted = mutableListOf<String>()

    override suspend fun resolve(scopeKey: String?): SkipProfile? =
        scopeKey?.let { profiles[it] }

    override suspend fun get(scopeKey: String): SkipProfile? = profiles[scopeKey]

    override suspend fun save(profile: SkipProfile) {
        saved += profile
    }

    override suspend fun delete(scopeKey: String) {
        deleted += scopeKey
    }
}
