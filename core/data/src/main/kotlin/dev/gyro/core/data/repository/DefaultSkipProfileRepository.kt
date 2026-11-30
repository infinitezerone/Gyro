package dev.gyro.core.data.repository

import dev.gyro.core.database.dao.SkipProfileDao
import dev.gyro.core.database.entity.SkipProfileEntity
import dev.gyro.core.model.SkipProfile
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipScopeLevel
import dev.gyro.core.model.SkipSource
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultSkipProfileRepository @Inject constructor(
    private val dao: SkipProfileDao,
) : SkipProfileRepository {

    override suspend fun resolve(fileKey: String, seriesKey: String): SkipProfile? {
        if (fileKey == seriesKey) {
            return dao.get(fileKey)?.toModel()
        }
        val rows = dao.getAll(listOf(fileKey, seriesKey)).associateBy { it.scopeKey }
        // 单集标定优先：只在「同一目录混了不同片头长度」时存在，出现即代表用户显式选择了仅本集。
        return (rows[fileKey] ?: rows[seriesKey])?.toModel()
    }

    override suspend fun get(scopeKey: String): SkipProfile? = dao.get(scopeKey)?.toModel()

    override suspend fun save(profile: SkipProfile) {
        dao.upsert(profile.toEntity())
    }

    override suspend fun delete(scopeKey: String) {
        dao.delete(scopeKey)
    }

    private fun SkipProfileEntity.toModel(): SkipProfile? {
        val level = SkipScopeLevel.entries.firstOrNull { it.name == scopeLevel } ?: return null
        return SkipProfile(
            scopeKey = scopeKey,
            level = level,
            intro = rangeOrNull(introStartMs, introEndMs),
            outro = rangeOrNull(outroStartMs, outroEndMs),
            source = SkipSource.entries.firstOrNull { it.name == source } ?: SkipSource.MANUAL,
            updatedAtEpochMs = updatedAt,
        )
    }

    private fun SkipProfile.toEntity(): SkipProfileEntity = SkipProfileEntity(
        scopeKey = scopeKey,
        scopeLevel = level.name,
        introStartMs = intro?.takeIf { it.isValid }?.startMs,
        introEndMs = intro?.takeIf { it.isValid }?.endMs,
        outroStartMs = outro?.takeIf { it.isValid }?.startMs,
        outroEndMs = outro?.takeIf { it.isValid }?.endMs,
        source = source.name,
        updatedAt = updatedAtEpochMs,
    )

    /** 端点缺失或非法都按「未设置」处理，不让半个区间漏进时间轴。 */
    private fun rangeOrNull(startMs: Long?, endMs: Long?): SkipRange? {
        if (startMs == null || endMs == null) return null
        return SkipRange.of(startMs, endMs)
    }
}
