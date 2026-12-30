package dev.gyro.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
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
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroNavigationRow
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.settings.GyroSwitchRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography

@Composable
internal fun BrowserMenuSheet(
    currentUrl: String,
    isLoading: Boolean,
    isDesktopMode: Boolean,
    canCreateTab: Boolean,
    sniffedCount: Int,
    onRefreshOrStop: () -> Unit,
    onCopyUrl: () -> Unit,
    onShare: () -> Unit,
    onOpenExternal: () -> Unit,
    onToggleDesktopMode: () -> Unit,
    onNewTab: () -> Unit,
    onOpenHistory: (() -> Unit)?,
    onClearSniffed: () -> Unit,
    onExitBrowser: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val domain = formatDisplayDomain(currentUrl).takeIf { it.isNotBlank() }
    GyroBottomSheet(
        title = stringResource(R.string.browser_title),
        subtitle = domain,
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        BrowserMenuSheetContent(
            currentUrl = currentUrl,
            isLoading = isLoading,
            isDesktopMode = isDesktopMode,
            canCreateTab = canCreateTab,
            sniffedCount = sniffedCount,
            onRefreshOrStop = onRefreshOrStop,
            onCopyUrl = onCopyUrl,
            onShare = onShare,
            onOpenExternal = onOpenExternal,
            onToggleDesktopMode = onToggleDesktopMode,
            onNewTab = onNewTab,
            onOpenHistory = onOpenHistory,
            onClearSniffed = onClearSniffed,
            onExitBrowser = onExitBrowser,
        )
    }
}

@Composable
internal fun BrowserMenuSheetContent(
    currentUrl: String,
    isLoading: Boolean,
    isDesktopMode: Boolean,
    canCreateTab: Boolean,
    sniffedCount: Int,
    onRefreshOrStop: () -> Unit,
    onCopyUrl: () -> Unit,
    onShare: () -> Unit,
    onOpenExternal: () -> Unit,
    onToggleDesktopMode: () -> Unit,
    onNewTab: () -> Unit,
    onOpenHistory: (() -> Unit)?,
    onClearSniffed: () -> Unit,
    onExitBrowser: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasUrl = currentUrl.isNotBlank()
    val hasHttpUrl = isHttpUrl(currentUrl)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 4 quick icon tiles at top (Alook / Chrome / Via mobile menu pattern).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MenuQuickActionTile(
                icon = if (isLoading) GyroIcons.Close else GyroIcons.Refresh,
                label = stringResource(if (isLoading) R.string.browser_stop else R.string.browser_refresh),
                enabled = hasUrl,
                onClick = onRefreshOrStop,
                modifier = Modifier.weight(1f),
            )
            MenuQuickActionTile(
                icon = GyroIcons.ContentCopy,
                label = stringResource(R.string.action_copy_link),
                enabled = hasUrl,
                onClick = onCopyUrl,
                modifier = Modifier.weight(1f),
            )
            MenuQuickActionTile(
                icon = GyroIcons.Share,
                label = stringResource(R.string.browser_share),
                enabled = hasUrl,
                onClick = onShare,
                modifier = Modifier.weight(1f),
            )
            MenuQuickActionTile(
                icon = GyroIcons.OpenInNew,
                label = stringResource(R.string.browser_open_external),
                enabled = hasHttpUrl,
                onClick = onOpenExternal,
                modifier = Modifier.weight(1f),
            )
        }

        GyroSettingsGroup {
            GyroSwitchRow(
                title = stringResource(R.string.browser_desktop_mode),
                subtitle = stringResource(R.string.browser_desktop_mode_desc),
                icon = GyroIcons.FitScreen,
                checked = isDesktopMode,
                onCheckedChange = { onToggleDesktopMode() },
            )
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroNavigationRow(
                title = stringResource(R.string.browser_new_tab),
                icon = GyroIcons.Add,
                enabled = canCreateTab,
                showChevron = false,
                onClick = onNewTab,
            )
            if (onOpenHistory != null) {
                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                GyroNavigationRow(
                    title = stringResource(R.string.browser_open_history),
                    icon = GyroIcons.History,
                    onClick = onOpenHistory,
                )
            }
            if (sniffedCount > 0) {
                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                GyroNavigationRow(
                    title = stringResource(R.string.browser_sniffer_clear),
                    icon = GyroIcons.Delete,
                    value = sniffedCount.toString(),
                    showChevron = false,
                    onClick = onClearSniffed,
                )
            }
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroNavigationRow(
                title = stringResource(R.string.browser_exit),
                icon = GyroIcons.Back,
                showChevron = false,
                onClick = onExitBrowser,
            )
        }
    }
}

@Composable
private fun MenuQuickActionTile(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.40f)
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = GyroColors.PanelCard,
        border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 72.dp)
                .padding(horizontal = 6.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(GyroColors.PanelCardElevated),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = GyroColors.TextPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = label,
                style = GyroTypography.Caption,
                color = GyroColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}
