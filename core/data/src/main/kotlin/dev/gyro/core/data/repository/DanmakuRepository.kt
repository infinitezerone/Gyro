package dev.gyro.core.data.repository

import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.DanmakuEpisodeCandidate
import dev.gyro.core.model.DanmakuResult

/**
 * 弹幕加载、绑定持久化与搜索仓库：统一聚合本地 `.xml` 弹幕与弹弹play 在线聚合弹幕。
 *
 * 所有对外挂起方法均保证 main-safe 与 Fail-Open（网络或解析异常通过 [DanmakuResult.errorMessage] 透出）。
 */
interface DanmakuRepository {

    /**
     * 为当前播放媒体加载弹幕：
     * 1. 若存在持久化绑定（手动选择的分集或本地 `.xml`），优先按绑定加载；
     * 2. 否则检测同目录同名 `.xml`；
     * 3. 最后按文件名清洗出的标题与集数从弹弹play 检索匹配。
     */
    suspend fun loadForMedia(
        mediaUri: String,
        mediaTitle: String?,
        config: DanmakuConfig = DanmakuConfig(),
    ): DanmakuResult

    /**
     * 手动关键词检索弹弹play 弹幕并加载首选结果（同时返回全部候选列表供用户纠正）。
     */
    suspend fun searchAndLoad(
        mediaUri: String,
        query: String,
        episode: Int? = null,
        config: DanmakuConfig = DanmakuConfig(),
    ): DanmakuResult

    /**
     * 按用户手动选择的候选分集加载弹幕正文，并持久化为当前媒体的覆盖绑定。
     */
    suspend fun loadFromCandidate(
        mediaUri: String,
        candidate: DanmakuEpisodeCandidate,
        allCandidates: List<DanmakuEpisodeCandidate>,
        config: DanmakuConfig = DanmakuConfig(),
    ): DanmakuResult

    /**
     * 从本地 `.xml` URI（`content://` 或 `file://`）解析弹幕；若提供 [mediaUri] 则绑定持久化。
     */
    suspend fun loadFromXmlUri(
        xmlUri: String,
        mediaUri: String? = null,
    ): DanmakuResult

    /**
     * 持久化当前媒体的弹幕时间偏移（毫秒）。
     */
    suspend fun saveTimeOffset(mediaUri: String, offsetMs: Long)

    /**
     * 清除当前媒体的手动弹幕绑定（保留或重置自动匹配）。
     */
    suspend fun clearBinding(mediaUri: String)
}
