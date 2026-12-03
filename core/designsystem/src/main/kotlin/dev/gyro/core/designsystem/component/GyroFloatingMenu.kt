package dev.gyro.core.designsystem.component

import android.os.SystemClock
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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

/** 菜单打开后忽略「外部点击」的窗口时长，覆盖进场动画。 */
const val MenuDismissGuardMillis = 250L

/**
 * 给 focusable Popup 的 onDismissRequest 加一层「刚打开」守卫。
 *
 * focusable 的 Popup 会接管窗口外触摸：快速二连击时第二击落在锚点按钮上，但会被菜单窗口
 * 当成外部点击直接 dismiss —— 进场动画刚开始就被收回，视觉上就是菜单闪一下。刚打开的
 * [MenuDismissGuardMillis] 内忽略 dismiss，菜单项自身的点击不受影响。
 */
@Composable
fun rememberMenuDismissGuard(
    expanded: Boolean,
    guardMillis: Long = MenuDismissGuardMillis,
    onDismissRequest: () -> Unit,
): () -> Unit {
    val openedAt = remember(expanded) { SystemClock.uptimeMillis() }
    val currentDismiss = rememberUpdatedState(onDismissRequest)
    return remember(expanded, openedAt, guardMillis) {
        {
            if (SystemClock.uptimeMillis() - openedAt >= guardMillis) {
                currentDismiss.value()
            }
        }
    }
}

/**
 * 水生无尖角气泡浮岛菜单：18dp 大圆角 + [aquamorphicShadow] 双层弥散阴影 + 锚点弹簧缩放淡入。
 */
@Composable
fun GyroFloatingMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    minWidth: Dp = 136.dp,
    maxWidth: Dp = 200.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val expandedState = remember { MutableTransitionState(false) }
    expandedState.targetState = expanded

    if (expandedState.currentState || expandedState.targetState) {
        val density = LocalDensity.current
        val guardedDismiss = rememberMenuDismissGuard(expanded, onDismissRequest = onDismissRequest)
        val transformOriginState = remember { mutableStateOf(TransformOrigin(0.85f, 0f)) }
        val positionProvider = remember(density) {
            GyroFloatingMenuPositionProvider(
                density = density,
                onPositionCalculated = { transformOriginState.value = it },
            )
        }
        val containerColor = if (GyroColors.IsDark) GyroColors.PanelCardElevated else GyroColors.Surface
        val transition = rememberTransition(expandedState, label = "GyroFloatingMenuTransition")
        val scale by transition.animateFloat(
            transitionSpec = {
                if (false isTransitioningTo true) {
                    spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = 900f,
                        visibilityThreshold = 0.001f,
                    )
                } else {
                    tween(durationMillis = 120, easing = FastOutSlowInEasing)
                }
            },
            label = "GyroFloatingMenuScale",
        ) { isExpanded ->
            if (isExpanded) 1f else 0.84f
        }
        val alpha by transition.animateFloat(
            transitionSpec = {
                if (false isTransitioningTo true) {
                    tween(durationMillis = 110, easing = LinearOutSlowInEasing)
                } else {
                    tween(durationMillis = 90, easing = FastOutSlowInEasing)
                }
            },
            label = "GyroFloatingMenuAlpha",
        ) { isExpanded ->
            if (isExpanded) 1f else 0f
        }

        Popup(
            popupPositionProvider = positionProvider,
            onDismissRequest = guardedDismiss,
            properties = PopupProperties(focusable = true),
        ) {
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        this.alpha = alpha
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

/**
 * [GyroFloatingMenu] 内部菜单项，自带 [expressivePress] 物理微缩手感。
 */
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

/**
 * 与工具条排序胶囊同款的 32dp 无框软胶囊按钮（支持「图标+文字」或纯图标圆形）。
 */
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

/**
 * 排序维度选项。
 */
data class GyroSortFieldOption<T>(
    val field: T,
    val label: String,
)

/**
 * 轻量无底色排序入口（对齐 ColorOS 17「排序 ↕」固定动作入口）：
 * 固定显示「排序」+ 迷你双箭头，避免低频排序状态词在主界面制造视觉噪音与宽度抖动。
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

/**
 * 视图模式双格选项。
 */
data class GyroFloatingMenuViewOption<V>(
    val value: V,
    val label: String,
    val icon: ImageVector,
)

/**
 * 菜单顶部横向双格视图切换（对齐 ColorOS 17 COUI 50dp 高度 + 20dp 图标 + 4dp 间距规范）。
 */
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
 * 通用排序气泡菜单：1 维 1 行，当前选中维度右侧显示 ↑/↓ 箭头；
 * 可选 [header] 插槽（如顶部横向双格视图切换），点击未选中维度切换到该维度默认方向，
 * 再次点击已选中维度翻转方向，每次点击立即生效并自动关闭。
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
