package dev.gyro.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.media.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.media.MediaActionItem
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.BrowserHistoryEntry
import java.util.Locale
import kotlin.math.absoluteValue

internal data class BrowserBookmarkItem(
    val url: String,
    val title: String,
    val host: String,
)

@Composable
internal fun BrowserStartPage(
    recentVisits: List<BrowserHistoryEntry>,
    onFocusOmnibox: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenHistory: (() -> Unit)?,
    modifier: Modifier = Modifier,
    bookmarks: List<BrowserBookmarkItem> = emptyList(),
    onDeleteBookmark: ((String) -> Unit)? = null,
) {
    var pendingBookmarkAction by remember { mutableStateOf<BrowserBookmarkItem?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(GyroColors.Background)
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            ),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(modifier = Modifier.height(28.dp))
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(GyroColors.Primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.GlobeFilled,
                    contentDescription = null,
                    tint = GyroColors.PrimaryLight,
                    modifier = Modifier.size(30.dp),
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.browser_title),
                style = GyroTypography.DisplayTitle,
                color = GyroColors.TextPrimary,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.browser_start_subtitle),
                style = GyroTypography.Body,
                color = GyroColors.TextSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(22.dp))

            // Large tappable search/URL pill mirroring mobile Chrome / Safari start pages.
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onFocusOmnibox),
                shape = CircleShape,
                color = GyroColors.PanelCardElevated,
                border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = GyroIcons.Search,
                        contentDescription = null,
                        tint = GyroColors.PrimaryLight,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.browser_url_hint),
                        style = GyroTypography.Body,
                        color = GyroColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Spacer(modifier = Modifier.height(30.dp))

            if (bookmarks.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.browser_bookmarks_title),
                        style = GyroTypography.SectionHeader,
                        color = GyroColors.TextSecondary,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    bookmarks.chunked(2).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            rowItems.forEach { bookmark ->
                                BookmarkQuickCard(
                                    bookmark = bookmark,
                                    onClick = { onOpenUrl(bookmark.url) },
                                    onLongClick = if (onDeleteBookmark != null) {
                                        { pendingBookmarkAction = bookmark }
                                    } else {
                                        null
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (rowItems.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }

            if (recentVisits.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.browser_start_recent_title),
                        style = GyroTypography.SectionHeader,
                        color = GyroColors.TextSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    if (onOpenHistory != null) {
                        Text(
                            text = stringResource(R.string.browser_open_history),
                            style = GyroTypography.Caption,
                            color = GyroColors.PrimaryLight,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(onClick = onOpenHistory)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    recentVisits.chunked(2).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            rowItems.forEach { entry ->
                                RecentVisitCard(
                                    entry = entry,
                                    onClick = { onOpenUrl(entry.url) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (rowItems.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            } else if (bookmarks.isEmpty()) {
                StartPageEmptyHintCard()
            }
        }
    }

    pendingBookmarkAction?.let { bookmark ->
        val domain = bookmark.host.ifBlank { formatDisplayDomain(bookmark.url) }.removePrefix("www.")
        MediaActionBottomSheet(
            title = bookmark.title.ifBlank { domain.ifBlank { bookmark.url } },
            subtitle = domain.takeIf { it.isNotEmpty() },
            actions = listOfNotNull(
                MediaActionItem(
                    label = stringResource(R.string.browser_open_action),
                    icon = GyroIcons.OpenInNew,
                    onClick = { onOpenUrl(bookmark.url) },
                ),
                onDeleteBookmark?.let { delete ->
                    MediaActionItem(
                        label = stringResource(R.string.browser_bookmark_remove),
                        icon = GyroIcons.Delete,
                        isDestructive = true,
                        onClick = { delete(bookmark.url) },
                    )
                },
            ),
            onDismiss = { pendingBookmarkAction = null },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookmarkQuickCard(
    bookmark: BrowserBookmarkItem,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val domain = bookmark.host.ifBlank { formatDisplayDomain(bookmark.url) }.removePrefix("www.")
    val title = bookmark.title.ifBlank { domain.ifBlank { bookmark.url } }

    Surface(
        modifier = modifier
            .clip(GyroShapes.Card)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        shape = GyroShapes.Card,
        color = GyroColors.PanelCard,
        border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 10.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            BrowserHostMonogram(
                host = domain,
                size = 34.dp,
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
            Icon(
                imageVector = GyroIcons.Star,
                contentDescription = null,
                tint = GyroColors.Secondary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun RecentVisitCard(
    entry: BrowserHistoryEntry,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val domain = entry.host.ifBlank { formatDisplayDomain(entry.url) }.removePrefix("www.")
    val title = entry.title.ifBlank { domain.ifBlank { entry.url } }

    Surface(
        modifier = modifier
            .clip(GyroShapes.Card)
            .clickable(onClick = onClick),
        shape = GyroShapes.Card,
        color = GyroColors.PanelCard,
        border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 10.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            BrowserHostMonogram(
                host = domain,
                size = 34.dp,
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
}

@Composable
private fun StartPageEmptyHintCard(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = GyroShapes.Card,
        color = GyroColors.PanelCard,
        border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(GyroColors.Primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.Movie,
                    contentDescription = null,
                    tint = GyroColors.PrimaryLight,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.browser_start_empty_title),
                    style = GyroTypography.ItemTitle,
                    color = GyroColors.TextPrimary,
                )
                Text(
                    text = stringResource(R.string.browser_start_empty_desc),
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
internal fun BrowserHostMonogram(
    host: String,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
) {
    val cleanHost = host.trim().removePrefix("www.")
    val initial = cleanHost.firstOrNull { it.isLetterOrDigit() }
        ?.uppercaseChar()
        ?.toString()

    val palette = listOf(
        GyroColors.Primary to GyroColors.PrimaryLight,
        GyroColors.AccentGreenStrong to GyroColors.AccentGreenStrong,
        GyroColors.Secondary to GyroColors.Secondary,
    )
    val (bgBase, fgColor) = if (cleanHost.isEmpty()) {
        GyroColors.PanelTrack to GyroColors.TextSecondary
    } else {
        palette[cleanHost.hashCode().absoluteValue % palette.size]
    }
    val bgColor = if (cleanHost.isEmpty()) bgBase else bgBase.copy(alpha = 0.14f)

    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.28f))
            .background(bgColor),
        contentAlignment = Alignment.Center,
    ) {
        if (initial != null) {
            Text(
                text = initial.uppercase(Locale.ROOT),
                style = GyroTypography.ItemTitle,
                fontWeight = FontWeight.Bold,
                color = fgColor,
                maxLines = 1,
            )
        } else {
            Icon(
                imageVector = GyroIcons.Globe,
                contentDescription = null,
                tint = fgColor,
                modifier = Modifier.size(size * 0.52f),
            )
        }
    }
}
