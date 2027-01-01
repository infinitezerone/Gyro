package dev.gyro.feature.remote

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.control.expressivePress
import dev.gyro.core.designsystem.component.platform.setPlainText
import dev.gyro.core.ui.component.media.FavoriteFolderOption
import dev.gyro.core.ui.component.media.FavoriteTargetPickerSheet
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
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
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.HttpUrlNormalizer
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.StreamUrlParser
import dev.gyro.core.model.defaultPort
import kotlinx.coroutines.launch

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
    onAddRemoteSourceOfType: (RemoteSourceType) -> Unit = { onEditRemoteSource(null) },
    onPlayRecentStream: (PlaybackProgress) -> Unit = { onPlayNetworkStream(it.uriString.toUri()) },
    onPlayRecentStreamFromStart: (PlaybackProgress) -> Unit = { onPlayNetworkStream(it.uriString.toUri()) },
    onDeleteRecentStreamHistory: (PlaybackProgress) -> Unit = {},
    onLinkCopied: () -> Unit = {},
    onOpenBrowser: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    recentNetworkStreams: List<PlaybackProgress> = emptyList(),
    remoteConnectionStatuses: Map<String, RemoteConnectionStatus> = emptyMap(),
    testingSourceIds: Set<String> = emptySet(),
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
    collapseProgressProvider: () -> Float = { 0f },
    sortOrder: NetworkSourceSortOrder = NetworkSourceSortOrder(),
    onSelectSortOrder: (NetworkSourceSortOrder) -> Unit = {},
) {
    var sourceActionTarget by remember { mutableStateOf<RemoteSource?>(null) }
    var sourceDeleteTarget by remember { mutableStateOf<RemoteSource?>(null) }
    var streamActionTarget by remember { mutableStateOf<PlaybackProgress?>(null) }
    var streamFavoriteTarget by remember { mutableStateOf<PlaybackProgress?>(null) }
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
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

    streamActionTarget?.let { record ->
        val displayTitle = StreamUrlParser.cleanStoredStreamTitle(record.title, record.uriString)
            .ifBlank { record.uriString }
        val host = HttpUrlNormalizer.extractHost(record.uriString).takeIf { it.isNotBlank() }
        val hasResume = record.positionMs > 2000L && !record.isCompleted
        val actions = buildList {
            if (hasResume) {
                add(
                    MediaActionItem(
                        label = stringResource(R.string.action_play_from_start),
                        icon = GyroIcons.Replay,
                        onClick = {
                            streamActionTarget = null
                            onPlayRecentStreamFromStart(record)
                        },
                    ),
                )
            }
            add(
                MediaActionItem(
                    label = stringResource(R.string.action_add_favorite),
                    icon = GyroIcons.Star,
                    onClick = {
                        streamActionTarget = null
                        streamFavoriteTarget = record
                    },
                ),
            )
            add(
                MediaActionItem(
                    label = stringResource(R.string.action_copy_link),
                    icon = GyroIcons.ContentCopy,
                    onClick = {
                        streamActionTarget = null
                        coroutineScope.launch {
                            clipboard.setPlainText(record.uriString)
                            onLinkCopied()
                        }
                    },
                ),
            )
            add(
                MediaActionItem(
                    label = stringResource(R.string.action_remove_history),
                    icon = GyroIcons.Delete,
                    isDestructive = true,
                    onClick = {
                        streamActionTarget = null
                        onDeleteRecentStreamHistory(record)
                    },
                ),
            )
        }
        MediaActionBottomSheet(
            title = displayTitle,
            subtitle = host,
            actions = actions,
            onDismiss = { streamActionTarget = null },
        )
    }

    streamFavoriteTarget?.let { target ->
        val displayTitle = StreamUrlParser.cleanStoredStreamTitle(target.title, target.uriString)
            .ifBlank { target.uriString }
        FavoriteTargetPickerSheet(
            folders = favoriteFolderOptions,
            onPickFolder = { folderId ->
                streamFavoriteTarget = null
                onAddFavorite(target.uriString, displayTitle, folderId)
            },
            onCreateNewFolder = { folderName ->
                streamFavoriteTarget = null
                onAddFavoriteToNewFolder(target.uriString, displayTitle, folderName)
            },
            onDismiss = { streamFavoriteTarget = null },
        )
    }

    val pullToRefreshState = rememberPullToRefreshState()
    val canPullRefresh = !isLoadingSources && remoteSources.isNotEmpty()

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
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = GyroAdaptiveWidthDefaults.MediaListMaxWidth),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
        item(key = "network_large_title") {
            GyroLargePageHeader(
                title = stringResource(R.string.home_tab_network),
                collapseProgressProvider = collapseProgressProvider,
            )
        }

        item(key = "network_direct_link_bar") {
            NetworkDirectLinkBar(onClick = onOpenStreamDialog)
        }

        if (!isLoadingSources) {
            val hasRecentStreams = recentNetworkStreams.isNotEmpty()
            if (hasRecentStreams) {
                item(key = "network_recent_streams_header") {
                    NetworkSectionHeader(
                        title = stringResource(R.string.network_recent_streams_title),
                        topPadding = 12.dp,
                        actionText = stringResource(R.string.network_section_see_all),
                        onActionClick = onOpenHistory,
                    )
                }
                item(key = "network_recent_streams_card") {
                    RecentNetworkStreamsCarousel(
                        items = recentNetworkStreams,
                        onPlayItem = onPlayRecentStream,
                        onLongClickItem = { entry -> streamActionTarget = entry },
                    )
                }
            }

            val hasLocalSources = remoteSources.any { it.isLocalAddress }
            item(key = "network_servers_header") {
                NetworkSectionHeader(
                    title = stringResource(R.string.home_network_group),
                    topPadding = if (hasRecentStreams) 18.dp else 10.dp,
                    bottomPadding = 8.dp,
                    count = filteredSources.size,
                    badgeText = if (!isLanAvailable && hasLocalSources) {
                        stringResource(R.string.remote_status_lan_required)
                    } else {
                        null
                    },
                    trailingContent = if (filteredSources.isNotEmpty()) {
                        {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                NetworkSourcesSortPill(
                                    sortField = sortField,
                                    sortAscending = sortAscending,
                                    onSelectSortField = { field -> onSelectSortOrder(sortOrder.selectField(field)) },
                                    onToggleDirection = { onSelectSortOrder(sortOrder.toggleDirection()) },
                                )
                                AddServerPill(onClick = { onEditRemoteSource(null) })
                            }
                        }
                    } else {
                        null
                    },
                )
            }

            if (remoteSources.isEmpty()) {
                item(key = "network_servers_empty") {
                    NetworkProtocolEmptyCard(
                        onAddType = onAddRemoteSourceOfType,
                    )
                }
            } else {
                item(key = "network_servers_card") {
                    RemoteSourcesCard(
                        sources = filteredSources,
                        statuses = remoteConnectionStatuses,
                        testingSourceIds = testingSourceIds,
                        isLanAvailable = isLanAvailable,
                        selectedRemoteSourceId = selectedRemoteSourceId,
                        onOpen = onOpenRemoteSource,
                        onLongClick = { sourceActionTarget = it },
                    )
                }
            }
        }

        item(key = "network_bottom_spacer") {
            Spacer(Modifier.height(12.dp))
        }
    }
        }
    }
}

@Composable
private fun RemoteSourcesCard(
    sources: List<RemoteSource>,
    statuses: Map<String, RemoteConnectionStatus>,
    testingSourceIds: Set<String>,
    isLanAvailable: Boolean,
    selectedRemoteSourceId: String?,
    onOpen: (String) -> Unit,
    onLongClick: (RemoteSource) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        shape = RoundedCornerShape(16.dp),
        color = GyroColors.PanelCard,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            sources.forEachIndexed { index, source ->
                RemoteSourceGroupRow(
                    source = source,
                    status = statuses[source.id],
                    isTesting = source.id in testingSourceIds,
                    isLanAvailable = isLanAvailable,
                    isSelected = selectedRemoteSourceId == source.id,
                    onOpen = { onOpen(source.id) },
                    onLongClick = { onLongClick(source) },
                )
                if (index < sources.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 66.dp, end = 14.dp),
                        thickness = GyroDimens.HairlineBorder,
                        color = GyroColors.PanelDivider,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RemoteSourceGroupRow(
    source: RemoteSource,
    status: RemoteConnectionStatus?,
    isTesting: Boolean,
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
            .padding(start = 14.dp, end = 4.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(GyroColors.Primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = remoteSourceIcon(source.type),
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(20.dp),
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
                if (isTesting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 1.5.dp,
                        color = GyroColors.PrimaryLight,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(resolveStatusDotColor(status, needsLan)),
                    )
                }
            }
            val protocolLabel = stringResource(remoteSourceLabelRes(source.type))
            val compactAddress = remember(source) { formatCompactSourceAddress(source) }
            val subtitle = if (compactAddress.isNotBlank()) {
                "$protocolLabel · $compactAddress"
            } else {
                protocolLabel
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = GyroTypography.Subtitle,
                color = GyroColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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
                style = GyroTypography.Badge,
                color = GyroColors.TextSecondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(GyroColors.PanelCardElevated)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
            Spacer(Modifier.width(4.dp))
        }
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
        val isStandardPort = (source.useTls && source.port == 443) ||
            (!source.useTls && source.port == 80) ||
            source.port == source.type.defaultPort
        val hostPort = if (isStandardPort) source.host else "${source.host}:${source.port}"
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
private fun NetworkSourcesSortPill(
    sortField: NetworkSourceSortField,
    sortAscending: Boolean,
    onSelectSortField: (NetworkSourceSortField) -> Unit,
    onToggleDirection: () -> Unit,
) {
    var showSortMenu by remember { mutableStateOf(false) }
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
        )
    }
}

@Composable
private fun AddServerPill(
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        modifier = Modifier
            .defaultMinSize(minHeight = 34.dp)
            .expressivePress(interactionSource = interactionSource, pressedScale = 0.95f)
            .clip(RoundedCornerShape(10.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        shape = RoundedCornerShape(10.dp),
        color = GyroColors.Primary.copy(alpha = if (GyroColors.IsDark) 0.16f else 0.10f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = GyroIcons.Add,
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = stringResource(R.string.remote_add_source),
                style = GyroTypography.Caption,
                color = GyroColors.PrimaryLight,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}
