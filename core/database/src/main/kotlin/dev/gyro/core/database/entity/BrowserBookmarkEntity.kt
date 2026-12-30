package dev.gyro.core.database.entity

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import dev.gyro.core.model.BrowserBookmark

@Entity(
    tableName = "browser_bookmarks",
    indices = [Index(value = ["createdAtMs"])],
)
data class BrowserBookmarkEntity(
    @PrimaryKey val url: String,
    val title: String,
    val host: String,
    val createdAtMs: Long,
) {
    fun toModel(): BrowserBookmark = BrowserBookmark(
        url = url,
        title = title,
        host = host,
        createdAtMs = createdAtMs,
    )

    companion object {
        fun fromModel(bookmark: BrowserBookmark): BrowserBookmarkEntity = BrowserBookmarkEntity(
            url = bookmark.url,
            title = bookmark.title,
            host = bookmark.host,
            createdAtMs = bookmark.createdAtMs,
        )
    }
}
