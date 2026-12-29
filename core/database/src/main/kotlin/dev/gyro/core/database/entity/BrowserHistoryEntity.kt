package dev.gyro.core.database.entity

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import dev.gyro.core.model.BrowserHistoryEntry

@Entity(
    tableName = "browser_history",
    indices = [Index(value = ["visitedAtMs"])],
)
data class BrowserHistoryEntity(
    @PrimaryKey val url: String,
    val title: String,
    val host: String,
    val visitedAtMs: Long,
) {
    fun toModel(): BrowserHistoryEntry = BrowserHistoryEntry(
        url = url,
        title = title,
        host = host,
        visitedAtMs = visitedAtMs,
    )

    companion object {
        fun fromModel(entry: BrowserHistoryEntry): BrowserHistoryEntity = BrowserHistoryEntity(
            url = entry.url,
            title = entry.title,
            host = entry.host,
            visitedAtMs = entry.visitedAtMs,
        )
    }
}
