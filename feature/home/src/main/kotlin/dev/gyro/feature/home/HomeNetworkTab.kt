package dev.gyro.feature.home

import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.MediaActionItem
import dev.gyro.core.designsystem.component.MediaFolderRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType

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
    onAddFavorite: (String, String, String?) -> Unit,
    onAddFavoriteToNewFolder: (String, String, String) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    onPlayNetworkStreamWithHeaders: (Uri, Map<String, String>) -> Unit = { uri, _ -> onPlayNetworkStream(uri) },
) {
    var showStreamDialog by remember { mutableStateOf(false) }
    var sourceActionTarget by remember { mutableStateOf<RemoteSource?>(null) }
    var sourceDeleteTarget by remember { mutableStateOf<RemoteSource?>(null) }
    var favoriteRequest by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showFavoritePicker by remember { mutableStateOf(false) }
    var showFavoriteNewFolderDialog by remember { mutableStateOf(false) }

    val requestFavorite: (String, String) -> Unit = { uri, title ->
        if (favoriteFolders.isEmpty()) {
            onAddFavorite(uri, title, null)
        } else {
            favoriteRequest = uri to title
            showFavoritePicker = true
        }
    }

    sourceActionTarget?.let { source ->
        MediaActionBottomSheet(
            title = source.name.ifBlank { source.host },
            subtitle = source.rootLabel,
            actions = listOf(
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
        AlertDialog(
            onDismissRequest = { sourceDeleteTarget = null },
            title = { Text(stringResource(R.string.remote_delete_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.remote_delete_confirm_message,
                        source.name.ifBlank { source.host },
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        sourceDeleteTarget = null
                        onDeleteRemoteSource(source.id)
                    }
                ) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { sourceDeleteTarget = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showStreamDialog) {
        OpenNetworkStreamDialog(
            recentStreams = history.filter { it.isNetworkStream },
            onPlayStream = onPlayNetworkStream,
            onPlayStreamWithHeaders = onPlayNetworkStreamWithHeaders,
            onPlayExistingStream = onPlayExistingStream,
            onDeleteStream = { onDeletePlaybackRecord(it.toString()) },
            onDismissRequest = { showStreamDialog = false },
            onAddFavorite = { uri, title -> requestFavorite(uri, title) },
        )
    }

    if (showFavoritePicker) {
        val request = favoriteRequest
        GyroOptionBottomSheet(
            title = stringResource(R.string.favorite_pick_target_title),
            options = buildList {
                add(GyroOptionItem(title = stringResource(R.string.favorite_title), selected = true))
                favoriteFolders.forEach { folder ->
                    add(GyroOptionItem(title = folder.title))
                }
                add(GyroOptionItem(title = "＋ " + stringResource(R.string.favorite_new_folder)))
            },
            onSelect = { index ->
                showFavoritePicker = false
                if (request != null) {
                    when {
                        index < 1 + favoriteFolders.size ->
                            onAddFavorite(
                                request.first,
                                request.second,
                                if (index == 0) null else favoriteFolders[index - 1].id,
                            )
                        else -> showFavoriteNewFolderDialog = true
                    }
                }
            },
            onDismiss = { showFavoritePicker = false },
        )
    }

    if (showFavoriteNewFolderDialog) {
        NameInputDialog(
            title = stringResource(R.string.favorite_new_folder),
            hint = stringResource(R.string.favorite_new_folder_hint),
            onConfirm = { folderName ->
                showFavoriteNewFolderDialog = false
                val request = favoriteRequest
                favoriteRequest = null
                if (request != null) {
                    onAddFavoriteToNewFolder(request.first, request.second, folderName)
                }
            },
            onDismiss = { showFavoriteNewFolderDialog = false },
        )
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        item(key = "network_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.home_network_group),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = GyroColors.TextPrimary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = { showStreamDialog = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Icon(
                            imageVector = GyroIcons.Link,
                            contentDescription = stringResource(R.string.action_open_network_stream),
                            tint = GyroColors.Primary,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.action_open_network_stream),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = GyroColors.Primary,
                        )
                    }

                    TextButton(
                        onClick = { onEditRemoteSource(null) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Icon(
                            imageVector = GyroIcons.Add,
                            contentDescription = stringResource(R.string.remote_add_source),
                            tint = GyroColors.Primary,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.remote_add_source),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = GyroColors.Primary,
                        )
                    }
                }
            }
        }

        if (remoteSources.isEmpty()) {
            item(key = "network_empty") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = GyroIcons.Globe,
                            contentDescription = null,
                            tint = GyroColors.TextSecondary.copy(alpha = 0.45f),
                            modifier = Modifier.size(52.dp),
                        )
                        Text(
                            text = stringResource(R.string.remote_sources_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = GyroColors.TextPrimary,
                        )
                        Text(
                            text = stringResource(R.string.remote_sources_empty_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = GyroColors.TextSecondary,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                        Button(
                            onClick = { onEditRemoteSource(null) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = GyroColors.Primary,
                                contentColor = if (GyroColors.IsDark) Color(0xFF1E085A) else Color.White,
                            ),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(
                                imageVector = GyroIcons.Add,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.remote_add_source),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        } else {
            itemsIndexed(
                items = remoteSources,
                key = { _, source -> "source:${source.id}" },
            ) { index, source ->
                RemoteSourceRow(
                    source = source,
                    onOpen = { onOpenRemoteSource(source.id) },
                    onLongClick = { sourceActionTarget = source },
                    showDivider = index < remoteSources.lastIndex,
                )
            }
        }
    }
}

@Composable
private fun RemoteSourceRow(
    source: RemoteSource,
    onOpen: () -> Unit,
    onLongClick: () -> Unit,
    showDivider: Boolean,
) {
    MediaFolderRow(
        name = source.name.ifBlank { source.host },
        subtitle = source.rootLabel,
        onClick = onOpen,
        onLongClick = onLongClick,
        showDivider = showDivider,
        leading = {
            Icon(
                imageVector = if (source.type == RemoteSourceType.SMB) GyroIcons.FolderOpen else GyroIcons.Globe,
                contentDescription = null,
                tint = GyroColors.Primary,
                modifier = Modifier.size(26.dp),
            )
        },
        trailing = {
            Text(
                text = when (source.type) {
                    RemoteSourceType.SMB -> stringResource(R.string.remote_type_smb)
                    RemoteSourceType.WEBDAV -> stringResource(R.string.remote_type_webdav)
                },
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = GyroColors.Primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(GyroColors.Primary.copy(alpha = 0.12f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        },
    )
}
