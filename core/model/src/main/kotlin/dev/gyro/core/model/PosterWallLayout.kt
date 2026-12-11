package dev.gyro.core.model

import kotlinx.serialization.Serializable

/**
 * 海报墙的版式声明。
 *
 * 这是**配置**，不是渲染指令：它描述"墙长什么样"，由 [dev.gyro.core.a2ui.poster.PosterWallComposer]
 * 在每次渲染时编译成 A2UI 消息。分成两层的原因：
 *
 * - 配置要能被持久化、手改、被 AI 生成，所以必须小、稳定、可校验；
 * - A2UI 消息是命令流（`createSurface` / `updateComponents`），带 surface 生命周期，
 *   存下来重放会撞 surfaceId、且跨版本语义会漂移。
 *
 * 字段全部带默认值，保证旧版本存下的 JSON 能继续解析；[normalized] 负责把越界值收敛回合法范围，
 * 让 AI 或用户填错值时渲染不会崩。
 */
@Serializable
data class PosterWallLayout(
    /** 配置结构版本。将来字段语义变化时靠它做迁移，不用改 Room。 */
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    /** 网格列数。 */
    val columns: Int = DEFAULT_COLUMNS,
    /** 自上而下的区块顺序，顺序即渲染顺序。 */
    val sections: List<WallSection> = listOf(WallSection()),
) {

    /** 收敛越界值。幂等，可以反复调用。 */
    fun normalized(): PosterWallLayout = copy(
        schemaVersion = CURRENT_SCHEMA_VERSION,
        columns = columns.coerceIn(MIN_COLUMNS, MAX_COLUMNS),
        sections = sections
            .take(MAX_SECTIONS)
            .ifEmpty { listOf(WallSection()) }
            .map { it.normalized() },
    )

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val DEFAULT_COLUMNS = 3
        const val MIN_COLUMNS = 1
        const val MAX_COLUMNS = 6
        const val MAX_SECTIONS = 8

        /** 出厂版式：单区块、三列、按修改时间倒序。等价于接入版式配置之前的行为。 */
        val Default: PosterWallLayout = PosterWallLayout()
    }
}

/**
 * 墙上的一个区块。
 *
 * [grouping] 决定这个区块是一个（[WallGrouping.All]）还是按目录裂成多个（[WallGrouping.ByFolder]）。
 * 裂开后每个子区块沿用本区块的排序、上限和标题规则，标题取目录名。
 */
@Serializable
data class WallSection(
    /** 稳定标识。AI 局部重生成时用它指代"这一栏"，所以必须持久化而不是下标。 */
    val id: String = DEFAULT_ID,
    /** 区块标题；为空表示无标题直出。 */
    val title: String? = null,
    val grouping: WallGrouping = WallGrouping.All,
    val sort: WallSort = WallSort.DateModifiedDesc,
    /** 每块最多显示多少条；为空表示不截断。 */
    val limit: Int? = null,
    /** 是否在封面上显示时长角标。 */
    val showDuration: Boolean = true,
) {

    fun normalized(): WallSection = copy(
        id = id.ifBlank { DEFAULT_ID },
        title = title?.trim()?.takeIf { it.isNotEmpty() },
        limit = limit?.coerceIn(1, MAX_LIMIT),
    )

    companion object {
        const val DEFAULT_ID = "default"
        const val MAX_LIMIT = 500
    }
}

/** 区块如何切分。 */
@Serializable
enum class WallGrouping {
    /** 一整块，不切分。 */
    All,

    /** 按所在目录切分，每个目录一块。 */
    ByFolder,
}

/** 区块内的排序键。 */
@Serializable
enum class WallSort {
    DateModifiedDesc,
    DateModifiedAsc,
    NameAsc,
    NameDesc,
    DurationDesc,
    DurationAsc;

    /** 应用到这个区块的条目上。文件名比较忽略大小写，否则中文/数字混排会跳。 */
    fun comparator(): Comparator<VideoMediaItem> = when (this) {
        DateModifiedDesc -> compareByDescending { it.dateModified }
        DateModifiedAsc -> compareBy { it.dateModified }
        NameAsc -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.displayName }
        NameDesc -> compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.displayName }
        DurationDesc -> compareByDescending { it.durationMs }
        DurationAsc -> compareBy { it.durationMs }
    }
}
