package dev.gyro.core.database.entity

import androidx.room3.Entity
import androidx.room3.PrimaryKey

/**
 * 跳过片头/片尾的标定记录，按作用域 key 唯一。
 *
 * 区间以两个端点存储而非长度：片头可能不是从 0 开始，片尾也可能到不了时长末尾。
 * 任一区间为 `null` 表示该段未设置；`scopeLevel` 与 `source` 存枚举名，便于后续加层而不迁移表结构。
 */
@Entity(tableName = "skip_profile")
data class SkipProfileEntity(
    @PrimaryKey val scopeKey: String,
    val scopeLevel: String,
    val introStartMs: Long?,
    val introEndMs: Long?,
    val outroStartMs: Long?,
    val outroEndMs: Long?,
    val source: String,
    val updatedAt: Long,
)
