package dev.gyro.feature.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.MediaActionItem
import dev.gyro.core.designsystem.component.MediaFolderRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.VideoMediaItem

@Composable
fun HomePlaylistTab(
    favoritesState: FavoritesUiState,
    favoritesViewModel: FavoritesViewModel?,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onOpenUri: (Uri) -> Unit,
    onOpenRemoteSource: (String) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    onShowMessage: (String) -> Unit = {},
) {
    val context = LocalContext.current
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var showImportM3uDialog by remember { mutableStateOf(false) }
    var renameTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var actionTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    val importState = favoritesViewModel?.m3uImportState?.collectAsStateWithLifecycle()?.value
        ?: M3uImportUiState()

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        item(key = "playlist_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (favoritesState.stack.isEmpty()) {
                        stringResource(R.string.home_tab_playlist)
                    } else {
                        favoritesState.stack.last().title
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = GyroColors.TextPrimary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (favoritesState.stack.isEmpty() && favoritesViewModel != null) {
                        TextButton(
                            onClick = {
                                favoritesViewModel.clearM3uImportError()
                                showImportM3uDialog = true
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Icon(
                                imageVector = GyroIcons.Link,
                                contentDescription = stringResource(R.string.playlist_import_m3u),
                                tint = GyroColors.Primary,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.playlist_import_m3u),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = GyroColors.Primary,
                            )
                        }
                    }

                    TextButton(
                        onClick = { showCreatePlaylistDialog = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Icon(
                            imageVector = GyroIcons.Add,
                            contentDescription = stringResource(R.string.playlist_new),
                            tint = GyroColors.Primary,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.playlist_new),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = GyroColors.Primary,
                        )
                    }
                }
            }
        }

        if (favoritesState.children.isEmpty()) {
            item(key = "playlist_empty") {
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
                            imageVector = GyroIcons.PlaylistPlay,
                            contentDescription = null,
                            tint = GyroColors.TextSecondary.copy(alpha = 0.45f),
                            modifier = Modifier.size(52.dp),
                        )
                        Text(
                            text = stringResource(R.string.playlist_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = GyroColors.TextPrimary,
                        )
                        Text(
                            text = stringResource(R.string.playlist_empty_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = GyroColors.TextSecondary,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { showCreatePlaylistDialog = true },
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
                                    text = stringResource(R.string.playlist_new),
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            if (favoritesState.stack.isEmpty() && favoritesViewModel != null) {
                                OutlinedButton(
                                    onClick = {
                                        favoritesViewModel.clearM3uImportError()
                                        showImportM3uDialog = true
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.playlist_import_m3u),
                                        fontWeight = FontWeight.SemiBold,
                                        color = GyroColors.Primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            itemsIndexed(
                items = favoritesState.children,
                key = { _, node -> "playlist:${node.id}" },
            ) { index, node ->
                if (node.isFolder) {
                    MediaFolderRow(
                        name = node.title,
                        subtitle = "",
                        onClick = { favoritesViewModel?.navigateTo(node) },
                        onLongClick = { actionTargetNode = node },
                        showDivider = index < favoritesState.children.lastIndex,
                        leading = {
                            Icon(
                                imageVector = GyroIcons.PlaylistPlay,
                                contentDescription = null,
                                tint = GyroColors.Primary,
                                modifier = Modifier.size(26.dp),
                            )
                        },
                    )
                } else {
                    FavoriteItemRow(
                        node = node,
                        onClick = {
                            playFavoriteItem(
                                node = node,
                                onPlayVideo = onPlayVideo,
                                onOpenUri = onOpenUri,
                                onOpenRemoteBrowser = { sourceId, _ -> onOpenRemoteSource(sourceId) },
                                siblings = favoritesState.children,
                            )
                        },
                        onMoreClick = { actionTargetNode = node },
                        showDivider = index < favoritesState.children.lastIndex,
                    )
                }
            }
        }
    }

    if (showCreatePlaylistDialog) {
        NameInputDialog(
            title = stringResource(R.string.playlist_new),
            hint = stringResource(R.string.playlist_new_hint),
            onConfirm = { title ->
                showCreatePlaylistDialog = false
                favoritesViewModel?.createFolder(title)
            },
            onDismiss = { showCreatePlaylistDialog = false },
        )
    }

    renameTargetNode?.let { node ->
        NameInputDialog(
            title = stringResource(R.string.favorite_rename),
            hint = stringResource(R.string.favorite_new_folder_hint),
            initialText = node.title,
            onConfirm = { title ->
                renameTargetNode = null
                favoritesViewModel?.rename(node.id, title)
            },
            onDismiss = { renameTargetNode = null },
        )
    }

    actionTargetNode?.let { node ->
        MediaActionBottomSheet(
            title = node.title,
            subtitle = if (node.isFolder) stringResource(R.string.home_tab_playlist) else node.targetUri,
            actions = buildList {
                if (!node.isFolder) {
                    add(
                        MediaActionItem(
                            label = stringResource(
                                if (isDirectoryShortcut(node)) R.string.favorite_open_dir else R.string.action_play
                            ),
                            icon = if (isDirectoryShortcut(node)) GyroIcons.FolderOpen else GyroIcons.Play,
                            onClick = {
                                actionTargetNode = null
                                playFavoriteItem(
                                    node = node,
                                    onPlayVideo = onPlayVideo,
                                    onOpenUri = onOpenUri,
                                    onOpenRemoteBrowser = { sourceId, _ -> onOpenRemoteSource(sourceId) },
                                    siblings = favoritesState.children,
                                )
                            },
                        ),
                    )
                }
                add(
                    MediaActionItem(
                        label = stringResource(R.string.favorite_rename),
                        icon = GyroIcons.Edit,
                        onClick = {
                            actionTargetNode = null
                            renameTargetNode = node
                        },
                    ),
                )
                add(
                    MediaActionItem(
                        label = stringResource(R.string.action_delete),
                        icon = GyroIcons.Delete,
                        onClick = {
                            actionTargetNode = null
                            favoritesViewModel?.delete(node.id)
                        },
                        isDestructive = true,
                    ),
                )
            },
            onDismiss = { actionTargetNode = null },
        )
    }

    if (showImportM3uDialog && favoritesViewModel != null) {
        ImportM3uDialog(
            importState = importState,
            onImportUrl = { url, customTitle ->
                favoritesViewModel.importM3uFromUrl(url, customTitle) { result ->
                    showImportM3uDialog = false
                    onShowMessage(
                        context.getString(
                            R.string.playlist_import_success_fmt,
                            result.folderTitle,
                            result.itemCount,
                        )
                    )
                }
            },
            onImportUri = { uri, customTitle ->
                favoritesViewModel.importM3uFromUri(uri, customTitle) { result ->
                    showImportM3uDialog = false
                    onShowMessage(
                        context.getString(
                            R.string.playlist_import_success_fmt,
                            result.folderTitle,
                            result.itemCount,
                        )
                    )
                }
            },
            onDismiss = {
                if (!importState.isImporting) {
                    favoritesViewModel.clearM3uImportError()
                    showImportM3uDialog = false
                }
            },
        )
    }
}

@Composable
private fun ImportM3uDialog(
    importState: M3uImportUiState,
    onImportUrl: (url: String, title: String?) -> Unit,
    onImportUri: (uri: Uri, title: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var titleInput by remember { mutableStateOf("") }
    var urlInput by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    val invalidUrlMsg = stringResource(R.string.playlist_import_invalid_url)
    val emptyErrorMsg = stringResource(R.string.playlist_import_empty_error)

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            localError = null
            onImportUri(uri, titleInput.trim().ifEmpty { null })
        }
    }

    val displayedError = localError ?: importState.errorMessage?.let { raw ->
        if (raw == "EMPTY_PLAYLIST") emptyErrorMsg else raw
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GyroColors.SurfaceVariant,
        titleContentColor = GyroColors.TextPrimary,
        textContentColor = GyroColors.TextSecondary,
        shape = RoundedCornerShape(20.dp),
        title = {
            Text(
                text = stringResource(R.string.playlist_import_dialog_title),
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = titleInput,
                    onValueChange = { titleInput = it },
                    enabled = !importState.isImporting,
                    label = { Text(stringResource(R.string.playlist_import_name_label)) },
                    placeholder = {
                        Text(stringResource(R.string.playlist_import_name_hint), fontSize = 12.sp)
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = GyroColors.TextPrimary,
                        unfocusedTextColor = GyroColors.TextPrimary,
                        focusedBorderColor = GyroColors.Primary,
                        unfocusedBorderColor = GyroColors.PanelDivider,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it
                        localError = null
                    },
                    enabled = !importState.isImporting,
                    label = { Text(stringResource(R.string.playlist_import_url_label)) },
                    placeholder = {
                        Text(stringResource(R.string.playlist_import_url_hint), fontSize = 12.sp)
                    },
                    singleLine = true,
                    isError = displayedError != null,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = GyroColors.TextPrimary,
                        unfocusedTextColor = GyroColors.TextPrimary,
                        focusedBorderColor = GyroColors.Primary,
                        unfocusedBorderColor = GyroColors.PanelDivider,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedButton(
                    onClick = { filePicker.launch(arrayOf("*/*")) },
                    enabled = !importState.isImporting,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = GyroIcons.FolderOpen,
                        contentDescription = null,
                        tint = GyroColors.Primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.playlist_import_pick_file),
                        color = GyroColors.Primary,
                    )
                }

                if (importState.isImporting) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = GyroColors.Primary,
                        )
                        Text(
                            text = stringResource(R.string.playlist_importing),
                            fontSize = 12.sp,
                            color = GyroColors.TextSecondary,
                        )
                    }
                } else if (displayedError != null) {
                    Text(
                        text = displayedError,
                        fontSize = 12.sp,
                        color = GyroColors.Error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !importState.isImporting && urlInput.isNotBlank(),
                onClick = {
                    val trimmed = urlInput.trim()
                    if (trimmed.startsWith("http://", ignoreCase = true) ||
                        trimmed.startsWith("https://", ignoreCase = true)
                    ) {
                        localError = null
                        onImportUrl(trimmed, titleInput.trim().ifEmpty { null })
                    } else {
                        localError = invalidUrlMsg
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = GyroColors.Primary,
                    contentColor = Color.White,
                ),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text(stringResource(R.string.playlist_import_submit))
            }
        },
        dismissButton = {
            TextButton(
                enabled = !importState.isImporting,
                onClick = onDismiss,
            ) {
                Text(stringResource(R.string.action_cancel), color = GyroColors.TextSecondary)
            }
        },
    )
}
