package dev.gyro.core.database.entity

import androidx.room3.Entity
import androidx.room3.ColumnInfo
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * 收藏夹虚拟目录节点（自引用树）。
 *
 * [isFolder] = true 的节点是用户自建的收藏子文件夹（[targetUri] 为空）；否则是一条收藏
 * 快捷方式，[targetUri] 指向真实内容——http 网络流、content:// 本地视频，或 gyrodav /
 * gyrosmb 的远程视频与目录。删除节点只删快捷方式，不动源内容。
 *
 * [parentId] 为 null 表示位于收藏夹根目录；父外键 `onDelete = CASCADE`，删除文件夹时
 * 由数据库级联清空整个子树。
 */
@Entity(
    tableName = "favorite_nodes",
    foreignKeys = [
        ForeignKey(
            entity = FavoriteNodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["parentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("parentId")],
)
data class FavoriteNodeEntity(
    @PrimaryKey val id: String,
    val parentId: String?,
    val isFolder: Boolean,
    val title: String,
    val targetUri: String = "",
    val createdAtEpochMs: Long,
    /** Canonical media identity; folder nodes keep empty. Defaults to legacy uri-string key. */
    @ColumnInfo(defaultValue = "''")
    val identity: String = targetUri,
)
