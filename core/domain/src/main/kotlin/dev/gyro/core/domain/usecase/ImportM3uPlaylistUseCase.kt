package dev.gyro.core.domain.usecase

import android.net.Uri
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.M3uDocument
import dev.gyro.core.data.repository.M3uImportRepository
import javax.inject.Inject

data class ImportM3uResult(
    val folderId: String,
    val folderTitle: String,
    val itemCount: Int,
)

class ImportM3uPlaylistUseCase @Inject constructor(
    private val m3uImportRepository: M3uImportRepository,
    private val favoritesRepository: FavoritesRepository,
) {

    suspend fun fromUri(uri: Uri, playlistTitle: String? = null): Result<ImportM3uResult> =
        importDocument(playlistTitle) { m3uImportRepository.loadFromUri(uri) }

    suspend fun fromUrl(url: String, playlistTitle: String? = null): Result<ImportM3uResult> =
        importDocument(playlistTitle) { m3uImportRepository.loadFromUrl(url) }

    private suspend fun importDocument(
        playlistTitle: String?,
        load: suspend () -> M3uDocument,
    ): Result<ImportM3uResult> = runCatching {
        val doc = load()
        val sourceUrl = doc.sourceUrl
        val entries: List<Pair<String, String>> = when {
            doc.parsed.entries.isNotEmpty() -> doc.parsed.entries.map { it.url to it.title }
            doc.parsed.isHlsMediaPlaylist && !sourceUrl.isNullOrBlank() ->
                listOf(sourceUrl to (playlistTitle?.trim()?.takeIf { it.isNotEmpty() } ?: doc.suggestedTitle))
            else -> throw IllegalArgumentException("EMPTY_PLAYLIST")
        }
        val title = playlistTitle?.trim()?.takeIf { it.isNotEmpty() } ?: doc.suggestedTitle
        val folder = favoritesRepository.createFolder(null, title)
        val addedCount = favoritesRepository.addItems(folder.id, entries)
        ImportM3uResult(
            folderId = folder.id,
            folderTitle = folder.title,
            itemCount = addedCount,
        )
    }
}
