package dev.gyro.core.data.repository

import dev.gyro.core.model.SkipProfile

/**
 * 跳过片头/片尾的标定存储。
 *
 * 只负责按作用域读写，不做时间轴判定——「哪个区间该生效」属于 `SkipTimeline` 的职责，
 * 保持这里纯粹可测。
 */
interface SkipProfileRepository {

    /**
     * 取当前媒体实际生效的标定：单集优先于剧集，两者都没有则返回 null（由调用方回落到全局默认或章节建议）。
     */
    suspend fun resolve(fileKey: String, seriesKey: String): SkipProfile?

    suspend fun get(scopeKey: String): SkipProfile?

    suspend fun save(profile: SkipProfile)

    suspend fun delete(scopeKey: String)
}
