package dev.gyro.feature.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography

@Composable
internal fun BrowserMenuSheet(
    currentUrl: String,
    isDesktopMode: Boolean,
    isBookmarked: Boolean,
    onGoHome: () -> Unit,
    onToggleBookmark: () -> Unit,
    onOpenHistory: (() -> Unit)?,
    onFindInPage: () -> Unit,
    onToggleDesktopMode: () -> Unit,
    onShare: () -> Unit,
    onOpenSettings: () -> Unit,
    onExitBrowser: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GyroBottomSheet(
        title = "",
        subtitle = null,
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        BrowserMenuSheetContent(
            currentUrl = currentUrl,
            isDesktopMode = isDesktopMode,
            isBookmarked = isBookmarked,
            onGoHome = onGoHome,
            onToggleBookmark = onToggleBookmark,
            onOpenHistory = onOpenHistory,
            onFindInPage = onFindInPage,
            onToggleDesktopMode = onToggleDesktopMode,
            onShare = onShare,
            onOpenSettings = onOpenSettings,
            onExitBrowser = onExitBrowser,
        )
    }
}

@Composable
internal fun BrowserMenuSheetContent(
    currentUrl: String,
    isDesktopMode: Boolean,
    isBookmarked: Boolean,
    onGoHome: () -> Unit,
    onToggleBookmark: () -> Unit,
    onOpenHistory: (() -> Unit)?,
    onFindInPage: () -> Unit,
    onToggleDesktopMode: () -> Unit,
    onShare: () -> Unit,
    onOpenSettings: () -> Unit,
    onExitBrowser: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasUrl = currentUrl.isNotBlank()
    val hasHttpUrl = isHttpUrl(currentUrl)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Row 1: Home, Bookmark, History, Desktop Mode
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MenuActionTile(
                icon = GyroIcons.Home,
                label = stringResource(R.string.browser_home),
                enabled = hasUrl,
                onClick = onGoHome,
                modifier = Modifier.weight(1f),
            )
            MenuActionTile(
                icon = GyroIcons.Star,
                label = stringResource(
                    if (isBookmarked) R.string.browser_menu_bookmarked else R.string.browser_bookmark_add,
                ),
                enabled = hasHttpUrl,
                active = isBookmarked,
                onClick = onToggleBookmark,
                modifier = Modifier.weight(1f),
            )
            MenuActionTile(
                icon = GyroIcons.History,
                label = stringResource(R.string.browser_open_history),
                enabled = onOpenHistory != null,
                onClick = { onOpenHistory?.invoke() },
                modifier = Modifier.weight(1f),
            )
            MenuActionTile(
                icon = GyroIcons.DesktopWindows,
                label = stringResource(R.string.browser_menu_desktop),
                enabled = true,
                active = isDesktopMode,
                onClick = onToggleDesktopMode,
                modifier = Modifier.weight(1f),
            )
        }

        // Row 2: Find, Share, Settings, Exit
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MenuActionTile(
                icon = GyroIcons.Search,
                label = stringResource(R.string.browser_find_in_page),
                enabled = hasUrl,
                onClick = onFindInPage,
                modifier = Modifier.weight(1f),
            )
            MenuActionTile(
                icon = GyroIcons.Share,
                label = stringResource(R.string.browser_share),
                enabled = hasUrl,
                onClick = onShare,
                modifier = Modifier.weight(1f),
            )
            MenuActionTile(
                icon = GyroIcons.Settings,
                label = stringResource(R.string.browser_menu_settings),
                enabled = true,
                onClick = onOpenSettings,
                modifier = Modifier.weight(1f),
            )
            MenuActionTile(
                icon = GyroIcons.Close,
                label = stringResource(R.string.browser_menu_exit),
                enabled = true,
                onClick = onExitBrowser,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MenuActionTile(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
) {
    val iconBgColor = if (active) {
        GyroColors.Primary.copy(alpha = 0.16f)
    } else {
        GyroColors.PanelCardElevated
    }
    val iconTint = if (active) GyroColors.PrimaryLight else GyroColors.TextPrimary
    val textColor = if (active) GyroColors.PrimaryLight else GyroColors.TextSecondary

    Column(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.38f)
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(iconBgColor),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = label,
            style = GyroTypography.Caption,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
