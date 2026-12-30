package dev.gyro.core.database.entity

import androidx.room3.Entity
import androidx.room3.PrimaryKey
import dev.gyro.core.model.LocalM3uFile

@Entity(tableName = "local_playlist")
data class LocalPlaylistEntity(
    @PrimaryKey val uriString: String,
    val displayName: String,
    val folderName: String,
    val sizeBytes: Long,
    val dateModified: Long,
    val itemCount: Int,
) {
    fun toModel(): LocalM3uFile = LocalM3uFile(
        uriString = uriString,
        displayName = displayName,
        folderName = folderName,
        sizeBytes = sizeBytes,
        dateModified = dateModified,
        itemCount = itemCount,
    )
}
