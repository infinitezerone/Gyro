package dev.gyro.feature.playlist

import android.net.Uri
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.rememberCollapseProgress
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.ui.HomeScaffold
import dev.gyro.core.ui.HomeTab
import kotlinx.coroutines.launch

@Suppress("LongParameterList")
@Composable
fun PlaylistRoute(
    viewModel: FavoritesViewModel,
    onSelectTab: (HomeTab) -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onOpenUri: (Uri) -> Unit,
    onOpenRemoteBrowser: (sourceId: String, initialPath: String?) -> Unit,
    onOpenCollection: (folderId: String, title: String) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val favoritesState by viewModel.state.collectAsStateWithLifecycle()
    val playlistViewMode by viewModel.viewMode.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current
    val coroutineScope = rememberCoroutineScope()

    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    val selectionState = remember { PlaylistSelectionState() }
    val isSelectionMode = selectionState.isSelectionMode

    val gridState = rememberLazyGridState()
    val listState = rememberLazyGridState()
    val gridCollapseState = rememberCollapseProgress(gridState)
    val listCollapseState = rememberCollapseProgress(listState)
    val collapseProgressProvider: () -> Float = {
        if (playlistViewMode == PlaylistViewMode.GRID) {
            gridCollapseState.value
        } else {
            listCollapseState.value
        }
    }

    HomeScaffold(
        currentTab = HomeTab.PLAYLIST,
        onSelectTab = onSelectTab,
        onOpenHistory = onOpenHistory,
        onOpenDownloads = onOpenDownloads,
        onOpenSearch = onOpenSearch,
        onOpenSettings = onOpenSettings,
        collapseProgressProvider = collapseProgressProvider,
        fabIcon = GyroIcons.Add,
        fabContentDescription = stringResource(R.string.playlist_new),
        onFabClick = { showCreatePlaylistDialog = true },
        hideBottomChrome = isSelectionMode,
        isSelectionMode = isSelectionMode,
        selectedCount = selectionState.selectedCount,
        allSelected = selectionState.allSelected,
        onClearSelection = selectionState::clear,
        onToggleSelectAll = selectionState::toggleSelectAll,
        modifier = modifier,
    ) { contentPadding ->
        PlaylistScreen(
            favoritesState = favoritesState,
            favoritesViewModel = viewModel,
            onPlayVideo = onPlayVideo,
            onOpenUri = onOpenUri,
            onOpenRemoteBrowser = onOpenRemoteBrowser,
            onOpenCollection = onOpenCollection,
            onShowMessage = { message ->
                coroutineScope.launch { snackbarHostState.showTransient(message) }
            },
            showCreatePlaylistDialog = showCreatePlaylistDialog,
            onOpenCreatePlaylistDialog = { showCreatePlaylistDialog = true },
            onDismissCreatePlaylistDialog = { showCreatePlaylistDialog = false },
            gridState = gridState,
            listState = listState,
            collapseProgressProvider = collapseProgressProvider,
            selectionState = selectionState,
            contentPadding = contentPadding,
        )
    }
}
