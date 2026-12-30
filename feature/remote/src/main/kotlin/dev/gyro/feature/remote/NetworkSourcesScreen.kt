package dev.gyro.feature.remote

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
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.R
import dev.gyro.core.ui.component.media.FavoriteFolderOption
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenuViewOption
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenuViewToggleRow
import dev.gyro.core.designsystem.component.chrome.GyroLargePageHeader
import dev.gyro.core.designsystem.component.chrome.GyroSortFieldOption
import dev.gyro.core.designsystem.component.chrome.GyroSortMenu
import dev.gyro.core.designsystem.component.chrome.GyroSortPill
import dev.gyro.core.designsystem.component.media.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.media.MediaActionItem
import dev.gyro.core.ui.component.media.localizedMessage
import dev.gyro.core.data.remote.RemoteConnectionStatus
import dev.gyro.core.data.remote.StreamProbeResult
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.defaultPort

enum class NetworkSourceViewMode {
    LIST,
    GRID;

    fun toSettingsValue(): String = when (this) {
        LIST -> UserSettings.VIEW_MODE_LIST
        GRID -> UserSettings.VIEW_MODE_GRID
    }

    companion object {
        fun fromSettingsValue(raw: String): NetworkSourceViewMode = when (raw) {
            UserSettings.VIEW_MODE_LIST -> LIST
            else -> GRID
        }
    }
}

enum class NetworkSourceSortField {
    NAME,
    PROTOCOL,
    HOST,
    STATUS;

    fun defaultAscending(): Boolean = true
}

data class NetworkSourceSortOrder(
    val field: NetworkSourceSortField = NetworkSourceSortField.NAME,
    val isAscending: Boolean = true,
) {
    fun selectField(newField: NetworkSourceSortField): NetworkSourceSortOrder =
        if (newField == field) {
            toggleDirection()
        } else {
            NetworkSourceSortOrder(field = newField, isAscending = newField.defaultAscending())
        }

    fun toggleDirection(): NetworkSourceSortOrder = copy(isAscending = !isAscending)

    fun toSettingsValue(): String = "${field.name}_${if (isAscending) "ASC" else "DESC"}"

    companion object {
        fun fromSettingsValue(raw: String): NetworkSourceSortOrder {
            val suffixAsc = raw.endsWith("_ASC")
            val suffixDesc = raw.endsWith("_DESC")
            if (!suffixAsc && !suffixDesc) return NetworkSourceSortOrder()
            val fieldName = if (suffixAsc) raw.removeSuffix("_ASC") else raw.removeSuffix("_DESC")
            val parsedField = NetworkSourceSortField.entries.firstOrNull { it.name == fieldName }
                ?: return NetworkSourceSortOrder()
            return NetworkSourceSortOrder(field = parsedField, isAscending = suffixAsc)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkSourcesScreen(
    remoteSources: List<RemoteSource>,
    favoriteFolders: List<FavoriteNode>,
    onOpenRemoteSource: (String) -> Unit,
    onEditRemoteSource: (String?) -> Unit,
    onDeleteRemoteSource: (String) -> Unit,
    onPlayNetworkStream: (Uri) -> Unit,
    onAddFavorite: (String, String, String) -> Unit,
    onAddFavoriteToNewFolder: (String, String, String) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    onOpenBrowser: () -> Unit = {},
    onOpenBrowserUrl: (String) -> Unit = { onOpenBrowser() },
    onOpenHistory: () -> Unit = {},
    onOpenBrowserHistory: () -> Unit = onOpenHistory,
    recentNetworkStreams: List<PlaybackProgress> = emptyList(),
    recentBrowserHistory: List<BrowserHistoryEntry> = emptyList(),
    remoteConnectionStatuses: Map<String, RemoteConnectionStatus> = emptyMap(),
    isLoadingSources: Boolean = false,
    isRefreshingRemoteSources: Boolean = false,
    isLanAvailable: Boolean = true,
    onRefreshRemoteSources: (includeLocal: Boolean) -> Unit = {},
    onTestRemoteSource: (RemoteSource) -> Unit = {},
    selectedRemoteSourceId: String? = null,
    onPlayNetworkStreamWithHeaders: (Uri, Map<String, String>) -> Unit = { uri, _ -> onPlayNetworkStream(uri) },
    isResolvingStream: Boolean = false,
    onProbeStreamUrl: (suspend (String, Map<String, String>) -> StreamProbeResult)? = null,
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
    listState: LazyListState = rememberLazyListState(),
    gridState: LazyListState = rememberLazyListState(),
    collapseProgressProvider: () -> Float = { 0f },
    viewMode: NetworkSourceViewMode = NetworkSourceViewMode.GRID,
    sortOrder: NetworkSourceSortOrder = NetworkSourceSortOrder(),
    onSelectViewMode: (NetworkSourceViewMode) -> Unit = {},
    onSelectSortOrder: (NetworkSourceSortOrder) -> Unit = {},
) {
    var sourceActionTarget by remember { mutableStateOf<RemoteSource?>(null) }
    var sourceDeleteTarget by remember { mutableStateOf<RemoteSource?>(null) }
    val sortField = sortOrder.field
    val sortAscending = sortOrder.isAscending
    val statusSortKey = if (sortField == NetworkSourceSortField.STATUS) remoteConnectionStatuses else null

    val filteredSources = remember(
        remoteSources,
        sortField,
        sortAscending,
        statusSortKey,
    ) {
        sortRemoteSources(remoteSources, sortField, sortAscending, statusSortKey.orEmpty())
    }
    val gridRows = remember(filteredSources) { filteredSources.chunked(2) }

    val favoriteFolderOptions = remember(favoriteFolders) {
        favoriteFolders.map { FavoriteFolderOption(it.id, it.title) }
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

    if (showStreamDialog) {
        OpenNetworkStreamDialog(
            isResolving = isResolvingStream,
            favoriteFolders = favoriteFolderOptions,
            onPlayStream = onPlayNetworkStream,
            onPlayStreamWithHeaders = onPlayNetworkStreamWithHeaders,
            onDismissRequest = {
                if (!isResolvingStream) {
                    onDismissStreamDialog()
                }
            },
            onAddFavorite = onAddFavorite,
            onAddFavoriteToNewFolder = onAddFavoriteToNewFolder,
            onProbeStreamUrl = onProbeStreamUrl,
            onSubmitNetworkLink = onSubmitNetworkLink?.let { submit ->
                { url, headers, folderId, newFolderName, done ->
                    submit(url, headers, folderId, newFolderName) {
                        done()
                    }
                }
            },
        )
    }

    val pullToRefreshState = rememberPullToRefreshState()
    val canPullRefresh = !isLoadingSources && remoteSources.isNotEmpty()
    val activeListState = if (viewMode == NetworkSourceViewMode.GRID) gridState else listState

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
        state = activeListState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item(key = "network_large_title") {
            GyroLargePageHeader(
                title = stringResource(R.string.home_tab_network),
                collapseProgressProvider = collapseProgressProvider,
            )
        }

        item(key = "network_browser_hero") {
            NetworkBrowserHeroCard(onOpenBrowser = onOpenBrowser)
        }

        val hasLocalSources = remoteSources.any { it.isLocalAddress }
        item(key = "network_servers_header") {
            NetworkSectionHeader(
                title = stringResource(R.string.home_network_group),
                count = filteredSources.size,
                badgeText = if (!isLanAvailable && hasLocalSources) {
                    stringResource(R.string.remote_status_lan_required)
                } else {
                    null
                },
                trailingContent = if (filteredSources.isNotEmpty()) {
                    {
                        NetworkSourcesViewSortPill(
                            viewMode = viewMode,
                            sortField = sortField,
                            sortAscending = sortAscending,
                            onSelectViewMode = onSelectViewMode,
                            onSelectSortField = { field -> onSelectSortOrder(sortOrder.selectField(field)) },
                            onToggleDirection = { onSelectSortOrder(sortOrder.toggleDirection()) },
                        )
                    }
                } else {
                    null
                },
            )
        }

        if (remoteSources.isEmpty()) {
            if (isLoadingSources) {
                item(key = "network_servers_loading") {
                    NetworkServersLoadingCard()
                }
            } else {
                item(key = "network_servers_empty") {
                    NetworkEmptyServersCard(
                        onClick = { onEditRemoteSource(null) },
                    )
                }
            }
        } else {
            if (viewMode == NetworkSourceViewMode.LIST) {
                items(
                    items = filteredSources,
                    key = { source -> "network_source_${source.id}" },
                ) { source ->
                    RemoteSourceGroupRow(
                        source = source,
                        status = remoteConnectionStatuses[source.id],
                        isLanAvailable = isLanAvailable,
                        isSelected = selectedRemoteSourceId == source.id,
                        onOpen = { onOpenRemoteSource(source.id) },
                        onLongClick = { sourceActionTarget = source },
                    )
                }
            } else {
                items(
                    items = gridRows,
                    key = { pair ->
                        "network_grid_row_${pair.first().id}_${pair.getOrNull(1)?.id.orEmpty()}"
                    },
                ) { pair ->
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

        if (recentNetworkStreams.isNotEmpty()) {
            item(key = "network_recent_streams_header") {
                NetworkSectionHeader(
                    title = stringResource(R.string.network_recent_streams_title),
                    actionText = stringResource(R.string.network_section_see_all),
                    onActionClick = onOpenHistory,
                )
            }
            item(key = "network_recent_streams_card") {
                RecentNetworkStreamsCard(
                    items = recentNetworkStreams,
                    onPlayItem = { entry ->
                        val uri = entry.uriString.toUri()
                        val headers = entry.httpHeaders
                        if (headers.isNotEmpty()) {
                            onPlayNetworkStreamWithHeaders(uri, headers)
                        } else {
                            onPlayNetworkStream(uri)
                        }
                    },
                )
            }
        }

        if (recentBrowserHistory.isNotEmpty()) {
            item(key = "network_recent_browser_header") {
                NetworkSectionHeader(
                    title = stringResource(R.string.network_recent_browser_title),
                    actionText = stringResource(R.string.network_section_see_all),
                    onActionClick = onOpenBrowserHistory,
                )
            }
            item(key = "network_recent_browser_card") {
                RecentBrowserHistoryCard(
                    entries = recentBrowserHistory,
                    onOpenUrl = onOpenBrowserUrl,
                )
            }
        }

        item(key = "network_bottom_spacer") {
            Spacer(Modifier.height(12.dp))
        }
    }
    }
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
                .size(46.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(GyroColors.Primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (source.type == RemoteSourceType.SMB) GyroIcons.FolderOpen else GyroIcons.Globe,
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(24.dp),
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
            val compactAddress = remember(source) { formatCompactSourceAddress(source) }
            if (compactAddress.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = compactAddress,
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

private fun formatCompactSourceAddress(source: RemoteSource): String = when (source.type) {
    RemoteSourceType.SMB -> if (source.share.isBlank()) source.host else "${source.host}/${source.share}"
    RemoteSourceType.WEBDAV,
    RemoteSourceType.OPENLIST -> {
        val hostPort = if (source.port == source.type.defaultPort) source.host else "${source.host}:${source.port}"
        val path = source.basePath.trim('/')
        if (path.isEmpty()) hostPort else "$hostPort/$path"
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
private fun NetworkSourcesViewSortPill(
    viewMode: NetworkSourceViewMode,
    sortField: NetworkSourceSortField,
    sortAscending: Boolean,
    onSelectViewMode: (NetworkSourceViewMode) -> Unit,
    onSelectSortField: (NetworkSourceSortField) -> Unit,
    onToggleDirection: () -> Unit,
) {
    var showSortMenu by remember { mutableStateOf(false) }
    val listLabel = stringResource(R.string.view_mode_list)
    val gridLabel = stringResource(R.string.view_mode_grid)
    val listIcon = GyroIcons.ViewList
    val gridIcon = GyroIcons.GridView
    val viewOptions = remember(listLabel, gridLabel, listIcon, gridIcon) {
        listOf(
            GyroFloatingMenuViewOption(
                value = NetworkSourceViewMode.LIST,
                label = listLabel,
                icon = listIcon,
            ),
            GyroFloatingMenuViewOption(
                value = NetworkSourceViewMode.GRID,
                label = gridLabel,
                icon = gridIcon,
            ),
        )
    }
    val nameLabel = stringResource(R.string.sort_field_name)
    val protocolLabel = stringResource(R.string.sort_field_protocol)
    val hostLabel = stringResource(R.string.sort_field_host)
    val statusLabel = stringResource(R.string.sort_field_status)
    val sortOptions = remember(nameLabel, protocolLabel, hostLabel, statusLabel) {
        listOf(
            GyroSortFieldOption(NetworkSourceSortField.NAME, nameLabel),
            GyroSortFieldOption(NetworkSourceSortField.PROTOCOL, protocolLabel),
            GyroSortFieldOption(NetworkSourceSortField.HOST, hostLabel),
            GyroSortFieldOption(NetworkSourceSortField.STATUS, statusLabel),
        )
    }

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
    val borderColor = if (isSelected) GyroColors.Primary else GyroColors.PanelBorder
    val containerColor = if (isSelected) {
        GyroColors.Primary.copy(alpha = 0.08f)
    } else {
        GyroColors.PanelCard
    }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(
                onClick = onOpen,
                onLongClick = onLongClick,
            ),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(GyroDimens.HairlineBorder, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(GyroColors.Primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (source.type == RemoteSourceType.SMB) GyroIcons.FolderOpen else GyroIcons.Globe,
                        contentDescription = null,
                        tint = GyroColors.PrimaryLight,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onLongClick,
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = GyroIcons.MoreVert,
                        contentDescription = stringResource(R.string.cd_more_options),
                        tint = GyroColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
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
            val protocolLabel = when (source.type) {
                RemoteSourceType.SMB -> stringResource(R.string.remote_type_smb)
                RemoteSourceType.WEBDAV -> stringResource(R.string.remote_type_webdav)
                RemoteSourceType.OPENLIST -> stringResource(R.string.remote_type_openlist)
            }
            val compactAddress = remember(source) { formatCompactSourceAddress(source) }
            Text(
                text = if (compactAddress.isNotBlank()) "$protocolLabel · $compactAddress" else protocolLabel,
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
