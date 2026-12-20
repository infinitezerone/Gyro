package dev.gyro.core.database.entity

import androidx.room3.Entity
import androidx.room3.PrimaryKey

/**
 * 单个媒体的弹幕绑定与偏移记忆（以规范化 `mediaUri` 为主键）：
 * - 可绑定用户手动选择的弹弹play 分集，或绑定用户显式导入的本地 `.xml` 弹幕 URI；
 * - 独立记忆该视频的弹幕时间偏移 [timeOffsetMs]（毫秒）。
 */
@Entity(tableName = "danmaku_binding")
data class DanmakuBindingEntity(
    @PrimaryKey val mediaUri: String,
    val dandanAnimeId: Long?,
    val dandanAnimeTitle: String?,
    val dandanEpisodeId: Long?,
    val dandanEpisodeTitle: String?,
    val localXmlUri: String?,
    val timeOffsetMs: Long,
    val updatedAt: Long,
)
