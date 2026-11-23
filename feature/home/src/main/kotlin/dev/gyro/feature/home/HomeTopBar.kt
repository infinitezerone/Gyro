package dev.gyro.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroCircleActionButton
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors

@Composable
fun HomeTopBar(
    currentTab: HomeTab,
    isInPlaylistFolder: Boolean,
    playlistFolderTitle: String?,
    onPlaylistBack: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenAllVideos: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (isInPlaylistFolder) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GyroCircleActionButton(
                    onClick = onPlaylistBack,
                    icon = GyroIcons.Back,
                    contentDescription = stringResource(R.string.action_back),
                    size = 40.dp,
                    iconSize = 20.dp,
                    containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else Color.White,
                    contentColor = GyroColors.TextPrimary,
                    border = null,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = playlistFolderTitle.orEmpty(),
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = GyroColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            Spacer(Modifier.width(8.dp))
        } else {
            Text(
                text = when (currentTab) {
                    HomeTab.LOCAL -> stringResource(R.string.home_tab_local)
                    HomeTab.NETWORK -> stringResource(R.string.home_tab_network)
                    HomeTab.PLAYLIST -> stringResource(R.string.home_tab_playlist)
                },
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = GyroColors.TextPrimary,
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!isInPlaylistFolder) {
                GyroCircleActionButton(
                    onClick = onOpenHistory,
                    icon = GyroIcons.History,
                    contentDescription = stringResource(R.string.home_history_title),
                    size = 40.dp,
                    iconSize = 20.dp,
                    containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else Color.White,
                    contentColor = GyroColors.TextPrimary,
                    border = null,
                )
            }
            if (currentTab == HomeTab.LOCAL) {
                GyroCircleActionButton(
                    onClick = onOpenAllVideos,
                    icon = GyroIcons.Search,
                    contentDescription = stringResource(R.string.action_search),
                    size = 40.dp,
                    iconSize = 20.dp,
                    containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else Color.White,
                    contentColor = GyroColors.TextPrimary,
                    border = null,
                )
            }
            GyroCircleActionButton(
                onClick = onOpenSettings,
                icon = GyroIcons.Settings,
                contentDescription = stringResource(R.string.cd_settings),
                size = 40.dp,
                iconSize = 20.dp,
                containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else Color.White,
                contentColor = GyroColors.TextPrimary,
                border = null,
            )
        }
    }
}
