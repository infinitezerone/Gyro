package dev.gyro.core.data.repository

import android.net.Uri
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.SubtitleFontFolderScan
import dev.gyro.core.model.SubtitleFontImportResult
import kotlinx.coroutines.flow.Flow

interface SubtitleFontRepository {
    val fonts: Flow<List<SubtitleFont>>
    suspend fun importFonts(uris: List<Uri>): SubtitleFontImportResult
    /** Pre-import scan: reports importable count, ignored non-font count and whether the limit is exceeded. */
    suspend fun scanFontFolder(treeUri: Uri): SubtitleFontFolderScan
    suspend fun importFontsFromFolder(treeUri: Uri): SubtitleFontImportResult
    suspend fun deleteFont(fileName: String): Boolean
    suspend fun clearAllFonts(): Int
    fun refresh() {}
}
