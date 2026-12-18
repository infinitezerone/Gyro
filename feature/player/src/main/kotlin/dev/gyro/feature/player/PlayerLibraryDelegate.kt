package dev.gyro.feature.player

import android.net.Uri
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.DanmakuRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.OnlineSubtitleRepository
import dev.gyro.core.data.repository.SubtitleFolderCoverage
import dev.gyro.core.data.repository.SubtitleFontRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.SubtitleFontImportResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * Consolidates subtitle, font, custom-folder, and favorite-collection repository operations
 * for [PlayerViewModel] sheets and actions.
 */
class PlayerLibraryDelegate @Inject constructor(
    private val subtitleFontRepository: SubtitleFontRepository,
    private val favoritesRepository: FavoritesRepository,
    private val customFolderRepository: CustomFolderRepository,
    private val subtitleRepository: SubtitleRepository,
    val onlineSubtitleRepository: OnlineSubtitleRepository,
    val danmakuRepository: DanmakuRepository?,
) {
    internal constructor(
        subtitleFontRepository: SubtitleFontRepository,
        favoritesRepository: FavoritesRepository,
        customFolderRepository: CustomFolderRepository,
        subtitleRepository: SubtitleRepository,
        onlineSubtitleRepository: OnlineSubtitleRepository,
    ) : this(
        subtitleFontRepository = subtitleFontRepository,
        favoritesRepository = favoritesRepository,
        customFolderRepository = customFolderRepository,
        subtitleRepository = subtitleRepository,
        onlineSubtitleRepository = onlineSubtitleRepository,
        danmakuRepository = null,
    )
    fun subtitleFontsFlow(scope: CoroutineScope): StateFlow<List<SubtitleFont>> =
        subtitleFontRepository.fonts.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun favoriteFoldersFlow(scope: CoroutineScope): StateFlow<List<FavoriteNode>> =
        favoritesRepository.observeAll()
            .map { nodes -> nodes.filter { it.isFolder } }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun subtitleFolderCoverageFlow(
        currentUri: StateFlow<Uri?>,
        scope: CoroutineScope,
    ): StateFlow<SubtitleFolderCoverage> = combine(
        currentUri,
        customFolderRepository.savedFolderUris,
    ) { uri, _ -> uri }
        .map { uri ->
            if (uri == null) SubtitleFolderCoverage(isCovered = true)
            else subtitleRepository.inspectSubtitleFolderCoverage(uri)
        }
        .stateIn(
            scope = scope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = SubtitleFolderCoverage(isCovered = true),
        )

    suspend fun importSubtitleFonts(uris: List<Uri>): SubtitleFontImportResult =
        subtitleFontRepository.importFonts(uris)

    suspend fun addToCollection(
        uri: String,
        title: String,
        folderId: String,
        knownFolders: List<FavoriteNode>,
    ): String {
        favoritesRepository.addItem(parentId = folderId, targetUri = uri, title = title)
        return knownFolders.firstOrNull { it.id == folderId }?.title
            ?: favoritesRepository.getNode(folderId)?.title
            ?: ""
    }

    suspend fun addToNewCollection(
        uri: String,
        title: String,
        folderName: String,
    ): String {
        val folder = favoritesRepository.createFolder(null, folderName)
        favoritesRepository.addItem(parentId = folder.id, targetUri = uri, title = title)
        return folder.title
    }

    suspend fun authorizeSubtitleFolderAndLoad(
        treeUri: Uri,
        activeUri: Uri?,
        mediaTitle: String,
        addExternalSubtitle: suspend (Uri) -> Boolean,
    ): Int {
        if (!customFolderRepository.addFolder(treeUri)) return -1
        val uri = activeUri ?: return 0
        val subUris = subtitleRepository.findCompanionSubtitles(uri, mediaTitle)
        var loaded = 0
        for (subUri in subUris) {
            if (addExternalSubtitle(subUri)) {
                loaded++
            }
        }
        return loaded
    }
}
