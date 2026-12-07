package dev.gyro.core.model

import kotlinx.serialization.Serializable

/**
 * 媒体文件夹的强类型身份（如 `ms:Movies/Anime` 或 SAF tree document id）。
 *
 * 与用于展示的叶子目录名 `folderName: String` 在编译期彻底隔离，防止误把展示名传给
 * 目录详情、搜索预选或隐藏过滤等路由与查询参数。
 * 使用 `data class` 而非 `@JvmInline value class`，以便 Hilt `@AssistedFactory` 与 JavaPoet 无障碍生成工厂代码。
 */
@Serializable
data class FolderId(val value: String)
