package dev.gyro.core.domain.usecase

import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.VideoMediaItem
import javax.inject.Inject
import kotlinx.coroutines.flow.first

/**
 * 构建当前列表上下文（首页 / 文件夹详情 / 搜索）下的完整连续播放队列。
 *
 * 队列直接由 SQL 层过滤隐藏文件夹与排序条件，与列表展示共用单一真实口径；
 * 已加载全部页面时直接复用 `readyFeed.filteredVideos`，避免多余查询。
 */
class GetPlaybackQueueUseCase @Inject constructor(
    private val mediaRepository: MediaRepository,
    private val settingsRepository: SettingsRepository,
) {
    suspend operator fun invoke(
        selectedFolder: FolderId?,
        searchQuery: String,
        sortOrder: VideoSortOrder,
        readyFeed: MediaFeedState.Ready?,
    ): List<VideoMediaItem> {
        val folders = readyFeed?.folders.orEmpty()
        val folder = selectedFolder?.takeIf { it in folders }
        if (readyFeed != null &&
            !readyFeed.hasMore &&
            readyFeed.effectiveSelectedFolder == folder &&
            readyFeed.sortOrder == sortOrder
        ) {
            return readyFeed.filteredVideos
        }
        val excludedFolders = if (folder == null) {
            settingsRepository.settings.first().hiddenFolders
        } else {
            emptySet()
        }
        return mediaRepository.getFiltered(
            folder = folder,
            search = searchQuery,
            sort = sortOrder.toMediaSort(),
            limit = readyFeed?.totalCount ?: -1,
            excludedFolders = excludedFolders,
        )
    }
}
