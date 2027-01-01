package dev.gyro.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroButtonStyle
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.BrowserTabSummary
import dev.gyro.core.ui.component.browser.BrowserFavicon

@Composable
internal fun BrowserTabsSheet(
    tabs: List<BrowserTabSummary>,
    activeTabId: String?,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onCloseAllTabs: () -> Unit,
    onNewTab: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GyroBottomSheet(
        title = stringResource(R.string.browser_tabs),
        subtitle = stringResource(R.string.browser_tabs_count_fmt, tabs.size),
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        BrowserTabsSheetContent(
            tabs = tabs,
            activeTabId = activeTabId,
            onSelectTab = onSelectTab,
            onCloseTab = onCloseTab,
            onCloseAllTabs = onCloseAllTabs,
            onNewTab = onNewTab,
        )
    }
}

@Composable
internal fun BrowserTabsSheetContent(
    tabs: List<BrowserTabSummary>,
    activeTabId: String?,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onCloseAllTabs: () -> Unit,
    onNewTab: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 420.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(
                items = tabs.chunked(2),
                key = { row -> row.joinToString("-") { it.id } },
            ) { rowTabs ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowTabs.forEach { tab ->
                        BrowserTabGridCard(
                            tab = tab,
                            isActive = tab.id == activeTabId,
                            onClick = { onSelectTab(tab.id) },
                            onClose = { onCloseTab(tab.id) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (rowTabs.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (tabs.size > 1) {
                GyroButton(
                    text = stringResource(R.string.browser_close_all_tabs),
                    onClick = onCloseAllTabs,
                    style = GyroButtonStyle.Destructive,
                    height = 44.dp,
                )
            }
            GyroButton(
                text = stringResource(R.string.browser_new_tab),
                onClick = onNewTab,
                icon = GyroIcons.Add,
                enabled = tabs.size < BrowserTabPool.MAX_TABS,
                height = 44.dp,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BrowserTabGridCard(
    tab: BrowserTabSummary,
    isActive: Boolean,
    onClick: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val borderColor = if (isActive) GyroColors.Primary else GyroColors.PanelBorder
    val containerColor = if (isActive) {
        GyroColors.Primary.copy(alpha = 0.10f)
    } else {
        GyroColors.PanelCard
    }
    val domain = formatDisplayDomain(tab.url)
    val displayTitle = tab.title.ifBlank {
        domain.ifBlank { stringResource(R.string.browser_new_tab) }
    }

    Surface(
        modifier = modifier
            .height(126.dp)
            .clip(GyroShapes.Card)
            .clickable(onClick = onClick),
        shape = GyroShapes.Card,
        color = containerColor,
        border = BorderStroke(
            width = if (isActive) 1.5.dp else GyroDimens.HairlineBorder,
            color = borderColor,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    BrowserFavicon(
                        host = domain,
                        size = 28.dp,
                    )
                    if (tab.isDesktopMode) {
                        Box(
                            modifier = Modifier
                                .clip(GyroShapes.Badge)
                                .background(GyroColors.PanelTrack)
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "PC",
                                style = GyroTypography.Badge,
                                color = GyroColors.TextSecondary,
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = GyroIcons.Close,
                        contentDescription = stringResource(R.string.browser_close_tab),
                        tint = GyroColors.TextSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 4.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = displayTitle,
                    style = GyroTypography.RowTitle,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                    color = GyroColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = domain.ifBlank { stringResource(R.string.browser_title) },
                        style = GyroTypography.Caption,
                        color = GyroColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (tab.sniffedCount > 0) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(GyroColors.Primary)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = GyroIcons.Radar,
                                contentDescription = null,
                                tint = GyroColors.OnPrimary,
                                modifier = Modifier.size(10.dp),
                            )
                            Text(
                                text = if (tab.sniffedCount > 99) "99+" else tab.sniffedCount.toString(),
                                style = GyroTypography.Badge,
                                color = GyroColors.OnPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}
