package dev.gyro.feature.remote

import android.net.Uri
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.SnackbarKind
import dev.gyro.core.designsystem.component.chrome.rememberCollapseProgress
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.component.platform.rememberLocalNetworkPermissionRunner
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.ui.HomeScaffold
import dev.gyro.core.ui.HomeTab
import dev.gyro.core.domain.usecase.MediaItemActionOutcome
import dev.gyro.core.ui.showFavoriteAddedFeedback
import dev.gyro.core.ui.showMediaDeleteFailedFeedback
import dev.gyro.core.ui.showMediaDeletedFeedback
import kotlinx.coroutines.launch

@Suppress("LongParameterList")
@Composable
fun NetworkSourcesRoute(
    viewModel: NetworkSourcesViewModel,
    onSelectTab: (HomeTab) -> Unit,
    onOpenRemoteSource: (String) -> Unit,
    onEditRemoteSource: (String?) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSingleUri: (Uri) -> Unit,
    onOpenStreamWithHeaders: (Uri, Map<String, String>) -> Unit,
    onPlayPlaylistWithHeaders: (VideoMediaItem, List<VideoMediaItem>, Map<String, String>) -> Unit,
    modifier: Modifier = Modifier,
    onEditRemoteSourceWithType: (RemoteSourceType?) -> Unit = { onEditRemoteSource(null) },
    onOpenBrowser: () -> Unit = {},
    onOpenNetworkHistory: () -> Unit = onOpenHistory,
    selectedRemoteSourceId: String? = null,
    onOpenUriFromStart: (PlaybackProgress) -> Unit = { onOpenSingleUri(it.uriString.toUri()) },
) {
    val hubSnapshot by viewModel.hubSnapshot.collectAsStateWithLifecycle()
    val remoteConnectionStatuses by viewModel.remoteConnectionStatuses.collectAsStateWithLifecycle()
    val testingSourceIds by viewModel.testingSourceIds.collectAsStateWithLifecycle()
    val isRefreshingRemoteSources by viewModel.isRefreshingRemoteSources.collectAsStateWithLifecycle()
    val isResolvingStream by viewModel.isResolvingStream.collectAsStateWithLifecycle()
    val isLanAvailable by viewModel.isLanAvailable.collectAsStateWithLifecycle()
    val sortOrder by viewModel.sortOrder.collectAsStateWithLifecycle()

    val resources = LocalResources.current
    val snackbarHostState = LocalSnackbarHostState.current
    val coroutineScope = rememberCoroutineScope()
    val localNetworkDeniedMsg = stringResource(R.string.remote_local_network_permission_required)
    val withLocalNetworkPermission = rememberLocalNetworkPermissionRunner()
    var showStreamDialog by rememberSaveable { mutableStateOf(false) }

    // Subscribe to favorite folders only when the 'network playback URL' dialog is open or recent streams exist (long-press to favorite), avoiding extra DB queries in the empty state.
    val favoriteFolders by if (showStreamDialog || hubSnapshot.recentNetworkStreams.isNotEmpty()) {
        viewModel.favoriteFolders.collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf(emptyList()) }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is NetworkSourcesUiEvent.ActionFeedback -> {
                    when (val outcome = event.outcome) {
                        is MediaItemActionOutcome.Deleted ->
                            showMediaDeletedFeedback(outcome.displayName, resources, snackbarHostState)
                        is MediaItemActionOutcome.DeleteFailed ->
                            showMediaDeleteFailedFeedback(outcome.reason, resources, snackbarHostState)
                        is MediaItemActionOutcome.AddedToFavorite ->
                            showFavoriteAddedFeedback(outcome.folderTitle, resources, snackbarHostState)
                        is MediaItemActionOutcome.RequiresDeleteConsent -> Unit
                    }
                }
                NetworkSourcesUiEvent.RemoteSourceDeleted -> {
                    snackbarHostState.showTransient(resources.getString(R.string.remote_source_deleted))
                }
                is NetworkSourcesUiEvent.PlaylistAddedToCollection -> {
                    val folderTitle = event.folderTitle?.takeIf { it.isNotBlank() }
                        ?: resources.getString(R.string.network_collection_fallback_title)
                    snackbarHostState.showTransient(
                        resources.getString(
                            R.string.network_playlist_added_fmt,
                            folderTitle,
                            event.addedCount,
                        ),
                    )
                }
            }
        }
    }

    val listState = rememberLazyListState()
    val collapseState = rememberCollapseProgress(listState)
    val collapseProgressProvider: () -> Float = remember(collapseState) {
        { collapseState.value }
    }

    HomeScaffold(
        currentTab = HomeTab.NETWORK,
        onSelectTab = onSelectTab,
        onOpenHistory = onOpenHistory,
        onOpenDownloads = onOpenDownloads,
        onOpenSearch = {},
        onAddRemoteSource = { onEditRemoteSource(null) },
        onOpenSettings = onOpenSettings,
        collapseProgressProvider = collapseProgressProvider,
        fabIcon = GyroIcons.Globe,
        fabContentDescription = stringResource(R.string.browser_title),
        onFabClick = onOpenBrowser,
        modifier = modifier,
    ) { contentPadding ->
        NetworkSourcesScreen(
            remoteSources = hubSnapshot.remoteSources,
            isLoadingSources = !hubSnapshot.isLoaded,
            remoteConnectionStatuses = remoteConnectionStatuses,
            testingSourceIds = testingSourceIds,
            isRefreshingRemoteSources = isRefreshingRemoteSources,
            isLanAvailable = isLanAvailable,
            selectedRemoteSourceId = selectedRemoteSourceId,
            favoriteFolders = favoriteFolders,
            onOpenRemoteSource = { id ->
                withLocalNetworkPermission(
                    onGranted = { onOpenRemoteSource(id) },
                    onDenied = {
                        coroutineScope.launch {
                            snackbarHostState.showTransient(localNetworkDeniedMsg, SnackbarKind.ERROR)
                        }
                    },
                )
            },
            onEditRemoteSource = onEditRemoteSource,
            onAddRemoteSourceOfType = { type -> onEditRemoteSourceWithType(type) },
            onOpenBrowser = onOpenBrowser,
            onOpenHistory = onOpenNetworkHistory,
            recentNetworkStreams = hubSnapshot.recentNetworkStreams,
            onDeleteRemoteSource = viewModel::deleteRemoteSource,
            onRefreshRemoteSources = viewModel::refreshRemoteSources,
            onTestRemoteSource = viewModel::testRemoteSource,
            onPlayNetworkStream = { uri ->
                viewModel.recordNetworkStream(uri)
                onOpenSingleUri(uri)
            },
            onPlayRecentStream = { record ->
                onOpenSingleUri(record.uriString.toUri())
            },
            onPlayRecentStreamFromStart = onOpenUriFromStart,
            onDeleteRecentStreamHistory = { record ->
                viewModel.deleteNetworkStreamHistory(record.uriString.toUri())
                coroutineScope.launch {
                    snackbarHostState.showTransient(
                        resources.getString(R.string.history_playback_removed),
                    )
                }
            },
            onLinkCopied = {
                coroutineScope.launch {
                    snackbarHostState.showTransient(
                        resources.getString(R.string.history_browser_link_copied),
                    )
                }
            },
            onPlayNetworkStreamWithHeaders = { uri, headers ->
                viewModel.recordNetworkStream(uri, headers)
                onOpenStreamWithHeaders(uri, headers)
            },
            isResolvingStream = isResolvingStream,
            onProbeStreamUrl = viewModel::probeStreamUrl,
            onSubmitNetworkLink = { url, headers, favoriteFolderId, newFolderName, onDone ->
                viewModel.openNetworkLink(
                    url = url,
                    headers = headers,
                    favoriteFolderId = favoriteFolderId,
                    newFolderName = newFolderName,
                    onPlaySingle = { targetUri, effectiveHeaders ->
                        if (effectiveHeaders.isNotEmpty()) {
                            onOpenStreamWithHeaders(targetUri, effectiveHeaders)
                        } else {
                            onOpenSingleUri(targetUri)
                        }
                    },
                    onPlayPlaylist = onPlayPlaylistWithHeaders,
                    onDone = onDone,
                )
            },
            onAddFavorite = viewModel::addFavorite,
            onAddFavoriteToNewFolder = viewModel::addFavoriteToNewFolder,
            showStreamDialog = showStreamDialog,
            onOpenStreamDialog = { showStreamDialog = true },
            onDismissStreamDialog = { showStreamDialog = false },
            listState = listState,
            collapseProgressProvider = collapseProgressProvider,
            sortOrder = sortOrder,
            onSelectSortOrder = viewModel::setSortOrder,
            contentPadding = contentPadding,
        )
    }
}
