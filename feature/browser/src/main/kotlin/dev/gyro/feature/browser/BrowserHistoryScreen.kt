package dev.gyro.feature.browser

import android.app.Activity
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.chrome.GyroEmptyState
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.SnackbarKind
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroButtonStyle
import dev.gyro.core.designsystem.component.control.GyroSearchBar
import dev.gyro.core.designsystem.component.media.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.media.MediaActionItem
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
import dev.gyro.core.designsystem.component.platform.setPlainText
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.ui.component.browser.BrowserFavicon
import dev.gyro.core.ui.component.history.HistoryBucketHeader
import dev.gyro.core.ui.component.history.extractHistoryHost
import dev.gyro.core.ui.component.history.formatHistoryItemTime
import dev.gyro.core.ui.component.history.groupByHistoryBucket
import java.util.Locale
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Stateful entry point for the standalone Web Capture visit history screen.
 */
@Composable
fun BrowserHistoryRoute(
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: BrowserHistoryViewModel = hiltViewModel(),
) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(viewModel) {
        viewModel.notices.collect { notice ->
            val (resId, kind) = when (notice) {
                BrowserHistoryNotice.REMOVED -> R.string.history_browser_removed to SnackbarKind.CONFIRM
                BrowserHistoryNotice.CLEARED -> R.string.history_browser_cleared to SnackbarKind.RESULT
            }
            snackbarHostState.showTransient(resources.getString(resId), kind = kind)
        }
    }

    BrowserHistoryScreen(
        entries = entries,
        searchQuery = searchQuery,
        onSearchQueryChange = viewModel::setSearchQuery,
        onOpenUrl = onOpenUrl,
        onDeleteItem = viewModel::deleteItem,
        onClearAll = viewModel::clearAll,
        onBack = onBack,
        onShowMessage = { message, kind ->
            coroutineScope.launch {
                snackbarHostState.showTransient(message, kind = kind)
            }
        },
        modifier = modifier,
    )
}

/**
 * Stateless standalone screen displaying Web Capture visit history grouped by day.
 */
@Composable
fun BrowserHistoryScreen(
    entries: List<BrowserHistoryEntry>,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onDeleteItem: (String) -> Unit,
    onClearAll: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onShowMessage: (String, SnackbarKind) -> Unit = { _, _ -> },
    nowMs: Long = System.currentTimeMillis(),
) {
    val searchState = rememberTextFieldState(initialText = searchQuery)
    var showClearConfirm by remember { mutableStateOf(false) }
    var actionTarget by remember { mutableStateOf<BrowserHistoryEntry?>(null) }

    LaunchedEffect(searchState) {
        snapshotFlow { searchState.text.toString() }
            .distinctUntilChanged()
            .collect { query -> onSearchQueryChange(query) }
    }

    if (showClearConfirm) {
        GyroConfirmDialog(
            title = stringResource(R.string.browser_history_clear_title),
            message = stringResource(R.string.browser_history_clear_message),
            confirmText = stringResource(R.string.action_clear),
            onConfirm = {
                showClearConfirm = false
                onClearAll()
            },
            onDismiss = { showClearConfirm = false },
            isDestructive = true,
        )
    }

    val groups = remember(entries, nowMs) {
        groupByHistoryBucket(entries, timestampOf = { it.visitedAtMs }, nowMs = nowMs)
    }
    val hasActiveQuery = searchQuery.isNotBlank()

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.MediaListMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.history_tab_browser),
                onBack = onBack,
                actions = {
                    if (entries.isNotEmpty()) {
                        GyroFloatingTopBarActionButton(
                            onClick = { showClearConfirm = true },
                            icon = GyroIcons.Delete,
                            contentDescription = stringResource(R.string.history_clear_all),
                        )
                    }
                },
            )
        },
        content = { contentPadding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                item(key = "browser_history_search") {
                    GyroSearchBar(
                        state = searchState,
                        placeholder = stringResource(R.string.browser_history_search_hint),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }

                if (entries.isEmpty()) {
                    item(key = "browser_history_empty") {
                        BrowserHistoryEmptyState(
                            hasActiveQuery = hasActiveQuery,
                            onClearSearch = {
                                searchState.clearText()
                                onSearchQueryChange("")
                            },
                        )
                    }
                } else {
                    groups.forEach { group ->
                        item(key = "browser_bucket_header_${group.bucket.name}") {
                            HistoryBucketHeader(
                                bucket = group.bucket,
                                count = group.items.size,
                            )
                        }
                        item(key = "browser_bucket_card_${group.bucket.name}") {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 2.dp),
                                shape = GyroShapes.Card,
                                color = GyroColors.PanelCard,
                                border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    group.items.forEachIndexed { index, entry ->
                                        BrowserHistoryRow(
                                            entry = entry,
                                            nowMs = nowMs,
                                            onClick = { onOpenUrl(entry.url) },
                                            onMoreClick = { actionTarget = entry },
                                        )
                                        if (index < group.items.lastIndex) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(start = 66.dp, end = 14.dp),
                                                thickness = GyroDimens.HairlineBorder,
                                                color = GyroColors.PanelDivider,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    item(key = "browser_history_bottom_spacer") {
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        },
    )

    actionTarget?.let { entry ->
        BrowserHistoryActionSheet(
            entry = entry,
            nowMs = nowMs,
            onOpenUrl = onOpenUrl,
            onDeleteItem = onDeleteItem,
            onShowMessage = onShowMessage,
            onDismiss = { actionTarget = null },
        )
    }
}

@Composable
private fun BrowserHistoryEmptyState(
    hasActiveQuery: Boolean,
    onClearSearch: () -> Unit,
) {
    if (hasActiveQuery) {
        GyroEmptyState(
            icon = GyroIcons.Search,
            title = stringResource(R.string.history_browser_search_empty_title),
            description = stringResource(R.string.history_browser_search_empty_desc),
            actions = {
                GyroButton(
                    text = stringResource(R.string.history_browser_clear_search),
                    onClick = onClearSearch,
                    style = GyroButtonStyle.Tonal,
                )
            },
        )
    } else {
        GyroEmptyState(
            icon = GyroIcons.Globe,
            title = stringResource(R.string.browser_history_empty_title),
            description = stringResource(R.string.browser_history_empty_desc),
        )
    }
}

@Composable
private fun BrowserHistoryActionSheet(
    entry: BrowserHistoryEntry,
    nowMs: Long,
    onOpenUrl: (String) -> Unit,
    onDeleteItem: (String) -> Unit,
    onShowMessage: (String, SnackbarKind) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    val openSystemFailedMessage = stringResource(R.string.history_browser_open_system_failed)
    val linkCopiedMessage = stringResource(R.string.history_browser_link_copied)

    val domain = remember(entry.host, entry.url) {
        extractHistoryHost(entry.host, entry.url)
    }
    val title = entry.title.ifBlank { domain.ifBlank { entry.url } }
    val subtitle = remember(domain, entry.visitedAtMs, nowMs) {
        listOfNotNull(
            domain.takeIf { it.isNotBlank() },
            formatHistoryItemTime(entry.visitedAtMs, nowMs = nowMs),
        ).joinToString(" · ").takeIf { it.isNotBlank() }
    }

    MediaActionBottomSheet(
        title = title,
        subtitle = subtitle,
        actions = listOf(
            MediaActionItem(
                label = stringResource(R.string.history_browser_action_open_builtin),
                icon = GyroIcons.Globe,
                onClick = { onOpenUrl(entry.url) },
            ),
            MediaActionItem(
                label = stringResource(R.string.history_browser_action_open_system),
                icon = GyroIcons.OpenInNew,
                onClick = {
                    val parsed = runCatching { entry.url.toUri() }.getOrNull()
                    val scheme = parsed?.scheme?.lowercase(Locale.ROOT)
                    val launched = if (parsed != null && (scheme == "http" || scheme == "https")) {
                        runCatching {
                            val intent = Intent(Intent.ACTION_VIEW, parsed).apply {
                                if (context !is Activity) {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                            }
                            context.startActivity(intent)
                        }.isSuccess
                    } else {
                        false
                    }
                    if (!launched) {
                        onShowMessage(openSystemFailedMessage, SnackbarKind.ERROR)
                    }
                },
            ),
            MediaActionItem(
                label = stringResource(R.string.action_copy_link),
                icon = GyroIcons.ContentCopy,
                onClick = {
                    coroutineScope.launch {
                        clipboard.setPlainText(entry.url)
                        onShowMessage(linkCopiedMessage, SnackbarKind.CONFIRM)
                    }
                },
            ),
            MediaActionItem(
                label = stringResource(R.string.action_delete),
                icon = GyroIcons.Delete,
                isDestructive = true,
                onClick = { onDeleteItem(entry.url) },
            ),
        ),
        onDismiss = onDismiss,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BrowserHistoryRow(
    entry: BrowserHistoryEntry,
    nowMs: Long,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
) {
    val domain = remember(entry.host, entry.url) {
        extractHistoryHost(entry.host, entry.url)
    }
    val displayTitle = entry.title.ifBlank { domain.ifBlank { entry.url } }
    val timeLabel = remember(entry.visitedAtMs, nowMs) {
        formatHistoryItemTime(entry.visitedAtMs, nowMs = nowMs)
    }
    val metaLine = remember(domain, timeLabel) {
        listOfNotNull(
            domain.takeIf { it.isNotBlank() },
            timeLabel,
        ).joinToString(" · ")
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onMoreClick,
            )
            .padding(start = 14.dp, end = 4.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BrowserFavicon(
            host = domain,
            size = 40.dp,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayTitle,
                style = GyroTypography.RowTitle,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (metaLine.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = metaLine,
                    style = GyroTypography.Subtitle.copy(fontFeatureSettings = "tnum"),
                    color = GyroColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onMoreClick) {
            Icon(
                imageVector = GyroIcons.MoreVert,
                contentDescription = stringResource(R.string.cd_more_options),
                tint = GyroColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
