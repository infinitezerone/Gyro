package dev.gyro.core.data.repository

import dev.gyro.core.database.dao.SkipProfileDao
import dev.gyro.core.database.entity.SkipProfileEntity
import dev.gyro.core.model.SkipProfile
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipSource
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultSkipProfileRepository @Inject constructor(
    private val dao: SkipProfileDao,
) : SkipProfileRepository {

    override suspend fun resolve(scopeKey: String?): SkipProfile? {
        if (scopeKey.isNullOrBlank()) return null
        return dao.get(scopeKey)?.toModel()
    }

    override suspend fun get(scopeKey: String): SkipProfile? = dao.get(scopeKey)?.toModel()

    override suspend fun save(profile: SkipProfile) {
        dao.upsert(profile.toEntity())
    }

    override suspend fun delete(scopeKey: String) {
        dao.delete(scopeKey)
    }

    private fun SkipProfileEntity.toModel(): SkipProfile {
        return SkipProfile(
            scopeKey = scopeKey,
            intro = rangeOrNull(introStartMs, introEndMs),
            outro = rangeOrNull(outroStartMs, outroEndMs),
            source = SkipSource.entries.firstOrNull { it.name == source } ?: SkipSource.MANUAL,
            updatedAtEpochMs = updatedAt,
        )
    }

    private fun SkipProfile.toEntity(): SkipProfileEntity = SkipProfileEntity(
        scopeKey = scopeKey,
        introStartMs = intro?.takeIf { it.isValid }?.startMs,
        introEndMs = intro?.takeIf { it.isValid }?.endMs,
        outroStartMs = outro?.takeIf { it.isValid }?.startMs,
        outroEndMs = outro?.takeIf { it.isValid }?.endMs,
        source = source.name,
        updatedAt = updatedAtEpochMs,
    )

    /** A missing or invalid endpoint is treated as 'not set' so half a range never leaks into the timeline. */
    private fun rangeOrNull(startMs: Long?, endMs: Long?): SkipRange? {
        if (startMs == null || endMs == null) return null
        return SkipRange.of(startMs, endMs)
    }
}
