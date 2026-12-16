package dev.gyro.core.data.repository

import android.net.Uri
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.SubtitleFontFolderScan
import dev.gyro.core.model.SubtitleFontImportResult
import kotlinx.coroutines.flow.Flow

interface SubtitleFontRepository {
    val fonts: Flow<List<SubtitleFont>>
    suspend fun importFonts(uris: List<Uri>): SubtitleFontImportResult
    /** 导入前预扫描：给出可导入数量、被忽略的非字体数量、是否超上限。 */
    suspend fun scanFontFolder(treeUri: Uri): SubtitleFontFolderScan
    suspend fun importFontsFromFolder(treeUri: Uri): SubtitleFontImportResult
    suspend fun deleteFont(fileName: String): Boolean
    suspend fun clearAllFonts(): Int
    fun refresh() {}
}
