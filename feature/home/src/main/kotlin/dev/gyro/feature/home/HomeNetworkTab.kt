package dev.gyro.feature.home

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.FavoriteFolderOption
import dev.gyro.core.designsystem.component.FavoriteTargetPickerSheet
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroButtonStyle
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroEmptyState
import dev.gyro.core.designsystem.component.GyroFloatingMenuViewOption
import dev.gyro.core.designsystem.component.GyroFloatingMenuViewToggleRow
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroLargePageHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSortFieldOption
import dev.gyro.core.designsystem.component.GyroSortMenu
import dev.gyro.core.designsystem.component.GyroSortPill
import dev.gyro.core.designsystem.component.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.MediaActionItem
import dev.gyro.core.designsystem.component.localizedMessage
import dev.gyro.core.data.remote.RemoteConnectionStatus
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.feature.home.component.formatStreamSubtitle

enum class NetworkSourceViewMode {
    LIST,
    GRID,
}

enum class NetworkSourceSortField {
    NAME,
    PROTOCOL,
    HOST,
    STATUS,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeNetworkTab(
    remoteSources: List<RemoteSource>,
    history: List<PlaybackProgress>,
    favoriteFolders: List<FavoriteNode>,
    onOpenRemoteSource: (String) -> Unit,
    onEditRemoteSource: (String?) -> Unit,
    onDeleteRemoteSource: (String) -> Unit,
    onPlayNetworkStream: (Uri) -> Unit,
    onPlayExistingStream: (Uri) -> Unit,
    onDeletePlaybackRecord: (String) -> Unit,
    onAddFavorite: (String, String, String) -> Unit,
    onAddFavoriteToNewFolder: (String, String, String) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    remoteConnectionStatuses: Map<String, RemoteConnectionStatus> = emptyMap(),
    isRefreshingRemoteSources: Boolean = false,
    onRefreshRemoteSources: (includeLocal: Boolean) -> Unit = {},
    onTestRemoteSource: (RemoteSource) -> Unit = {},
    selectedRemoteSourceId: String? = null,
    onPlayNetworkStreamWithHeaders: (Uri, Map<String, String>) -> Unit = { uri, _ -> onPlayNetworkStream(uri) },
    isResolvingStream: Boolean = false,
    onSubmitNetworkLink: ((
        url: String,
        headers: Map<String, String>,
        favoriteFolderId: String?,
        newFolderName: String?,
        onDone: () -> Unit,
    ) -> Unit)? = null,
    showStreamDialog: Boolean = false,
    onOpenStreamDialog: () -> Unit = {},
    onDismissStreamDialog: () -> Unit = {},
    isSearching: Boolean = false,
    searchQuery: String = "",
    listState: LazyListState = rememberLazyListState(),
    collapseProgressProvider: () -> Float = { 0f },
) {
    val isLanAvailable = rememberIsLanAvailable()
    var sourceActionTarget by remember { mutableStateOf<RemoteSource?>(null) }
    var sourceDeleteTarget by remember { mutableStateOf<RemoteSource?>(null) }
    var streamActionTarget by remember { mutableStateOf<PlaybackProgress?>(null) }
    var favoriteRequest by remember { mutableStateOf<Pair<String, String>?>(null) }
    var editingStreamRecord by remember { mutableStateOf<PlaybackProgress?>(null) }
    var showAllStreams by remember { mutableStateOf(false) }
    var viewMode by rememberSaveable { mutableStateOf(NetworkSourceViewMode.LIST) }
    var sortField by rememberSaveable { mutableStateOf(NetworkSourceSortField.NAME) }
    var sortAscending by rememberSaveable { mutableStateOf(true) }

    val trimmedQuery = remember(searchQuery) { searchQuery.trim() }
    val filteredSources = remember(
        remoteSources,
        trimmedQuery,
        sortField,
        sortAscending,
        remoteConnectionStatuses,
    ) {
        val base = if (trimmedQuery.isEmpty()) {
            remoteSources
        } else {
            remoteSources.filter { source ->
                source.name.contains(trimmedQuery, ignoreCase = true) ||
                    source.host.contains(trimmedQuery, ignoreCase = true) ||
                    source.rootLabel.contains(trimmedQuery, ignoreCase = true)
            }
        }
        sortRemoteSources(base, sortField, sortAscending, remoteConnectionStatuses)
    }
    val allNetworkStreams = remember(history) { history.filter { it.isNetworkStream } }
    val filteredStreams = remember(allNetworkStreams, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            allNetworkStreams
        } else {
            allNetworkStreams.filter { record ->
                val title = record.title.ifBlank { StreamUrlParser.inferTitleFromUrl(record.uriString) }
                title.contains(trimmedQuery, ignoreCase = true) ||
                    record.uriString.contains(trimmedQuery, ignoreCase = true)
            }
        }
    }
    val displayedStreams = remember(filteredStreams, showAllStreams, trimmedQuery) {
        if (trimmedQuery.isNotEmpty() || showAllStreams) filteredStreams else filteredStreams.take(6)
    }

    val favoriteFolderOptions = remember(favoriteFolders) {
        favoriteFolders.map { FavoriteFolderOption(it.id, it.title) }
    }

    val requestFavorite: (String, String) -> Unit = { uri, title ->
        favoriteRequest = uri to title
    }

    sourceActionTarget?.let { source ->
        MediaActionBottomSheet(
            title = source.name.ifBlank { source.host },
            subtitle = source.rootLabel,
            actions = listOf(
                MediaActionItem(
                    label = stringResource(R.string.remote_open_browser),
                    icon = GyroIcons.FolderOpen,
                    onClick = {
                        sourceActionTarget = null
                        onOpenRemoteSource(source.id)
                    },
                ),
                MediaActionItem(
                    label = stringResource(R.string.remote_test_connection),
                    icon = GyroIcons.Refresh,
                    onClick = {
                        sourceActionTarget = null
                        onTestRemoteSource(source)
                    },
                ),
                MediaActionItem(
                    label = stringResource(R.string.remote_edit),
                    icon = GyroIcons.Edit,
                    onClick = {
                        sourceActionTarget = null
                        onEditRemoteSource(source.id)
                    },
                ),
                MediaActionItem(
                    label = stringResource(R.string.remote_delete),
                    icon = GyroIcons.Delete,
                    isDestructive = true,
                    onClick = {
                        sourceActionTarget = null
                        sourceDeleteTarget = source
                    },
                ),
            ),
            onDismiss = { sourceActionTarget = null },
        )
    }

    sourceDeleteTarget?.let { source ->
        GyroConfirmDialog(
            title = stringResource(R.string.remote_delete_confirm_title),
            message = stringResource(
                R.string.remote_delete_confirm_message,
                source.name.ifBlank { source.host },
            ),
            confirmText = stringResource(R.string.action_delete),
            onConfirm = {
                sourceDeleteTarget = null
                onDeleteRemoteSource(source.id)
            },
            onDismiss = { sourceDeleteTarget = null },
            isDestructive = true,
        )
    }

    streamActionTarget?.let { record ->
        val displayTitle = StreamUrlParser.cleanStoredStreamTitle(record.title, record.uriString)
        MediaActionBottomSheet(
            title = displayTitle,
            subtitle = formatStreamSubtitle(record.uriString),
            actions = listOf(
                MediaActionItem(
                    label = stringResource(R.string.action_play),
                    icon = GyroIcons.Play,
                    onClick = {
                        streamActionTarget = null
                        onPlayExistingStream(record.uriString.toUri())
                    },
                ),
                MediaActionItem(
                    label = stringResource(R.string.network_stream_edit_and_play),
                    icon = GyroIcons.Edit,
                    onClick = {
                        streamActionTarget = null
                        editingStreamRecord = record
                    },
                ),
                MediaActionItem(
                    label = stringResource(R.string.action_add_favorite),
                    icon = GyroIcons.Star,
                    onClick = {
                        streamActionTarget = null
                        requestFavorite(record.uriString, displayTitle)
                    },
                ),
                MediaActionItem(
                    label = stringResource(R.string.action_delete),
                    icon = GyroIcons.Delete,
                    isDestructive = true,
                    onClick = {
                        streamActionTarget = null
                        onDeletePlaybackRecord(record.uriString)
                    },
                ),
            ),
            onDismiss = { streamActionTarget = null },
        )
    }

    if (showStreamDialog || editingStreamRecord != null) {
        val editing = editingStreamRecord
        OpenNetworkStreamDialog(
            initialUrl = editing?.uriString.orEmpty(),
            initialHeaders = editing?.httpHeadersRaw.orEmpty(),
            isResolving = isResolvingStream,
            favoriteFolders = favoriteFolderOptions,
            onPlayStream = onPlayNetworkStream,
            onPlayStreamWithHeaders = onPlayNetworkStreamWithHeaders,
            onDismissRequest = {
                if (!isResolvingStream) {
                    editingStreamRecord = null
                    onDismissStreamDialog()
                }
            },
            onAddFavorite = onAddFavorite,
            onAddFavoriteToNewFolder = onAddFavoriteToNewFolder,
            onSubmitNetworkLink = onSubmitNetworkLink?.let { submit ->
                { url, headers, folderId, newFolderName, done ->
                    submit(url, headers, folderId, newFolderName) {
                        editingStreamRecord = null
                        done()
                    }
                }
            },
        )
    }

    favoriteRequest?.let { (uri, title) ->
        FavoriteTargetPickerSheet(
            folders = favoriteFolderOptions,
            onPickFolder = { parentId ->
                favoriteRequest = null
                onAddFavorite(uri, title, parentId)
            },
            onCreateNewFolder = { folderName ->
                favoriteRequest = null
                onAddFavoriteToNewFolder(uri, title, folderName)
            },
            onDismiss = { favoriteRequest = null },
        )
    }

    val pullToRefreshState = rememberPullToRefreshState()
    val canPullRefresh = remoteSources.isNotEmpty()

    PullToRefreshBox(
        isRefreshing = isRefreshingRemoteSources,
        onRefresh = {
            if (canPullRefresh) {
                onRefreshRemoteSources(isLanAvailable)
            }
        },
        state = pullToRefreshState,
        modifier = modifier.fillMaxSize(),
        indicator = {
            if (canPullRefresh) {
                PullToRefreshDefaults.Indicator(
                    state = pullToRefreshState,
                    isRefreshing = isRefreshingRemoteSources,
                    containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else GyroColors.Surface,
                    color = GyroColors.Primary,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = contentPadding.calculateTopPadding()),
                )
            }
        },
    ) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        if (!isSearching) {
            item(key = "network_large_title") {
                GyroLargePageHeader(
                    title = stringResource(R.string.home_tab_network),
                    collapseProgressProvider = collapseProgressProvider,
                )
            }
        }

        if (remoteSources.isEmpty() && allNetworkStreams.isEmpty()) {
            item(key = "network_empty") {
                GyroEmptyState(
                    icon = GyroIcons.Globe,
                    title = stringResource(R.string.network_empty_all_title),
                    description = stringResource(R.string.network_empty_all_desc),
                    actions = {
                        GyroButton(
                            text = stringResource(R.string.remote_add_source),
                            onClick = { onEditRemoteSource(null) },
                            icon = GyroIcons.Add,
                        )
                        GyroButton(
                            text = stringResource(R.string.action_open_network_stream),
                            onClick = onOpenStreamDialog,
                            style = GyroButtonStyle.Tonal,
                        )
                    },
                )
            }
        } else if (trimmedQuery.isNotEmpty() && filteredSources.isEmpty() && displayedStreams.isEmpty()) {
            item(key = "network_search_empty") {
                GyroEmptyState(
                    icon = GyroIcons.Search,
                    title = stringResource(R.string.home_empty_search_title),
                    description = stringResource(R.string.home_empty_search_desc),
                )
            }
        } else {
            if (filteredSources.isNotEmpty()) {
                item(key = "network_header") {
                    NetworkSourcesToolbar(
                        sourceCount = filteredSources.size,
                        viewMode = viewMode,
                        sortField = sortField,
                        sortAscending = sortAscending,
                        onSelectViewMode = { viewMode = it },
                        onSelectSortField = { field ->
                            if (sortField == field) {
                                sortAscending = !sortAscending
                            } else {
                                sortField = field
                                sortAscending = field != NetworkSourceSortField.STATUS
                            }
                        },
                        onToggleDirection = { sortAscending = !sortAscending },
                    )
                }
                if (viewMode == NetworkSourceViewMode.LIST) {
                    item(key = "network_sources_group") {
                        GyroSettingsGroup {
                            filteredSources.forEachIndexed { index, source ->
                                RemoteSourceGroupRow(
                                    source = source,
                                    status = remoteConnectionStatuses[source.id],
                                    isLanAvailable = isLanAvailable,
                                    isSelected = selectedRemoteSourceId == source.id,
                                    onOpen = { onOpenRemoteSource(source.id) },
                                    onLongClick = { sourceActionTarget = source },
                                )
                                if (index < filteredSources.lastIndex) {
                                    GyroGroupDivider(insetStart = 68.dp)
                                }
                            }
                        }
                    }
                } else {
                    val rows = filteredSources.chunked(2)
                    items(
                        count = rows.size,
                        key = { rowIndex -> "network_grid_row_${rows[rowIndex].first().id}" },
                    ) { rowIndex ->
                        val pair = rows[rowIndex]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            pair.forEach { source ->
                                RemoteSourceGridCard(
                                    source = source,
                                    status = remoteConnectionStatuses[source.id],
                                    isLanAvailable = isLanAvailable,
                                    isSelected = selectedRemoteSourceId == source.id,
                                    onOpen = { onOpenRemoteSource(source.id) },
                                    onLongClick = { sourceActionTarget = source },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (pair.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            if (displayedStreams.isNotEmpty()) {
                item(key = "network_streams_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = 20.dp,
                                end = 16.dp,
                                top = if (filteredSources.isNotEmpty()) 18.dp else 6.dp,
                                bottom = 6.dp,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.network_recent_streams_section),
                            style = GyroTypography.SectionHeader,
                            color = GyroColors.TextSecondary,
                        )
                        if (trimmedQuery.isEmpty() && filteredStreams.size > 6) {
                            Text(
                                text = if (showAllStreams) {
                                    stringResource(R.string.network_streams_collapse)
                                } else {
                                    stringResource(
                                        R.string.network_streams_expand_all_fmt,
                                        filteredStreams.size,
                                    )
                                },
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = GyroColors.Primary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { showAllStreams = !showAllStreams }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
                item(key = "network_streams_group") {
                    GyroSettingsGroup {
                        displayedStreams.forEachIndexed { index, record ->
                            RecentStreamGroupRow(
                                record = record,
                                onPlay = { onPlayExistingStream(record.uriString.toUri()) },
                                onMoreClick = { streamActionTarget = record },
                            )
                            if (index < displayedStreams.lastIndex) {
                                GyroGroupDivider(insetStart = 68.dp)
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun rememberIsLanAvailable(): Boolean {
    val context = LocalContext.current
    val cm = remember(context) {
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }

    fun checkLan(): Boolean {
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) } ?: return true
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    var available by remember(cm) { mutableStateOf(checkLan()) }

    DisposableEffect(cm) {
        if (cm == null) return@DisposableEffect onDispose {}
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                available = checkLan()
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                available = networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                    networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }

            override fun onLost(network: Network) {
                available = checkLan()
            }
        }
        val registered = runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess
        onDispose {
            if (registered) {
                runCatching { cm.unregisterNetworkCallback(callback) }
            }
        }
    }
    return available
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RemoteSourceGroupRow(
    source: RemoteSource,
    status: RemoteConnectionStatus?,
    isLanAvailable: Boolean,
    isSelected: Boolean,
    onOpen: () -> Unit,
    onLongClick: () -> Unit,
) {
    val needsLan = !isLanAvailable && source.isLocalAddress
    val failedStatus = status as? RemoteConnectionStatus.Failed
    val rowBg = if (isSelected) GyroColors.Primary.copy(alpha = 0.08f) else Color.Transparent

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .combinedClickable(
                onClick = onOpen,
                onLongClick = onLongClick,
            )
            .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(GyroColors.Primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (source.type == RemoteSourceType.SMB) GyroIcons.FolderOpen else GyroIcons.Globe,
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = source.name.ifBlank { source.host },
                    style = GyroTypography.RowTitle,
                    color = GyroColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(resolveStatusDotColor(status, needsLan)),
                )
            }
            if (source.rootLabel.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = source.rootLabel,
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!needsLan && failedStatus != null) {
                Spacer(Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = GyroIcons.Error,
                        contentDescription = null,
                        tint = GyroColors.Error,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = failedStatus.error.localizedMessage(),
                        style = GyroTypography.Subtitle,
                        color = GyroColors.Error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        if (needsLan) {
            Text(
                text = stringResource(R.string.remote_status_lan_required),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = GyroColors.TextSecondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(GyroColors.SurfaceVariant)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = when (source.type) {
                RemoteSourceType.SMB -> stringResource(R.string.remote_type_smb)
                RemoteSourceType.WEBDAV -> stringResource(R.string.remote_type_webdav)
                RemoteSourceType.OPENLIST -> stringResource(R.string.remote_type_openlist)
            },
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = GyroColors.Primary,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(GyroColors.Primary.copy(alpha = 0.12f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
        IconButton(onClick = onLongClick) {
            Icon(
                imageVector = GyroIcons.MoreVert,
                contentDescription = stringResource(R.string.cd_more_options),
                tint = GyroColors.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentStreamGroupRow(
    record: PlaybackProgress,
    onPlay: () -> Unit,
    onMoreClick: () -> Unit,
) {
    val displayTitle = StreamUrlParser.cleanStoredStreamTitle(record.title, record.uriString)
    val formatTag = remember(record.uriString) {
        StreamUrlParser.detectFormatBadge(record.uriString)
            ?.label
            ?.substringBefore(" · ")
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onPlay,
                onLongClick = onMoreClick,
            )
            .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(GyroColors.Primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = GyroIcons.Link,
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayTitle,
                style = GyroTypography.RowTitle,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            val headerCount = remember(record.httpHeadersRaw) { record.httpHeaders.size }
            val subtitle = if (headerCount > 0) {
                "${formatStreamSubtitle(record.uriString)} · ${
                    stringResource(R.string.network_stream_headers_count_fmt, headerCount)
                }"
            } else {
                formatStreamSubtitle(record.uriString)
            }
            Text(
                text = subtitle,
                style = GyroTypography.Subtitle,
                color = GyroColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!formatTag.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = formatTag,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = GyroColors.Primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(GyroColors.Primary.copy(alpha = 0.12f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        IconButton(onClick = onMoreClick) {
            Icon(
                imageVector = GyroIcons.MoreVert,
                contentDescription = stringResource(R.string.cd_more_options),
                tint = GyroColors.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun resolveStatusDotColor(
    status: RemoteConnectionStatus?,
    needsLan: Boolean,
): Color {
    val neutralColor = GyroColors.TextSecondary.copy(alpha = 0.45f)
    if (needsLan) return neutralColor
    return when (status) {
        is RemoteConnectionStatus.Connected -> GyroColors.AccentGreenStrong
        is RemoteConnectionStatus.Failed -> GyroColors.Error
        null -> neutralColor
    }
}

private fun sortRemoteSources(
    sources: List<RemoteSource>,
    field: NetworkSourceSortField,
    ascending: Boolean,
    statuses: Map<String, RemoteConnectionStatus>,
): List<RemoteSource> {
    val comparator = when (field) {
        NetworkSourceSortField.NAME -> compareBy<RemoteSource> {
            it.name.ifBlank { it.host }.lowercase()
        }
        NetworkSourceSortField.PROTOCOL -> compareBy<RemoteSource> {
            it.type.name
        }.thenBy { it.name.ifBlank { it.host }.lowercase() }
        NetworkSourceSortField.HOST -> compareBy<RemoteSource> {
            it.host.lowercase()
        }.thenBy { it.port }
        NetworkSourceSortField.STATUS -> compareBy<RemoteSource> { source ->
            when (statuses[source.id]) {
                is RemoteConnectionStatus.Connected -> 0
                null -> 1
                is RemoteConnectionStatus.Failed -> 2
            }
        }.thenBy { it.name.ifBlank { it.host }.lowercase() }
    }
    return sources.sortedWith(if (ascending) comparator else comparator.reversed())
}

@Composable
private fun NetworkSourcesToolbar(
    sourceCount: Int,
    viewMode: NetworkSourceViewMode,
    sortField: NetworkSourceSortField,
    sortAscending: Boolean,
    onSelectViewMode: (NetworkSourceViewMode) -> Unit,
    onSelectSortField: (NetworkSourceSortField) -> Unit,
    onToggleDirection: () -> Unit,
) {
    var showSortMenu by remember { mutableStateOf(false) }
    val viewOptions = listOf(
        GyroFloatingMenuViewOption(
            value = NetworkSourceViewMode.LIST,
            label = stringResource(R.string.view_mode_list),
            icon = GyroIcons.ViewList,
        ),
        GyroFloatingMenuViewOption(
            value = NetworkSourceViewMode.GRID,
            label = stringResource(R.string.view_mode_grid),
            icon = GyroIcons.GridView,
        ),
    )
    val sortOptions = listOf(
        GyroSortFieldOption(NetworkSourceSortField.NAME, stringResource(R.string.sort_field_name)),
        GyroSortFieldOption(NetworkSourceSortField.PROTOCOL, stringResource(R.string.sort_field_protocol)),
        GyroSortFieldOption(NetworkSourceSortField.HOST, stringResource(R.string.sort_field_host)),
        GyroSortFieldOption(NetworkSourceSortField.STATUS, stringResource(R.string.sort_field_status)),
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "${stringResource(R.string.home_network_group)} · $sourceCount",
            style = GyroTypography.SectionHeader,
            color = GyroColors.TextSecondary,
        )

        Box {
            GyroSortPill(onClick = { showSortMenu = true })
            GyroSortMenu(
                expanded = showSortMenu,
                options = sortOptions,
                currentField = sortField,
                isAscending = sortAscending,
                onSelectField = onSelectSortField,
                onToggleDirection = onToggleDirection,
                onDismissRequest = { showSortMenu = false },
                header = {
                    GyroFloatingMenuViewToggleRow(
                        options = viewOptions,
                        selectedValue = viewMode,
                        onSelect = { mode ->
                            onSelectViewMode(mode)
                            showSortMenu = false
                        },
                    )
                },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RemoteSourceGridCard(
    source: RemoteSource,
    status: RemoteConnectionStatus?,
    isLanAvailable: Boolean,
    isSelected: Boolean,
    onOpen: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val needsLan = !isLanAvailable && source.isLocalAddress
    val failedStatus = status as? RemoteConnectionStatus.Failed
    val borderColor = if (isSelected) GyroColors.Primary else GyroColors.TextSecondary.copy(alpha = 0.14f)
    val containerColor = if (isSelected) {
        GyroColors.Primary.copy(alpha = 0.08f)
    } else if (GyroColors.IsDark) {
        GyroColors.SurfaceVariant
    } else {
        GyroColors.Surface
    }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = onOpen,
                onLongClick = onLongClick,
            ),
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(GyroColors.Primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (source.type == RemoteSourceType.SMB) GyroIcons.FolderOpen else GyroIcons.Globe,
                        contentDescription = null,
                        tint = GyroColors.PrimaryLight,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = source.type.name,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = GyroColors.TextSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(GyroColors.SurfaceVariant.copy(alpha = 0.7f))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(resolveStatusDotColor(status, needsLan)),
                    )
                }
            }
            Text(
                text = source.name.ifBlank { source.host },
                style = GyroTypography.RowTitle,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = source.rootLabel.ifBlank { source.host },
                style = GyroTypography.Subtitle,
                color = GyroColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (needsLan) {
                Text(
                    text = stringResource(R.string.remote_status_lan_required),
                    fontSize = 11.sp,
                    color = GyroColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else if (failedStatus != null) {
                Text(
                    text = failedStatus.error.localizedMessage(),
                    style = GyroTypography.Subtitle,
                    color = GyroColors.Error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
