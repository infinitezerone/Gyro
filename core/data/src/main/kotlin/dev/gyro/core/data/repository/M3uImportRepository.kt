package dev.gyro.core.data.repository

import android.net.Uri
import dev.gyro.core.model.ParsedM3u

data class M3uDocument(
    val suggestedTitle: String,
    val parsed: ParsedM3u,
    val sourceUrl: String? = null,
)

interface M3uImportRepository {
    suspend fun loadFromUri(uri: Uri): M3uDocument
    suspend fun loadFromUrl(url: String): M3uDocument
}
