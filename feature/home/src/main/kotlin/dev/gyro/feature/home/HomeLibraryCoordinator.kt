package dev.gyro.feature.home

import android.net.Uri
import dev.gyro.core.common.permission.PermissionRequestAttempt
import dev.gyro.core.common.permission.PermissionRequestOutcome
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.domain.usecase.GetPlaybackQueueUseCase
import dev.gyro.core.domain.usecase.ObserveMediaFeedUseCase
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.feature.home.component.FolderSortOrder
import dev.gyro.feature.home.component.FolderViewMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * 首页「本地片库」协调器：负责权限状态代理、媒体流查询窗口、播放队列构建与视图排序偏好持久化。
 */
class HomeLibraryCoordinator @Inject constructor(
    private val observeMediaFeedUseCase: ObserveMediaFeedUseCase,
    private val getPlaybackQueueUseCase: GetPlaybackQueueUseCase,
    private val mediaRepository: MediaRepository,
    private val customFolderRepository: CustomFolderRepository,
    private val settingsRepository: SettingsRepository,
) {
    internal fun bind(scope: CoroutineScope): HomeLibraryBinding = HomeLibraryBinding(
        scope = scope,
        observeMediaFeedUseCase = observeMediaFeedUseCase,
        getPlaybackQueueUseCase = getPlaybackQueueUseCase,
        mediaRepository = mediaRepository,
        customFolderRepository = customFolderRepository,
        settingsRepository = settingsRepository,
    )

    fun beginMediaPermissionRequest(
        shouldShowRationale: Boolean,
        nowElapsedMs: Long,
    ): PermissionRequestAttempt =
        mediaRepository.beginMediaPermissionRequest(shouldShowRationale, nowElapsedMs)

    fun resolveMediaPermissionRequest(
        attempt: PermissionRequestAttempt,
        rationaleAfter: Boolean,
        nowElapsedMs: Long,
    ): PermissionRequestOutcome =
        mediaRepository.resolveMediaPermissionRequest(attempt, rationaleAfter, nowElapsedMs)

    fun onReturnedFromMediaSettings() {
        mediaRepository.refreshMediaPermission(forceRescanIfGranted = true)
    }

    suspend fun addCustomFolder(treeUri: Uri) {
        customFolderRepository.addFolder(treeUri)
    }

    suspend fun hideFolder(folderId: FolderId) {
        settingsRepository.hideFolder(folderId)
    }

    suspend fun setLocalFolderViewMode(mode: FolderViewMode) {
        settingsRepository.setLocalFolderViewMode(mode.toSettingsValue())
    }

    suspend fun setLocalFolderSortOrder(order: FolderSortOrder) {
        settingsRepository.setLocalFolderSortOrder(order.toSettingsValue())
    }

    suspend fun setNetworkSourceViewMode(mode: NetworkSourceViewMode) {
        settingsRepository.setNetworkSourceViewMode(mode.toSettingsValue())
    }

    suspend fun setNetworkSourceSortOrder(order: NetworkSourceSortOrder) {
        settingsRepository.setNetworkSourceSortOrder(order.toSettingsValue())
    }
}

internal class HomeLibraryBinding(
    scope: CoroutineScope,
    observeMediaFeedUseCase: ObserveMediaFeedUseCase,
    private val getPlaybackQueueUseCase: GetPlaybackQueueUseCase,
    mediaRepository: MediaRepository,
    customFolderRepository: CustomFolderRepository,
    settingsRepository: SettingsRepository,
) {
    private val queryState = MediaFeedQueryState(
        scope = scope,
        settingsRepository = settingsRepository,
        mediaPermission = mediaRepository.mediaPermission,
        started = SharingStarted.WhileSubscribed(5_000),
    )
    private val _isSearching = MutableStateFlow(false)

    private val tabDisplayPrefs = settingsRepository.settings
        .map { it.toTabDisplayPrefs() }
        .distinctUntilChanged()

    val uiState: StateFlow<HomeUiState> = combine(
        combine(
            observeMediaFeedUseCase(queryState.flow),
            queryState.flow,
            _isSearching,
            customFolderRepository.savedFolderUris.map { it.isNotEmpty() },
        ) { feed, query, isSearching, hasCustomFolders ->
            HomeUiState(
                mediaFeed = feed,
                hasCustomFolders = hasCustomFolders,
                searchQuery = query.searchQuery,
                isSearching = isSearching,
                sortOrder = query.sortOrder,
            )
        },
        mediaRepository.mediaPermission,
        mediaRepository.observeIsSyncing(),
        tabDisplayPrefs,
    ) { state, permission, isSyncing, displayPrefs ->
        state.copy(
            hasPermission = permission.snapshot.granted,
            isPartialPermission = permission.snapshot.isPartial,
            isPermissionPermanentlyDenied = permission.isPermanentlyDenied,
            isLocalAccessResolved = true,
            isRefreshing = isSyncing,
            localFolderViewMode = displayPrefs.localFolderViewMode,
            localFolderSortOrder = displayPrefs.localFolderSortOrder,
            networkSourceViewMode = displayPrefs.networkSourceViewMode,
            networkSourceSortOrder = displayPrefs.networkSourceSortOrder,
        )
    }.stateIn(
        scope = scope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = mediaRepository.mediaPermission.value.let { initialPermission ->
            val initialPrefs = settingsRepository.currentSettings.toTabDisplayPrefs()
            HomeUiState(
                hasPermission = initialPermission.snapshot.granted,
                isPartialPermission = initialPermission.snapshot.isPartial,
                isPermissionPermanentlyDenied = initialPermission.isPermanentlyDenied,
                isLocalAccessResolved = false,
                localFolderViewMode = initialPrefs.localFolderViewMode,
                localFolderSortOrder = initialPrefs.localFolderSortOrder,
                networkSourceViewMode = initialPrefs.networkSourceViewMode,
                networkSourceSortOrder = initialPrefs.networkSourceSortOrder,
            )
        },
    )

    fun refreshVideos() {
        queryState.refresh()
    }

    fun selectFolder(folder: FolderId?) {
        queryState.selectFolder(folder)
    }

    fun setSortOrder(order: VideoSortOrder) {
        queryState.setSortOrder(order)
    }

    fun loadMore() {
        queryState.loadMore()
    }

    fun onSearchQueryChange(query: String) {
        queryState.setSearchQuery(query)
    }

    fun toggleSearch(active: Boolean) {
        _isSearching.value = active
        if (!active) {
            queryState.setSearchQuery("", resetPages = false)
        }
    }

    suspend fun playbackQueue(): List<VideoMediaItem> =
        playbackQueueFor(folderId = queryState.current.selectedFolder)

    suspend fun playbackQueueFor(folderId: FolderId?): List<VideoMediaItem> {
        val query = queryState.current
        return getPlaybackQueueUseCase(
            selectedFolder = folderId,
            searchQuery = query.searchQuery,
            sortOrder = query.sortOrder,
            readyFeed = uiState.value.mediaFeed as? MediaFeedState.Ready,
        )
    }
}

private data class HomeTabDisplayPrefs(
    val localFolderViewMode: FolderViewMode = FolderViewMode.GRID,
    val localFolderSortOrder: FolderSortOrder = FolderSortOrder.NAME_ASC,
    val networkSourceViewMode: NetworkSourceViewMode = NetworkSourceViewMode.GRID,
    val networkSourceSortOrder: NetworkSourceSortOrder = NetworkSourceSortOrder(),
)

private fun UserSettings?.toTabDisplayPrefs(): HomeTabDisplayPrefs =
    HomeTabDisplayPrefs(
        localFolderViewMode = FolderViewMode.fromSettingsValue(
            this?.localFolderViewMode.orEmpty(),
            FolderViewMode.GRID,
        ),
        localFolderSortOrder = FolderSortOrder.fromSettingsValue(this?.localFolderSortOrder.orEmpty()),
        networkSourceViewMode = NetworkSourceViewMode.fromSettingsValue(this?.networkSourceViewMode.orEmpty()),
        networkSourceSortOrder = NetworkSourceSortOrder.fromSettingsValue(this?.networkSourceSortOrder.orEmpty()),
    )
