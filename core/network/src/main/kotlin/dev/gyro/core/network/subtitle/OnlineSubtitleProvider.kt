package dev.gyro.core.network.subtitle

import dev.gyro.core.model.OnlineSubtitleItem
import java.io.File

interface OnlineSubtitleProvider {
    val name: String
    suspend fun search(query: String): List<OnlineSubtitleItem>
    suspend fun download(item: OnlineSubtitleItem, targetFile: File): Boolean
}
