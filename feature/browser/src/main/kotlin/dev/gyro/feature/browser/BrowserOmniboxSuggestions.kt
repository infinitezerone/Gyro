package dev.gyro.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.ui.component.browser.BrowserFavicon

@Composable
internal fun BrowserOmniboxSuggestionsPanel(
    query: String,
    clipboardText: String?,
    recentVisits: List<BrowserHistoryEntry>,
    onSubmitQuery: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenHistory: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onOpenClipboardUrl: (String) -> Unit = onOpenUrl,
) {
    val cleanQuery = query.trim()
    val cleanClipboard = clipboardText?.trim()?.takeIf { it.isNotEmpty() }
    val filteredVisits = remember(cleanQuery, recentVisits) {
        if (cleanQuery.isEmpty()) {
            recentVisits
        } else {
            recentVisits.filter { entry ->
                entry.title.contains(cleanQuery, ignoreCase = true) ||
                    entry.host.contains(cleanQuery, ignoreCase = true) ||
                    entry.url.contains(cleanQuery, ignoreCase = true)
            }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(GyroColors.Background)
            .windowInsetsPadding(
                WindowInsets.safeDrawing
                    .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                    .union(WindowInsets.ime),
            ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (cleanClipboard != null && cleanClipboard != cleanQuery) {
            item(key = "paste-and-go") {
                ClipboardSuggestionCard(
                    text = cleanClipboard,
                    onClick = { onOpenClipboardUrl(cleanClipboard) },
                )
            }
        }

        if (cleanQuery.isNotEmpty()) {
            item(key = "submit-query") {
                DirectQueryRow(
                    query = cleanQuery,
                    onClick = onSubmitQuery,
                )
            }
        }

        if (filteredVisits.isNotEmpty()) {
            item(key = "history-header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.browser_start_recent_title),
                        style = GyroTypography.SectionHeader,
                        color = GyroColors.TextSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    if (cleanQuery.isEmpty() && onOpenHistory != null) {
                        Text(
                            text = stringResource(R.string.browser_open_history),
                            style = GyroTypography.Caption,
                            color = GyroColors.PrimaryLight,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(onClick = onOpenHistory)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            item(key = "history-group") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = GyroShapes.Card,
                    color = GyroColors.PanelCard,
                    border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        filteredVisits.forEachIndexed { index, entry ->
                            if (index > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 58.dp),
                                    thickness = GyroDimens.HairlineBorder,
                                    color = GyroColors.PanelDivider,
                                )
                            }
                            SuggestionVisitRow(
                                entry = entry,
                                onClick = { onOpenUrl(entry.url) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClipboardSuggestionCard(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(GyroShapes.Card)
            .clickable(onClick = onClick),
        shape = GyroShapes.Card,
        color = GyroColors.PanelCard,
        border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(GyroColors.Primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.ContentCopy,
                    contentDescription = null,
                    tint = GyroColors.PrimaryLight,
                    modifier = Modifier.size(16.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.browser_paste_and_go),
                    style = GyroTypography.RowTitle,
                    color = GyroColors.TextPrimary,
                    maxLines = 1,
                )
                Text(
                    text = text,
                    style = GyroTypography.Caption,
                    color = GyroColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = GyroIcons.ChevronRight,
                contentDescription = null,
                tint = GyroColors.TextMuted,
                modifier = Modifier.size(GyroDimens.Chevron),
            )
        }
    }
}

@Composable
private fun DirectQueryRow(
    query: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val looksDirectUrl = extractClipboardUrl(query) != null
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(GyroShapes.Card)
            .clickable(onClick = onClick),
        shape = GyroShapes.Card,
        color = GyroColors.Primary.copy(alpha = 0.10f),
        border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.Primary.copy(alpha = 0.30f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = if (looksDirectUrl) GyroIcons.Globe else GyroIcons.Search,
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = query,
                style = GyroTypography.RowTitle,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = GyroIcons.ChevronRight,
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(GyroDimens.Chevron),
            )
        }
    }
}

@Composable
private fun SuggestionVisitRow(
    entry: BrowserHistoryEntry,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val domain = entry.host.ifBlank { formatDisplayDomain(entry.url) }.removePrefix("www.")
    val title = entry.title.ifBlank { domain.ifBlank { entry.url } }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BrowserFavicon(
            host = domain,
            size = 32.dp,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = GyroTypography.RowTitle,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (domain.isNotEmpty()) {
                Text(
                    text = domain,
                    style = GyroTypography.Caption,
                    color = GyroColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
