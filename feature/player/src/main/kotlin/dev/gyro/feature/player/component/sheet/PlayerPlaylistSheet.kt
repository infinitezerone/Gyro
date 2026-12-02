package dev.gyro.feature.player.component.sheet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroPillButton
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.feature.player.component.sheet.panels.ChaptersPanelContent
import dev.gyro.feature.player.component.sheet.panels.PlaylistPanelContent
import dev.gyro.core.designsystem.icon.GyroIcons

/**
 * 独立的播放列表与选集抽屉 (PlayerPlaylistSheet)
 *
 * 专注播放内容导航（选集/连播/章节），彻底与参数设置大厅解耦。
 */
@Composable
fun PlayerPlaylistSheet(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    nav: SheetNavState,
    isLandscape: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    onBindVisibleHeightProvider: (() -> Float) -> Unit = {},
    onUnbindVisibleHeightProvider: (() -> Float) -> Unit = {},
    onHidden: () -> Unit = {}
) {
    // 播放列表为空时自动落到章节页；两个 pill 属于同一层，用 replace 切换，不产生返回栈。
    LaunchedEffect(state.playlist.size, state.chapters.size) {
        if (nav.current == PlayerSheetRoute.PLAYLIST && state.playlist.isEmpty()) {
            nav.replace(PlayerSheetRoute.CHAPTERS)
        }
    }

    AnchoredSheetScaffold(
        visible = visible,
        isLandscape = isLandscape,
        heightFraction = 0.65f,
        onBindVisibleHeightProvider = onBindVisibleHeightProvider,
        onUnbindVisibleHeightProvider = onUnbindVisibleHeightProvider,
        onDismiss = onDismiss,
        onHidden = onHidden,
        modifier = modifier,
    ) {
        PlaylistSheetContent(
            state = state,
            callbacks = callbacks,
            selectedTab = nav.current,
            onSelectTab = nav::replace,
            onDismiss = onDismiss
        )
    }
}

@Composable
private fun PlaylistSheetContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    selectedTab: PlayerSheetRoute,
    onSelectTab: (PlayerSheetRoute) -> Unit,
    onDismiss: () -> Unit
) {
    var isEditingQueue by remember { mutableStateOf(false) }
    LaunchedEffect(selectedTab, state.playlist.size) {
        if (selectedTab != PlayerSheetRoute.PLAYLIST || state.playlist.size <= 1) {
            isEditingQueue = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
    ) {
        PlaylistSheetHeader(
            state = state,
            selectedTab = selectedTab,
            canEditQueue = selectedTab == PlayerSheetRoute.PLAYLIST && state.playlist.size > 1,
            isEditingQueue = isEditingQueue,
            onToggleEditQueue = { isEditingQueue = !isEditingQueue },
            onSelectTab = onSelectTab,
            onDismiss = onDismiss
        )

        Spacer(modifier = Modifier.height(4.dp))

        // 选集 / 章节内容区域
        Box(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
            if (selectedTab == PlayerSheetRoute.CHAPTERS) {
                ChaptersPanelContent(state, callbacks)
            } else {
                PlaylistPanelContent(state, callbacks, isEditing = isEditingQueue)
            }
        }
    }
}

@Composable
private fun PlaylistSheetHeader(
    state: PlayerSheetUiState,
    selectedTab: PlayerSheetRoute,
    canEditQueue: Boolean,
    isEditingQueue: Boolean,
    onToggleEditQueue: () -> Unit,
    onSelectTab: (PlayerSheetRoute) -> Unit,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val playlistTitle = if (state.playlist.isNotEmpty()) {
                "${stringResource(R.string.sheet_tab_playlist)} (${state.playlist.size})"
            } else {
                stringResource(R.string.sheet_tab_playlist)
            }

            GyroPillButton(
                text = playlistTitle,
                onClick = { onSelectTab(PlayerSheetRoute.PLAYLIST) },
                containerColor = if (selectedTab == PlayerSheetRoute.PLAYLIST) {
                    GyroColors.Primary.copy(alpha = 0.22f)
                } else {
                    GyroColors.PanelCardElevated
                },
                contentColor = if (selectedTab == PlayerSheetRoute.PLAYLIST) {
                    GyroColors.Primary
                } else {
                    GyroColors.TextPrimary
                }
            )

            if (state.chapters.isNotEmpty()) {
                GyroPillButton(
                    text = "${stringResource(R.string.sheet_tab_chapters)} (${state.chapters.size})",
                    onClick = { onSelectTab(PlayerSheetRoute.CHAPTERS) },
                    containerColor = if (selectedTab == PlayerSheetRoute.CHAPTERS) {
                        GyroColors.Primary.copy(alpha = 0.22f)
                    } else {
                        GyroColors.PanelCardElevated
                    },
                    contentColor = if (selectedTab == PlayerSheetRoute.CHAPTERS) {
                        GyroColors.Primary
                    } else {
                        GyroColors.TextPrimary
                    }
                )
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (canEditQueue) {
                GyroPillButton(
                    text = stringResource(
                        if (isEditingQueue) R.string.playlist_edit_done else R.string.playlist_edit
                    ),
                    onClick = onToggleEditQueue,
                    containerColor = if (isEditingQueue) {
                        GyroColors.Primary.copy(alpha = 0.22f)
                    } else {
                        GyroColors.PanelCardElevated
                    },
                    contentColor = if (isEditingQueue) {
                        GyroColors.Primary
                    } else {
                        GyroColors.TextPrimary
                    }
                )
            }

            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = GyroIcons.Close,
                    contentDescription = stringResource(R.string.action_cancel),
                    tint = GyroColors.TextSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
