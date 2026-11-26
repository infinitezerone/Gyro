package dev.gyro.core.data.repository

import android.net.Uri
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.SubtitleFontImportResult
import kotlinx.coroutines.flow.Flow

interface SubtitleFontRepository {
    val fonts: Flow<List<SubtitleFont>>
    suspend fun importFonts(uris: List<Uri>): SubtitleFontImportResult
    suspend fun importFontsFromFolder(treeUri: Uri): SubtitleFontImportResult
    suspend fun deleteFont(fileName: String): Boolean
    suspend fun clearAllFonts(): Int
}
