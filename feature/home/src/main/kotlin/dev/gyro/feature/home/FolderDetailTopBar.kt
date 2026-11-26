package dev.gyro.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography

@Composable
fun FolderDetailTopBar(
    isSearching: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onToggleSearch: (Boolean) -> Unit,
    displayTitle: String,
    totalCount: Int,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    showSubtitleGrantAction: Boolean = false,
    onRequestSubtitleGrant: () -> Unit = {},
) {
    if (isSearching) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GyroFloatingTopBarActionButton(
                onClick = { onToggleSearch(false) },
                icon = GyroIcons.Back,
                contentDescription = stringResource(R.string.cd_close_search),
            )
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp),
                shape = RoundedCornerShape(21.dp),
                color = if (GyroColors.IsDark) GyroColors.SurfaceVariant else Color.White,
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.home_search_hint),
                            color = GyroColors.TextMuted,
                            fontSize = 14.sp,
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        focusedTextColor = GyroColors.TextPrimary,
                        unfocusedTextColor = GyroColors.TextPrimary,
                    ),
                    singleLine = true,
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchQueryChange("") }) {
                                Icon(
                                    GyroIcons.Close,
                                    contentDescription = stringResource(R.string.action_clear),
                                    tint = GyroColors.TextSecondary,
                                )
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    } else {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GyroFloatingTopBarActionButton(
                    onClick = onBack,
                    icon = GyroIcons.Back,
                    contentDescription = stringResource(R.string.action_back),
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayTitle,
                        style = GyroTypography.TopBarTitle,
                        color = GyroColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (totalCount > 0) {
                        Text(
                            text = pluralStringResource(R.plurals.home_video_count, totalCount, totalCount),
                            style = GyroTypography.Caption,
                            color = GyroColors.TextSecondary,
                            maxLines = 1,
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (showSubtitleGrantAction) {
                    GyroFloatingTopBarActionButton(
                        onClick = onRequestSubtitleGrant,
                        icon = GyroIcons.SubtitlesOutline,
                        contentDescription = stringResource(R.string.subtitle_auto_match_grant_title),
                    )
                }
                GyroFloatingTopBarActionButton(
                    onClick = { onToggleSearch(true) },
                    icon = GyroIcons.Search,
                    contentDescription = stringResource(R.string.action_search),
                )
            }
        }
    }
}
