package dev.gyro.core.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.chrome.GyroFloatingChromeScrim
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenu
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenuItem
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.component.chrome.rememberGyroWindowMetrics
import dev.gyro.core.designsystem.component.control.GyroCircleActionButton
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroMotion
import dev.gyro.core.designsystem.theme.LocalGyroExpressive

enum class HomeTab {
    LOCAL,
    NETWORK,
    PLAYLIST,
}

@Immutable
data class HomeFabMenuAction(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

@Immutable
private data class FabIconVisual(
    val icon: ImageVector,
    val tint: Color,
    val contentDescription: String,
)

@Immutable
data class HomeBottomChromeSpec(
    val tab: HomeTab,
    val fabIcon: ImageVector,
    val fabContentDescription: String,
    val onFabClick: () -> Unit,
    val fabContentColor: Color = Color.Unspecified,
    val hidden: Boolean = false,
    val fabMenuActions: List<HomeFabMenuAction> = emptyList(),
)

@Stable
class HomeBottomChromeHostState {
    internal val specsByTab = mutableStateMapOf<HomeTab, HomeBottomChromeSpec>()

    internal fun update(spec: HomeBottomChromeSpec) {
        specsByTab[spec.tab] = spec
    }
}

val LocalHomeBottomChromeHost = staticCompositionLocalOf<HomeBottomChromeHostState?> { null }

/**
 * Persistent floating bottom bar and FAB overlay shared by the home top-level destinations: mounted outside the nav container,
 * switching Local / Network / Playlist does not rebuild the bar, preserving icon scale/color animations and removing flicker.
 */
@Composable
fun HomeBottomChromeOverlay(
    hostState: HomeBottomChromeHostState,
    activeTab: HomeTab?,
    onSelectTab: (HomeTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeSpec = activeTab?.let { hostState.specsByTab[it] }
    val visible = activeTab != null && activeSpec?.hidden != true
    var lastVisibleTab by remember { mutableStateOf(HomeTab.LOCAL) }
    var lastVisibleSpec by remember { mutableStateOf<HomeBottomChromeSpec?>(null) }
    if (visible) {
        lastVisibleTab = activeTab
        if (activeSpec != null) {
            lastVisibleSpec = activeSpec
        }
    }

    val displayTab = if (visible) activeTab else lastVisibleTab
    val displaySpec = if (visible) activeSpec ?: lastVisibleSpec else lastVisibleSpec
    val windowMetrics = rememberGyroWindowMetrics()
    val effectiveBottomBarSink = if (windowMetrics.isCompactHeight) {
        GyroFloatingPageScaffoldDefaults.FloatingChromeSinkCompactHeight
    } else {
        GyroFloatingPageScaffoldDefaults.FloatingChromeSink
    }
    val safeHorizontalInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(durationMillis = 150)),
        exit = fadeOut(animationSpec = tween(durationMillis = 120)),
        modifier = modifier.fillMaxSize(),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            GyroFloatingChromeScrim(modifier = Modifier.align(Alignment.BottomCenter))
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(safeHorizontalInsets)
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, bottom = effectiveBottomBarSink),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                GyroFloatingNavigationBar(
                    currentTab = displayTab,
                    onTabSelected = { tab ->
                        if (tab != displayTab) {
                            onSelectTab(tab)
                        }
                    },
                )
                if (displaySpec != null) {
                    val baseContainer = if (GyroColors.IsDark) GyroColors.SurfaceVariant else GyroColors.Surface
                    val resolvedFabColor = if (displaySpec.fabContentColor != Color.Unspecified) {
                        displaySpec.fabContentColor
                    } else {
                        GyroColors.Primary
                    }
                    val isExpressive = LocalGyroExpressive.current
                    var fabMenuExpanded by remember { mutableStateOf(false) }
                    LaunchedEffect(displayTab) {
                        fabMenuExpanded = false
                    }
                    // Keep the circular button and its aquamorphicShadow mounted across tab switches;
                    // wrapping the whole button in AnimatedContent puts it in an offscreen 60dp layer
                    // that slices off the outer diffuse shadow and doubles alpha during crossfades.
                    Box {
                        GyroCircleActionButton(
                            onClick = {
                                if (displaySpec.fabMenuActions.isNotEmpty()) {
                                    fabMenuExpanded = !fabMenuExpanded
                                } else {
                                    displaySpec.onFabClick()
                                }
                            },
                            size = 60.dp,
                            containerColor = baseContainer,
                            contentColor = GyroColors.Primary,
                            border = null,
                        ) {
                            AnimatedContent(
                                targetState = FabIconVisual(
                                    icon = displaySpec.fabIcon,
                                    tint = resolvedFabColor,
                                    contentDescription = displaySpec.fabContentDescription,
                                ),
                                contentKey = { it.icon },
                                transitionSpec = {
                                    val enter = if (isExpressive) {
                                        fadeIn(animationSpec = tween(durationMillis = 150)) +
                                            scaleIn(
                                                initialScale = 0.82f,
                                                animationSpec = GyroMotion.expressiveSpatialSpec(),
                                            )
                                    } else {
                                        fadeIn(animationSpec = tween(durationMillis = 150))
                                    }
                                    enter togetherWith fadeOut(animationSpec = tween(durationMillis = 120)) using
                                        SizeTransform(clip = false)
                                },
                                contentAlignment = Alignment.Center,
                                label = "home_fab_icon",
                            ) { visual ->
                                Icon(
                                    imageVector = visual.icon,
                                    contentDescription = visual.contentDescription,
                                    tint = visual.tint,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                        }
                        if (displaySpec.fabMenuActions.isNotEmpty()) {
                            GyroFloatingMenu(
                                expanded = fabMenuExpanded,
                                onDismissRequest = { fabMenuExpanded = false },
                                minWidth = 172.dp,
                                maxWidth = 240.dp,
                            ) {
                                displaySpec.fabMenuActions.forEach { action ->
                                    GyroFloatingMenuItem(
                                        label = action.label,
                                        leadingIcon = action.icon,
                                        onClick = {
                                            fabMenuExpanded = false
                                            action.onClick()
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Suppress("LongParameterList")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScaffold(
    currentTab: HomeTab,
    onSelectTab: (HomeTab) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSearch: () -> Unit = {},
    onOpenBrowser: () -> Unit = {},
    collapseProgressProvider: () -> Float,
    fabIcon: ImageVector,
    fabContentDescription: String,
    onFabClick: () -> Unit,
    fabContentColor: Color = Color.Unspecified,
    fabMenuActions: List<HomeFabMenuAction> = emptyList(),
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
    val externalBottomHost = LocalHomeBottomChromeHost.current
    if (externalBottomHost != null) {
        SideEffect {
            externalBottomHost.update(
                HomeBottomChromeSpec(
                    tab = currentTab,
                    fabIcon = fabIcon,
                    fabContentDescription = fabContentDescription,
                    onFabClick = onFabClick,
                    fabContentColor = fabContentColor,
                    hidden = hideBottomChrome,
                    fabMenuActions = fabMenuActions,
                ),
            )
        }
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        topScrimAlphaProvider = topScrimAlphaProvider,
        reserveFloatingBottomBarSpace = externalBottomHost != null && !hideBottomChrome,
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
                onOpenBrowser = onOpenBrowser,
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
        floatingBottomBar = if (externalBottomHost == null && !hideBottomChrome) {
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
        floatingActionButton = if (externalBottomHost == null && !hideBottomChrome) {
            {
                val baseContainer = if (GyroColors.IsDark) GyroColors.SurfaceVariant else GyroColors.Surface
                val resolvedFabColor = if (fabContentColor != Color.Unspecified) {
                    fabContentColor
                } else {
                    GyroColors.Primary
                }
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
                        contentColor = resolvedFabColor,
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
