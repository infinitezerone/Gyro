package dev.gyro.feature.home

import android.net.Uri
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
) {
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var renameTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var actionTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }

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
                                playFavoriteItem(node, onPlayVideo, onOpenUri) { sourceId, _ ->
                                    onOpenRemoteSource(sourceId)
                                }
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
}
