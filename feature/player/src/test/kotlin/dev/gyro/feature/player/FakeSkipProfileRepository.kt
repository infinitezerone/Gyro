package dev.gyro.feature.player

import dev.gyro.core.data.repository.SkipProfileRepository
import dev.gyro.core.model.SkipProfile

/**
 * 测试用标定仓库：默认什么都查不到，需要用例可以预置 key 到 profile 的映射。
 */
internal class FakeSkipProfileRepository(
    private val profiles: Map<String, SkipProfile> = emptyMap(),
) : SkipProfileRepository {

    val saved = mutableListOf<SkipProfile>()
    val deleted = mutableListOf<String>()

    override suspend fun resolve(fileKey: String, seriesKey: String): SkipProfile? =
        profiles[fileKey] ?: profiles[seriesKey]

    override suspend fun get(scopeKey: String): SkipProfile? = profiles[scopeKey]

    override suspend fun save(profile: SkipProfile) {
        saved += profile
    }

    override suspend fun delete(scopeKey: String) {
        deleted += scopeKey
    }
}
