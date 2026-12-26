package dev.gyro.core.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.component.control.GyroCircleActionButton
import dev.gyro.core.designsystem.theme.GyroColors

enum class HomeTab {
    LOCAL,
    NETWORK,
    PLAYLIST,
}

@Suppress("LongParameterList")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScaffold(
    currentTab: HomeTab,
    onSelectTab: (HomeTab) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit = {},
    collapseProgressProvider: () -> Float,
    fabIcon: ImageVector,
    fabContentDescription: String,
    onFabClick: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenDownloads: () -> Unit = {},
    onOpenFolderManagement: () -> Unit = {},
    onAddRemoteSource: () -> Unit = {},
    isPartialPermission: Boolean = false,
    hasOfflineDownloads: Boolean = false,
    onSelectPartialVideos: () -> Unit = {},
    onPickLocalFile: () -> Unit = {},
    hideBottomChrome: Boolean = false,
    isSelectionMode: Boolean = false,
    selectedCount: Int = 0,
    allSelected: Boolean = false,
    onClearSelection: () -> Unit = {},
    onToggleSelectAll: () -> Unit = {},
    content: @Composable BoxScope.(PaddingValues) -> Unit,
) {
    val topScrimAlphaProvider: () -> Float = {
        val p = collapseProgressProvider().coerceIn(0f, 1f)
        FastOutSlowInEasing.transform(((p - 0.15f) / 0.70f).coerceIn(0f, 1f))
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        topScrimAlphaProvider = topScrimAlphaProvider,
        applyImePadding = false,
        contentMaxWidth = if (currentTab == HomeTab.LOCAL) {
            GyroAdaptiveWidthDefaults.FolderGridMaxWidth
        } else {
            GyroAdaptiveWidthDefaults.MediaListMaxWidth
        },
        topBar = {
            HomeTopBar(
                currentTab = currentTab,
                onOpenHistory = onOpenHistory,
                onOpenDownloads = onOpenDownloads,
                onOpenSearch = onOpenSearch,
                onOpenFolderManagement = onOpenFolderManagement,
                onAddRemoteSource = onAddRemoteSource,
                isPartialPermission = isPartialPermission,
                hasOfflineDownloads = hasOfflineDownloads,
                onSelectPartialVideos = onSelectPartialVideos,
                onPickLocalFile = onPickLocalFile,
                onOpenSettings = onOpenSettings,
                collapseProgressProvider = collapseProgressProvider,
                isSelectionMode = isSelectionMode,
                selectedCount = selectedCount,
                allSelected = allSelected,
                onClearSelection = onClearSelection,
                onToggleSelectAll = onToggleSelectAll,
            )
        },
        floatingBottomBar = if (!hideBottomChrome) {
            {
                GyroFloatingNavigationBar(
                    currentTab = currentTab,
                    onTabSelected = { tab ->
                        if (tab != currentTab) {
                            onSelectTab(tab)
                        }
                    },
                )
            }
        } else {
            null
        },
        floatingActionButton = if (!hideBottomChrome) {
            {
                val baseContainer = if (GyroColors.IsDark) GyroColors.SurfaceVariant else GyroColors.Surface
                Box(
                    modifier = Modifier.size(60.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    GyroCircleActionButton(
                        onClick = onFabClick,
                        icon = fabIcon,
                        contentDescription = fabContentDescription,
                        size = 60.dp,
                        iconSize = 26.dp,
                        containerColor = baseContainer,
                        contentColor = GyroColors.Primary,
                        border = null,
                    )
                }
            }
        } else {
            null
        },
        content = content,
    )
}
