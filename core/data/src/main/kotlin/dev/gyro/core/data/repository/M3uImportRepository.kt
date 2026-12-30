package dev.gyro.core.data.repository

import android.net.Uri
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.model.LocalM3uFile
import dev.gyro.core.model.ParsedM3u
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

data class M3uDocument(
    val suggestedTitle: String,
    val parsed: ParsedM3u,
    val sourceUrl: String? = null,
)

interface M3uImportRepository {
    suspend fun loadFromUri(uri: Uri): M3uDocument
    suspend fun loadFromUrl(url: String, headers: Map<String, String> = emptyMap()): M3uDocument
    fun observeLocalM3uFiles(): Flow<List<LocalM3uFile>> = flowOf(emptyList())
    suspend fun scanLocalM3uFiles(): List<LocalM3uFile> = emptyList()
    suspend fun deleteLocalM3uFile(uri: Uri): MediaDeleteResult = MediaDeleteResult.Failed("Unsupported")
}
