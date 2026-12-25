package dev.gyro.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography

private const val MAX_INLINE_SELECTION_ACTIONS = 5

/**
 * iOS-style floating selection top bar:
 * - Left: floating `Cancel` text pill (exits selection mode instead of navigating back)
 * - Center: `Select` when 0 items selected, or `N selected`
 * - Right: floating `Select all` / `Deselect all` text pill
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GyroFloatingSelectionTopBar(
    selectedCount: Int,
    allSelected: Boolean,
    onCancel: () -> Unit,
    onToggleSelectAll: () -> Unit,
    modifier: Modifier = Modifier,
    applyStatusBarPadding: Boolean = true,
    horizontalPadding: Dp = 12.dp,
) {
    val title = if (selectedCount == 0) {
        stringResource(R.string.action_select)
    } else {
        stringResource(R.string.downloads_selected_fmt, selectedCount)
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (applyStatusBarPadding) {
                    Modifier.windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
                } else {
                    Modifier
                },
            )
            .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
            .padding(horizontal = horizontalPadding),
    ) {
        GyroTopBarTextPill(
            text = stringResource(R.string.action_cancel),
            onClick = onCancel,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        Text(
            text = title,
            style = GyroTypography.TopBarTitle,
            color = GyroColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center),
        )
        GyroTopBarTextPill(
            text = stringResource(
                if (allSelected) R.string.downloads_select_none else R.string.downloads_select_all,
            ),
            onClick = onToggleSelectAll,
            accent = true,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

/**
 * Floating top-bar text pill matching [GyroFloatingTopBarActionButton]'s height, surface color,
 * `aquamorphicShadow`, and `expressivePress` spring feedback.
 */
@Composable
fun GyroTopBarTextPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    elevationProgress: Float = 1f,
) {
    val p = elevationProgress.coerceIn(0f, 1f)
    val interactionSource = remember { MutableInteractionSource() }
    val containerColor = GyroFloatingTopBarDefaults.actionContainerColor().copy(alpha = p)
    val baseTextColor = if (accent) GyroColors.Primary else GyroColors.TextPrimary
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .expressivePress(
                    interactionSource = interactionSource,
                    pressedScale = 0.92f,
                )
                .aquamorphicShadow(
                    shape = CircleShape,
                    isDark = GyroColors.IsDark,
                    alphaMultiplier = p,
                )
                .height(40.dp)
                .background(
                    color = containerColor,
                    shape = CircleShape,
                )
                .clip(CircleShape)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = baseTextColor.copy(alpha = p),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/**
 * Circular multi-select check badge shared across collection and downloads lists/grids.
 *
 * [onThumbnail] = true renders a translucent dark scrim for unselected thumbnail overlays;
 * [onThumbnail] = false renders an outlined circle suitable for list row trailing slots.
 */
@Composable
fun GyroSelectionCheckBadge(
    selected: Boolean,
    modifier: Modifier = Modifier,
    onThumbnail: Boolean = true,
) {
    val baseModifier = modifier
        .size(22.dp)
        .clip(CircleShape)
    val badgeModifier = when {
        selected -> baseModifier.background(GyroColors.Primary)
        onThumbnail -> baseModifier.background(Color.Black.copy(alpha = 0.45f))
        else -> baseModifier.border(
            width = 1.5.dp,
            color = GyroColors.TextMuted.copy(alpha = 0.55f),
            shape = CircleShape,
        )
    }
    Box(
        modifier = badgeModifier,
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = GyroIcons.Check,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/**
 * Action descriptor rendered inside [GyroFloatingSelectionBar].
 */
data class GyroSelectionActionItem(
    val icon: ImageVector,
    val label: String,
    val enabled: Boolean = true,
    val isDestructive: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Compact wrap-content floating pill toolbar with icon + short label for multi-select actions.
 *
 * Displays up to [MAX_INLINE_SELECTION_ACTIONS] slots directly without horizontal scrolling.
 * When more actions are provided, keeps destructive actions visible on the trailing side and
 * collapses extra regular actions behind a `More` overflow menu.
 */
@Composable
fun GyroFloatingSelectionBar(
    actions: List<GyroSelectionActionItem>,
    modifier: Modifier = Modifier,
) {
    if (actions.isEmpty()) return
    var overflowExpanded by remember(actions) { mutableStateOf(false) }

    val regularActions = actions.filterNot { it.isDestructive }
    val destructiveActions = actions.filter { it.isDestructive }
    val needsOverflow = actions.size > MAX_INLINE_SELECTION_ACTIONS

    val visibleRegular: List<GyroSelectionActionItem>
    val overflowRegular: List<GyroSelectionActionItem>
    val visibleDestructive: List<GyroSelectionActionItem>
    val overflowDestructive: List<GyroSelectionActionItem>

    if (!needsOverflow) {
        visibleRegular = regularActions
        overflowRegular = emptyList()
        visibleDestructive = destructiveActions
        overflowDestructive = emptyList()
    } else {
        // Reserve 1 slot for the overflow trigger button, keeping destructive actions reachable inline.
        visibleDestructive = destructiveActions.take(1)
        overflowDestructive = destructiveActions.drop(1)
        val regularSlots = (MAX_INLINE_SELECTION_ACTIONS - 1 - visibleDestructive.size).coerceAtLeast(0)
        visibleRegular = regularActions.take(regularSlots)
        overflowRegular = regularActions.drop(regularSlots)
    }

    val overflowItems = overflowRegular + overflowDestructive
    val hasOverflow = overflowItems.isNotEmpty()
    val moreLabel = stringResource(R.string.action_more)
    val containerColor = GyroFloatingTopBarDefaults.actionContainerColor()
    val pillShape = RoundedCornerShape(28.dp)

    Box(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 14.dp)
            .aquamorphicShadow(
                shape = pillShape,
                isDark = GyroColors.IsDark,
            )
            .background(
                color = containerColor,
                shape = pillShape,
            ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            visibleRegular.forEach { action ->
                SelectionPillActionButton(
                    icon = action.icon,
                    label = action.label,
                    enabled = action.enabled,
                    isDestructive = false,
                    onClick = action.onClick,
                )
            }
            if (hasOverflow) {
                Box {
                    SelectionPillActionButton(
                        icon = GyroIcons.MoreVert,
                        label = moreLabel,
                        enabled = true,
                        isDestructive = false,
                        onClick = { overflowExpanded = true },
                    )
                    DropdownMenu(
                        expanded = overflowExpanded,
                        onDismissRequest = { overflowExpanded = false },
                        containerColor = containerColor,
                    ) {
                        overflowItems.forEach { item ->
                            val itemColor = if (item.isDestructive) GyroColors.Error else GyroColors.TextPrimary
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = item.label,
                                        color = itemColor,
                                        fontWeight = FontWeight.Medium,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = item.icon,
                                        contentDescription = null,
                                        tint = if (item.isDestructive) GyroColors.Error else GyroColors.TextSecondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                enabled = item.enabled,
                                onClick = {
                                    overflowExpanded = false
                                    item.onClick()
                                },
                            )
                        }
                    }
                }
            }
            if ((visibleRegular.isNotEmpty() || hasOverflow) && visibleDestructive.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .width(1.dp)
                        .height(24.dp)
                        .background(GyroColors.PanelDivider),
                )
            }
            visibleDestructive.forEach { action ->
                SelectionPillActionButton(
                    icon = action.icon,
                    label = action.label,
                    enabled = action.enabled,
                    isDestructive = true,
                    onClick = action.onClick,
                )
            }
        }
    }
}

@Composable
private fun SelectionPillActionButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    isDestructive: Boolean,
    onClick: () -> Unit,
) {
    val contentColor = if (isDestructive) GyroColors.Error else GyroColors.TextPrimary
    Column(
        modifier = Modifier
            .widthIn(min = 50.dp)
            .clip(RoundedCornerShape(18.dp))
            .alpha(if (enabled) 1f else 0.35f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = contentColor,
            modifier = Modifier.size(19.dp),
        )
        Text(
            text = label,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Animated wrapper around [GyroFloatingSelectionBar] that caches the last non-empty action list
 * so the exit slide+fade animation plays with the full bar instead of collapsing mid-transition.
 */
@Composable
fun GyroAnimatedFloatingSelectionBar(
    visible: Boolean,
    actions: List<GyroSelectionActionItem>,
    modifier: Modifier = Modifier,
) {
    var lastNonEmptyActions by remember { mutableStateOf<List<GyroSelectionActionItem>>(emptyList()) }
    if (visible && actions.isNotEmpty()) {
        lastNonEmptyActions = actions
    }
    val displayActions = if (visible) actions else lastNonEmptyActions

    AnimatedVisibility(
        visible = visible && displayActions.isNotEmpty(),
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
        modifier = modifier,
    ) {
        GyroFloatingSelectionBar(actions = displayActions)
    }
}

private enum class SelectionSearchTopBarMode { NORMAL, SEARCHING, SELECTION }

/**
 * Shared three-mode (`NORMAL` / `SEARCHING` / `SELECTION`) floating top bar with unclipped
 * per-slot scale+fade transitions and shadow elevation interpolation.
 */
@Suppress("LongParameterList", "LongMethod")
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GyroAnimatedSelectionSearchTopBar(
    isSelectionMode: Boolean,
    isSearching: Boolean,
    selectedCount: Int,
    allSelected: Boolean,
    searchQueryState: TextFieldState,
    searchPlaceholder: String,
    onBack: () -> Unit,
    onClearSelection: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onExitSearch: () -> Unit,
    modifier: Modifier = Modifier,
    normalTitleEndPadding: Dp = 96.dp,
    normalTitleContent: @Composable RowScope.() -> Unit,
    normalTrailingContent: @Composable RowScope.(progress: Float, scale: Float, interactive: Boolean) -> Unit,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val barMode = when {
        isSelectionMode -> SelectionSearchTopBarMode.SELECTION
        isSearching -> SelectionSearchTopBarMode.SEARCHING
        else -> SelectionSearchTopBarMode.NORMAL
    }
    val inSelection = barMode == SelectionSearchTopBarMode.SELECTION
    val inNormal = barMode == SelectionSearchTopBarMode.NORMAL

    val selectionProgress by animateFloatAsState(
        targetValue = if (inSelection) 1f else 0f,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "topbar_selection_progress",
    )
    val normalProgress by animateFloatAsState(
        targetValue = if (inNormal) 1f else 0f,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "topbar_normal_progress",
    )
    val backProgress = 1f - selectionProgress

    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
            .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
            .padding(horizontal = 12.dp),
    ) {
        AnimatedContent(
            targetState = barMode,
            transitionSpec = {
                fadeIn(tween(durationMillis = 240)) togetherWith
                    fadeOut(tween(durationMillis = 180)) using
                    SizeTransform(clip = false)
            },
            label = "animated_selection_search_topbar_title",
            modifier = Modifier.fillMaxSize(),
        ) { mode ->
            when (mode) {
                SelectionSearchTopBarMode.SELECTION -> {
                    val selectionTitle = if (selectedCount == 0) {
                        stringResource(R.string.action_select)
                    } else {
                        stringResource(R.string.downloads_selected_fmt, selectedCount)
                    }
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = selectionTitle,
                            style = GyroTypography.TopBarTitle,
                            color = GyroColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                SelectionSearchTopBarMode.SEARCHING -> {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 52.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GyroSearchBar(
                            state = searchQueryState,
                            placeholder = searchPlaceholder,
                            onSubmit = { keyboardController?.hide() },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                SelectionSearchTopBarMode.NORMAL -> {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 52.dp, end = normalTitleEndPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        content = normalTitleContent,
                    )
                }
            }
        }

        Box(
            modifier = Modifier.align(Alignment.CenterStart),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (backProgress > 0.01f) {
                val scale = 0.55f + 0.45f * backProgress
                GyroFloatingTopBarActionButton(
                    onClick = {
                        if (inSelection) return@GyroFloatingTopBarActionButton
                        if (barMode == SelectionSearchTopBarMode.SEARCHING) {
                            keyboardController?.hide()
                            onExitSearch()
                        } else {
                            onBack()
                        }
                    },
                    icon = GyroIcons.Back,
                    contentDescription = stringResource(R.string.action_back),
                    tint = GyroColors.TextPrimary.copy(alpha = backProgress),
                    elevationProgress = backProgress,
                    modifier = Modifier.graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    },
                )
            }
            if (selectionProgress > 0.01f) {
                val scale = 0.55f + 0.45f * selectionProgress
                GyroTopBarTextPill(
                    text = stringResource(R.string.action_cancel),
                    onClick = onClearSelection,
                    elevationProgress = selectionProgress,
                    modifier = Modifier.graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    },
                )
            }
        }

        Box(
            modifier = Modifier.align(Alignment.CenterEnd),
            contentAlignment = Alignment.CenterEnd,
        ) {
            if (normalProgress > 0.01f) {
                val scale = 0.55f + 0.45f * normalProgress
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    normalTrailingContent(normalProgress, scale, inNormal)
                }
            }
            if (selectionProgress > 0.01f) {
                val scale = 0.55f + 0.45f * selectionProgress
                GyroTopBarTextPill(
                    text = stringResource(
                        if (allSelected) R.string.downloads_select_none else R.string.downloads_select_all,
                    ),
                    onClick = onToggleSelectAll,
                    accent = true,
                    elevationProgress = selectionProgress,
                    modifier = Modifier.graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    },
                )
            }
        }
    }
}
