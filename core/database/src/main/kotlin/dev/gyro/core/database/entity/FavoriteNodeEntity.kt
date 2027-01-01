package dev.gyro.core.database.entity

import androidx.room3.Entity
import androidx.room3.ColumnInfo
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * Favorites virtual directory node (self-referencing tree).
 *
 * [isFolder] = true marks a user-created favorite subfolder ([targetUri] empty); otherwise the node is a favorite
 * shortcut whose [targetUri] points at real content: an http network stream, a content:// local video, or a gyrodav /
 * gyrosmb remote video or directory. Deleting a node removes only the shortcut, never the source content.
 *
 * [parentId] null means the favorites root; the parent foreign key uses `onDelete = CASCADE` so deleting a folder
 * cascades the whole subtree in the database.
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
