package dev.gyro.core.data.repository

import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.DanmakuEpisodeCandidate
import dev.gyro.core.model.DanmakuResult

/**
 * 弹幕加载与搜索仓库：统一聚合本地 `.xml` 弹幕与弹弹play 在线聚合弹幕。
 *
 * 所有对外挂起方法均保证 main-safe 与 Fail-Open（网络或解析异常通过 [DanmakuResult.errorMessage] 透出）。
 */
interface DanmakuRepository {

    /**
     * 为当前播放媒体自动加载弹幕：优先同目录同名 `.xml`，否则解析标题/集数从弹弹play 检索匹配。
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
     * 按用户手动选择的候选分集加载弹幕正文。
     */
    suspend fun loadFromCandidate(
        mediaUri: String,
        candidate: DanmakuEpisodeCandidate,
        allCandidates: List<DanmakuEpisodeCandidate>,
        config: DanmakuConfig = DanmakuConfig(),
    ): DanmakuResult

    /**
     * 从用户选取或绑定的本地 `.xml` URI（`content://` 或 `file://`）解析弹幕。
     */
    suspend fun loadFromXmlUri(xmlUri: String): DanmakuResult
}
