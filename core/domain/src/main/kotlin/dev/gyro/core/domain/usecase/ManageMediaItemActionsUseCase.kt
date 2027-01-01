package dev.gyro.core.domain.usecase

import android.content.IntentSender
import androidx.core.net.toUri
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.VideoMediaItem
import javax.inject.Inject

/**
 * Structured result of common media item actions, converted by the UI layer into localized hints or system permission dialogs,
 * avoiding duplicated delete/favorite flows and hardcoded copy across ViewModels.
 */
sealed interface MediaItemActionOutcome {
    data class Deleted(val displayName: String) : MediaItemActionOutcome
    data class RequiresDeleteConsent(val intentSender: IntentSender) : MediaItemActionOutcome
    data class DeleteFailed(val reason: String?) : MediaItemActionOutcome
    data class AddedToFavorite(val folderTitle: String?) : MediaItemActionOutcome
}

/** Delete and favorite use cases for media items shared by home, folder detail and search pages. */
class ManageMediaItemActionsUseCase @Inject constructor(
    private val mediaRepository: MediaRepository,
    private val favoritesRepository: FavoritesRepository,
) {
    suspend fun deleteVideo(item: VideoMediaItem): MediaItemActionOutcome? {
        val uri = runCatching { item.uriString.toUri() }.getOrNull() ?: return null
        return when (val result = mediaRepository.deleteVideo(uri)) {
            is MediaDeleteResult.Deleted -> MediaItemActionOutcome.Deleted(item.displayName)
            is MediaDeleteResult.RequiresIntentSender ->
                MediaItemActionOutcome.RequiresDeleteConsent(result.intentSender)
            is MediaDeleteResult.Failed -> MediaItemActionOutcome.DeleteFailed(result.message)
        }
    }

    suspend fun addFavorite(
        uri: String,
        title: String,
        parentId: String,
        cachedFolders: List<FavoriteNode> = emptyList(),
    ): MediaItemActionOutcome.AddedToFavorite {
        favoritesRepository.addItem(parentId = parentId, targetUri = uri, title = title)
        val folderTitle = cachedFolders.firstOrNull { it.id == parentId }?.title
            ?: favoritesRepository.getNode(parentId)?.title
        return MediaItemActionOutcome.AddedToFavorite(folderTitle)
    }

    suspend fun addFavoriteToNewFolder(
        uri: String,
        title: String,
        folderName: String,
    ): MediaItemActionOutcome.AddedToFavorite {
        val folder = favoritesRepository.createFolder(null, folderName)
        favoritesRepository.addItem(parentId = folder.id, targetUri = uri, title = title)
        return MediaItemActionOutcome.AddedToFavorite(folder.title)
    }
}
