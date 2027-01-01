package dev.gyro.core.designsystem.component.chrome
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroMotion
import dev.gyro.core.designsystem.theme.GyroTypography
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import dev.gyro.core.designsystem.component.control.aquamorphicShadow
import dev.gyro.core.designsystem.component.control.expressivePress

private val FloatingMenuShape = RoundedCornerShape(18.dp)
private val FloatingMenuItemShape = RoundedCornerShape(12.dp)
private val FloatingMenuShadowPadding = 20.dp

private class GyroFloatingMenuPositionProvider(
    private val density: Density,
    private val verticalMargin: Dp = 8.dp,
    private val screenEdgeMargin: Dp = 16.dp,
    private val shadowPadding: Dp = FloatingMenuShadowPadding,
    private val onPositionCalculated: (TransformOrigin) -> Unit = {},
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val verticalGapPx = with(density) { verticalMargin.roundToPx() }
        val edgeMarginPx = with(density) { screenEdgeMargin.roundToPx() }
        val shadowPaddingPx = with(density) { shadowPadding.roundToPx() }

        val menuWidth = (popupContentSize.width - shadowPaddingPx * 2).coerceAtLeast(1)
        val menuHeight = (popupContentSize.height - shadowPaddingPx * 2).coerceAtLeast(1)

        // Prefer aligning to the trailing edge of the anchor, clamped inside screen margins.
        val preferredX = if (layoutDirection == LayoutDirection.Ltr) {
            anchorBounds.right - menuWidth
        } else {
            anchorBounds.left
        }
        val maxX = (windowSize.width - menuWidth - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val menuX = preferredX.coerceIn(edgeMarginPx, maxX)

        // Prefer opening below the anchor; flip above if insufficient room below.
        val spaceBelow = windowSize.height - anchorBounds.bottom - verticalGapPx - edgeMarginPx
        val spaceAbove = anchorBounds.top - verticalGapPx - edgeMarginPx
        val openBelow = spaceBelow >= menuHeight || spaceBelow >= spaceAbove

        val rawY = if (openBelow) {
            anchorBounds.bottom + verticalGapPx
        } else {
            anchorBounds.top - verticalGapPx - menuHeight
        }
        val maxY = (windowSize.height - menuHeight - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val menuY = rawY.coerceIn(edgeMarginPx, maxY)

        val anchorCenterX = (anchorBounds.left + anchorBounds.right) / 2f
        val pivotX = ((anchorCenterX - menuX) / menuWidth.toFloat()).coerceIn(0.15f, 0.85f)
        val pivotY = if (openBelow) 0f else 1f
        onPositionCalculated(TransformOrigin(pivotX, pivotY))

        return IntOffset(menuX - shadowPaddingPx, menuY - shadowPaddingPx)
    }
}

/** Aquamorphic bubble floating-island menu: 18dp large radius + [aquamorphicShadow] two-layer diffuse shadow + anchor-driven spring scale fade-in. */
@Composable
fun GyroFloatingMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    minWidth: Dp = 136.dp,
    maxWidth: Dp = 200.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Do not use MutableTransitionState for visibility: it only records a boolean progress, so closing before the enter
    // animation finishes counts as already at the target state and removes the Popup immediately -- visually the menu just disappears with no exit animation.
    // Animatable stops at an intermediate value when interrupted and the next animateTo continues from there, so closing mid-flight really retracts
    // and reopening while closing expands from that intermediate value.
    var mounted by remember { mutableStateOf(expanded) }
    val scale = remember { Animatable(0.84f) }
    val alpha = remember { Animatable(0f) }

    LaunchedEffect(expanded) {
        if (expanded) mounted = true
        coroutineScope {
            launch {
                scale.animateTo(
                    targetValue = if (expanded) 1f else 0.84f,
                    animationSpec = if (expanded) {
                        spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = 900f,
                            visibilityThreshold = 0.001f,
                        )
                    } else {
                        tween(durationMillis = 120, easing = FastOutSlowInEasing)
                    },
                )
            }
            launch {
                alpha.animateTo(
                    targetValue = if (expanded) 1f else 0f,
                    animationSpec = if (expanded) {
                        tween(durationMillis = 110, easing = LinearOutSlowInEasing)
                    } else {
                        tween(durationMillis = 90, easing = FastOutSlowInEasing)
                    },
                )
            }
        }
        // Remove the window only after the exit animation finishes; a new expanded change cancels this path.
        if (!expanded) mounted = false
    }

    if (mounted) {
        val density = LocalDensity.current
        val transformOriginState = remember { mutableStateOf(TransformOrigin(0.85f, 0f)) }
        val positionProvider = remember(density) {
            GyroFloatingMenuPositionProvider(
                density = density,
                onPositionCalculated = { transformOriginState.value = it },
            )
        }
        val containerColor = if (GyroColors.IsDark) GyroColors.PanelCardElevated else GyroColors.Surface

        Popup(
            popupPositionProvider = positionProvider,
            onDismissRequest = onDismissRequest,
            properties = PopupProperties(focusable = true),
        ) {
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = scale.value
                        scaleY = scale.value
                        this.alpha = alpha.value
                        this.transformOrigin = transformOriginState.value
                    }
                    .padding(FloatingMenuShadowPadding),
            ) {
                Surface(
                    shape = FloatingMenuShape,
                    color = containerColor,
                    contentColor = GyroColors.TextPrimary,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    border = null,
                    modifier = modifier
                        .aquamorphicShadow(
                            shape = FloatingMenuShape,
                            isDark = GyroColors.IsDark,
                        )
                        .widthIn(min = minWidth, max = maxWidth),
                ) {
                    Column(
                        modifier = Modifier
                            .width(IntrinsicSize.Max)
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        content = content,
                    )
                }
            }
        }
    }
}

/** Menu item used inside [GyroFloatingMenu], with the [expressivePress] physical shrink feel. */
@Composable
fun GyroFloatingMenuItem(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    selected: Boolean = false,
    isDestructive: Boolean = false,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val contentColor = when {
        isDestructive -> GyroColors.Error
        selected -> GyroColors.PrimaryLight
        else -> GyroColors.TextPrimary
    }
    val iconTint = when {
        isDestructive -> GyroColors.Error
        selected -> GyroColors.PrimaryLight
        else -> GyroColors.TextSecondary
    }
    val itemBg = if (selected) GyroColors.Primary.copy(alpha = 0.12f) else Color.Transparent

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 40.dp)
            .expressivePress(
                interactionSource = interactionSource,
                pressedScale = 0.97f,
            )
            .clip(FloatingMenuItemShape)
            .background(itemBg)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
        }
        Text(
            text = label,
            fontSize = 14.5.sp,
            lineHeight = 20.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            Spacer(modifier = Modifier.width(10.dp))
            trailing()
        }
    }
}

/** 32dp borderless soft capsule button matching the toolbar sort chip (supports icon + label or icon-only circle). */
@Composable
fun GyroToolbarPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    label: String? = null,
    contentDescription: String? = label,
    tint: Color = GyroColors.TextSecondary,
    textColor: Color = GyroColors.TextPrimary,
    textSize: TextUnit = 12.5.sp,
    containerColor: Color = Color.Transparent,
    horizontalPadding: Dp = 6.dp,
    trailingSpacing: Dp = 2.dp,
    trailing: (@Composable () -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isIconOnly = label.isNullOrBlank() && trailing == null
    val iconSize = if (isIconOnly) 20.dp else 18.dp

    Row(
        modifier = modifier
            .height(32.dp)
            .then(if (isIconOnly) Modifier.width(32.dp) else Modifier)
            .expressivePress(
                interactionSource = interactionSource,
                pressedScale = 0.94f,
            )
            .clip(CircleShape)
            .background(containerColor)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = if (isIconOnly) 0.dp else horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(iconSize),
            )
        }
        if (!label.isNullOrBlank()) {
            if (icon != null) Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                fontSize = textSize,
                fontWeight = FontWeight.Medium,
                color = textColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(trailingSpacing))
            trailing()
        }
    }
}

/** Sort dimension option. */
data class GyroSortFieldOption<T>(
    val field: T,
    val label: String,
)

/**
 * Lightweight borderless sort entry (aligned with the ColorOS 17 fixed 'Sort' action):
 * always shows 'Sort' plus a mini double arrow instead of a low-frequency sort state label that adds noise and width jitter to the main screen.
 */
@Composable
fun GyroSortPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = stringResource(R.string.action_sort),
) {
    GyroToolbarPillButton(
        onClick = onClick,
        label = label,
        textColor = GyroColors.TextSecondary,
        textSize = 14.sp,
        containerColor = Color.Transparent,
        horizontalPadding = 8.dp,
        trailingSpacing = 3.dp,
        contentDescription = label,
        modifier = modifier.height(34.dp),
        trailing = {
            Icon(
                imageVector = GyroIcons.UnfoldMore,
                contentDescription = null,
                tint = GyroColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        },
    )
}

/** Two-cell view mode option. */
data class GyroFloatingMenuViewOption<V>(
    val value: V,
    val label: String,
    val icon: ImageVector,
)

/** Top horizontal two-cell view switch inside the menu (aligned with the ColorOS 17 COUI spec: 50dp height + 20dp icon + 4dp gap). */
@Composable
fun <V> GyroFloatingMenuViewToggleRow(
    options: List<GyroFloatingMenuViewOption<V>>,
    selectedValue: V,
    onSelect: (V) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEach { option ->
                val isSelected = option.value == selectedValue
                val interactionSource = remember { MutableInteractionSource() }
                val cardBg = if (isSelected) {
                    GyroColors.Primary.copy(alpha = 0.14f)
                } else {
                    GyroColors.SurfaceVariant.copy(alpha = 0.65f)
                }
                val contentTint = if (isSelected) GyroColors.PrimaryLight else GyroColors.TextSecondary

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .expressivePress(
                            interactionSource = interactionSource,
                            pressedScale = 0.95f,
                        )
                        .clip(FloatingMenuItemShape)
                        .background(cardBg)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelect(option.value) },
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = option.icon,
                        contentDescription = null,
                        tint = contentTint,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = option.label,
                        fontSize = 11.5.sp,
                        lineHeight = 14.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = contentTint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            thickness = 0.5.dp,
            color = GyroColors.PanelDivider,
        )
    }
}

/**
 * Generic sort bubble menu: one row per dimension with an up/down arrow next to the selected one;
 * optional [header] slot (e.g. the top two-cell view switch). Tapping an unselected dimension selects it with its default direction,
 * tapping the selected dimension flips direction; every tap applies immediately and closes the menu.
 */
@Composable
fun <T> GyroSortMenu(
    expanded: Boolean,
    options: List<GyroSortFieldOption<T>>,
    currentField: T,
    isAscending: Boolean,
    onSelectField: (T) -> Unit,
    onToggleDirection: () -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    header: (@Composable ColumnScope.() -> Unit)? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val directionCd = stringResource(
        if (isAscending) R.string.cd_sort_ascending else R.string.cd_sort_descending
    )
    val menuMinWidth = if (header != null) 208.dp else 128.dp
    val menuMaxWidth = if (header != null) 208.dp else 180.dp

    GyroFloatingMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        minWidth = menuMinWidth,
        maxWidth = menuMaxWidth,
        modifier = modifier,
    ) {
        if (header != null) {
            header()
        }
        options.forEach { option ->
            val isSelected = option.field == currentField
            GyroFloatingMenuItem(
                label = option.label,
                selected = isSelected,
                trailing = if (isSelected) {
                    {
                        Icon(
                            imageVector = if (isAscending) GyroIcons.ArrowUpward else GyroIcons.ArrowDownward,
                            contentDescription = directionCd,
                            tint = GyroColors.PrimaryLight,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else {
                    null
                },
                onClick = {
                    if (isSelected) {
                        onToggleDirection()
                    } else {
                        onSelectField(option.field)
                    }
                    onDismissRequest()
                },
            )
        }
        if (footer != null) {
            footer()
        }
    }
}
