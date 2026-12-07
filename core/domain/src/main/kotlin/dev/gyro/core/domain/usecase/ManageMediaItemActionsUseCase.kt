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
 * 媒体库条目通用操作的结构化结果，由界面层统一转换为本地化提示或系统授权弹窗，
 * 避免在多个 ViewModel 中复制删除/收藏流程与硬编码展示文案。
 */
sealed interface MediaItemActionOutcome {
    data class Deleted(val displayName: String) : MediaItemActionOutcome
    data class RequiresDeleteConsent(val intentSender: IntentSender) : MediaItemActionOutcome
    data class DeleteFailed(val reason: String?) : MediaItemActionOutcome
    data class AddedToFavorite(val folderTitle: String?) : MediaItemActionOutcome
}

/**
 * 首页、目录详情与搜索页共享的媒体条目的删除与收藏操作用例。
 */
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
