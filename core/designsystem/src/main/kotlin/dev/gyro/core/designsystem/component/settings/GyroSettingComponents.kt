package dev.gyro.core.designsystem.component.settings
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import kotlin.math.abs
import dev.gyro.core.designsystem.component.control.SLIDER_EMIT_INTERVAL_MS
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import dev.gyro.core.designsystem.component.overlay.GyroInfoTooltipIcon
import dev.gyro.core.designsystem.component.overlay.parseGyroHexColor

/**
 * 统一的分组卡片容器：圆角 12dp、细描边与深色浮层底色，消除散乱卡片堆叠。
 */
@Composable
fun GyroSettingsGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = GyroShapes.Group,
        color = GyroColors.PanelCard,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            content = content,
        )
    }
}

/**
 * 分组内部细分割线，支持与带图标行左对齐的缩进。
 */
@Composable
fun GyroGroupDivider(
    modifier: Modifier = Modifier,
    insetStart: Dp = 16.dp,
    insetEnd: Dp = 16.dp,
) {
    HorizontalDivider(
        modifier = modifier.padding(start = insetStart, end = insetEnd),
        thickness = 0.5.dp,
        color = GyroColors.PanelDivider,
    )
}

/**
 * 技术状态轻徽标：标记当前选项值正由用户的 `mpv.conf` 显式配置接管。
 */
@Composable
fun GyroMpvConfBadge(
    modifier: Modifier = Modifier,
) {
    val textColor = if (GyroColors.IsMonochrome) {
        GyroColors.TextSecondary
    } else {
        GyroColors.AccentGreenStrong
    }
    val containerColor = if (GyroColors.IsMonochrome) {
        GyroColors.PanelTrack
    } else {
        GyroColors.AccentGreenContainer
    }
    Box(
        modifier = modifier
            .clip(GyroShapes.Badge)
            .background(containerColor)
            .padding(
                horizontal = GyroDimens.BadgePaddingHorizontal,
                vertical = GyroDimens.BadgePaddingVertical,
            ),
    ) {
        Text(
            text = "mpv.conf",
            style = GyroTypography.Badge,
            color = textColor,
            maxLines = 1,
        )
    }
}

/**
 * 页面级提示横幅：当用户 `mpv.conf` 中定义了与当前页面相关的配置项时展示。
 */
@Composable
fun GyroMpvConfBanner(
    overriddenKeys: Collection<String>,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    if (overriddenKeys.isEmpty()) return
    val keysText = remember(overriddenKeys) { overriddenKeys.sorted().joinToString(", ") }
    val containerColor = if (GyroColors.IsMonochrome) {
        GyroColors.PanelCard
    } else {
        GyroColors.AccentGreenContainer.copy(alpha = 0.45f)
    }
    val accentColor = if (GyroColors.IsMonochrome) {
        GyroColors.TextSecondary
    } else {
        GyroColors.AccentGreenStrong
    }
    Surface(
        shape = GyroShapes.Group,
        color = containerColor,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(GyroShapes.Group)
            .then(
                if (onClick != null) {
                    Modifier.clickable(role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                }
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = GyroIcons.Tune,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(18.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.mpv_config_banner_title, keysText),
                    style = GyroTypography.Subtitle,
                    fontWeight = FontWeight.Medium,
                    color = GyroColors.TextPrimary,
                )
                Text(
                    text = subtitle,
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                )
            }
            if (onClick != null) {
                Icon(
                    imageVector = GyroIcons.ChevronRight,
                    contentDescription = null,
                    tint = GyroColors.TextMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/**
 * 分区标题行，可选右侧重置/辅助文本按钮。
 *
 * 动作按钮的「是否可点」与「是否占位」是两件事：按钮自带 2dp 纵向内边距，若在不可用时直接
 * 不渲染，整行会比可点击时矮 4dp —— 「重置」恰好在用户把值调离默认值的那一刻出现，行高跳变
 * 会把下方滑杆/推子顶走，等于拖动中从手指底下抽走控件。因此标题补齐同样的纵向内边距，
 * 让两种状态的行高恒等，同时用 alpha 而非移除来表达禁用。
 */
@Composable
fun GyroSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    actionEnabled: Boolean = true,
    showMpvConfBadge: Boolean = false,
    infoTooltip: String? = null,
    horizontalPadding: Dp = 20.dp,
) {
    // 动作位存在即占位，与 actionEnabled 无关。
    val actionClick = onActionClick ?: {}
    val hasActionSlot = actionLabel != null && onActionClick != null
    val actionSlotVerticalPadding = 2.dp

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f, fill = false),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(GyroDimens.InlineGap),
        ) {
            Text(
                text = title,
                style = GyroTypography.SectionHeader,
                color = GyroColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .then(
                        if (hasActionSlot) {
                            Modifier.padding(vertical = actionSlotVerticalPadding)
                        } else {
                            Modifier
                        },
                    ),
            )
            if (showMpvConfBadge) {
                GyroMpvConfBadge()
            }
            if (!infoTooltip.isNullOrBlank()) {
                GyroInfoTooltipIcon(
                    text = infoTooltip,
                    iconSize = 15.dp,
                    touchTargetSize = 24.dp,
                )
            }
        }
        if (hasActionSlot) {
            Text(
                text = actionLabel.orEmpty(),
                style = GyroTypography.SectionHeader,
                color = GyroColors.PrimaryLight,
                maxLines = 1,
                modifier = Modifier
                    .alpha(if (actionEnabled) 1f else 0f)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(
                        enabled = actionEnabled,
                        role = Role.Button,
                        onClick = actionClick,
                    )
                    .padding(horizontal = 6.dp, vertical = actionSlotVerticalPadding)
                    .then(if (actionEnabled) Modifier else Modifier.clearAndSetSemantics {}),
            )
        }
    }
}

/**
 * 统一尺寸与配色的开关控件；配合 [GyroSwitchRow] 时传 `onCheckedChange = null` 让整行统一响应点击。
 */
@Composable
fun GyroSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = GyroColors.OnPrimary,
            checkedTrackColor = GyroColors.Primary,
            uncheckedThumbColor = GyroColors.TextSecondary,
            uncheckedTrackColor = GyroColors.PanelTrack,
            uncheckedBorderColor = Color.Transparent,
            disabledCheckedThumbColor = GyroColors.OnPrimary.copy(alpha = 0.6f),
            disabledCheckedTrackColor = GyroColors.Primary.copy(alpha = 0.4f),
            disabledUncheckedThumbColor = GyroColors.TextMuted,
            disabledUncheckedTrackColor = GyroColors.PanelTrack.copy(alpha = 0.5f),
            disabledUncheckedBorderColor = Color.Transparent,
        ),
        modifier = modifier.scale(0.84f),
    )
}

/**
 * 标准开关行：强制整行可点击切换，消除局部才能点开关的割裂感。
 */
@Composable
fun GyroSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    infoTooltip: String? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .alpha(if (enabled) 1f else 0.42f)
            .clickable(enabled = enabled, role = Role.Switch) { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingContent != null) {
            leadingContent()
            Spacer(modifier = Modifier.width(GyroDimens.IconGap))
        }
        GyroRowIconAndLabel(
            title = title,
            subtitle = subtitle,
            icon = if (leadingContent == null) icon else null,
            titleColor = GyroColors.TextPrimary,
            iconTint = GyroColors.TextSecondary,
            modifier = Modifier.weight(1f),
        )
        if (!infoTooltip.isNullOrBlank()) {
            Spacer(modifier = Modifier.width(6.dp))
            GyroInfoTooltipIcon(text = infoTooltip)
        }
        Spacer(modifier = Modifier.width(12.dp))
        GyroSwitch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
    }
}

/**
 * 标准导航/状态展示行：左侧图标与标题，右侧当前状态摘要（非默认可高亮）与右箭头。
 */
@Composable
fun GyroNavigationRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    valueHighlighted: Boolean = false,
    subtitle: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    showChevron: Boolean = true,
    badge: (@Composable () -> Unit)? = null,
) {
    val accentTint = if (valueHighlighted) GyroColors.PrimaryLight else GyroColors.TextSecondary
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val trailingMaxWidth = computeTrailingMaxWidth(
            rowWidth = maxWidth,
            fraction = 0.42f,
            hardMax = 180.dp,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .alpha(if (enabled) 1f else 0.42f)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GyroRowIconAndLabel(
                title = title,
                subtitle = subtitle,
                icon = icon,
                titleColor = GyroColors.TextPrimary,
                iconTint = accentTint,
                modifier = Modifier.weight(1f),
            )
            if (value != null || badge != null || showChevron) {
                Spacer(modifier = Modifier.width(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.widthIn(max = trailingMaxWidth),
                ) {
                    if (value != null) {
                        Text(
                            text = value,
                            style = GyroTypography.RowValue,
                            fontWeight = if (valueHighlighted) FontWeight.Medium else FontWeight.Normal,
                            color = if (valueHighlighted) {
                                GyroColors.PrimaryLight
                            } else {
                                GyroColors.TextSecondary
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    badge?.invoke()
                    if (showChevron) {
                        Icon(
                            imageVector = GyroIcons.ChevronRight,
                            contentDescription = null,
                            tint = GyroColors.TextSecondary.copy(alpha = 0.55f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 标准单选行：高亮选中底色与主文字，右侧统一 ✓ 标记。
 */
@Composable
fun GyroRadioRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .alpha(if (enabled) 1f else 0.42f)
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GyroRowIconAndLabel(
            title = title,
            subtitle = subtitle,
            icon = icon,
            titleColor = if (selected) GyroColors.PrimaryLight else GyroColors.TextPrimary,
            iconTint = if (selected) GyroColors.PrimaryLight else GyroColors.TextSecondary,
            titleWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Spacer(modifier = Modifier.width(12.dp))
            Icon(
                imageVector = GyroIcons.Check,
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * 统一筛选/预设圆角胶囊芯片；[dotColor] 用于颜色选项：填充实际颜色，
 * 全透明色自然呈现为空心圈（表示「无」）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GyroChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    dotColor: Color? = null,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
) {
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        ) {
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(dotColor, CircleShape)
                        .border(1.dp, GyroColors.TextMuted.copy(alpha = 0.6f), CircleShape),
                )
            }
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = if (selected) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = label,
                style = GyroTypography.Subtitle,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) GyroColors.PrimaryLight else GyroColors.TextPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    val containerColor = if (selected) GyroColors.Primary.copy(alpha = 0.20f) else GyroColors.PanelCardElevated
    val border = if (selected) BorderStroke(1.dp, GyroColors.Primary) else null

    if (onLongClick != null) {
        Surface(
            shape = GyroShapes.Chip,
            color = containerColor,
            border = border,
            modifier = modifier
                .height(34.dp)
                .clip(GyroShapes.Chip)
                .combinedClickable(
                    enabled = enabled,
                    onClick = onClick,
                    onLongClick = onLongClick,
                ),
            content = content,
        )
    } else {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = GyroShapes.Chip,
            color = containerColor,
            border = border,
            modifier = modifier.height(34.dp),
            content = content,
        )
    }
}

/**
 * 单行横向滚动的颜色选择行：预设色带实际颜色色点，尾部的自定义 chip
 * 色点始终显示当前生效颜色（透明色呈空心圈，即「无」）。
 */
@Composable
fun GyroColorChipRow(
    presets: List<Pair<String, String>>,
    currentHex: String,
    customLabel: String,
    onSelect: (String) -> Unit,
    onCustom: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isCustom = presets.none { currentHex.equals(it.first, ignoreCase = true) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        presets.forEach { (hex, label) ->
            GyroChip(
                label = label,
                selected = currentHex.equals(hex, ignoreCase = true),
                onClick = { onSelect(hex) },
                dotColor = parseGyroHexColor(hex, Color.White),
            )
        }
        GyroChip(
            label = customLabel,
            selected = isCustom,
            onClick = onCustom,
            dotColor = parseGyroHexColor(currentHex, Color.White),
        )
    }
}

/**
 * 渐进式披露核心折叠容器：默认只呈现标题与当前摘要，点击后平滑展开低频或微调内容。
 */
@Composable
fun GyroExpandableSection(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    summaryHighlighted: Boolean = false,
    showMpvConfBadge: Boolean = false,
    icon: ImageVector? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "ExpandChevronRotation",
    )

    Column(modifier = modifier.fillMaxWidth()) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val trailingMaxWidth = computeTrailingMaxWidth(
                rowWidth = maxWidth,
                fraction = if (showMpvConfBadge) 0.50f else 0.42f,
                hardMax = if (showMpvConfBadge) 232.dp else 180.dp,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClick = onToggle)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GyroRowIconAndLabel(
                    title = title,
                    subtitle = null,
                    icon = icon,
                    titleColor = GyroColors.TextPrimary,
                    iconTint = if (summaryHighlighted) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.widthIn(max = trailingMaxWidth),
                ) {
                    if (showMpvConfBadge) {
                        GyroMpvConfBadge()
                    }
                    if (summary != null) {
                        Text(
                            text = summary,
                            style = GyroTypography.RowValue,
                            fontWeight = if (summaryHighlighted) FontWeight.Medium else FontWeight.Normal,
                            color = if (summaryHighlighted) {
                                GyroColors.PrimaryLight
                            } else {
                                GyroColors.TextSecondary
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    Icon(
                        imageVector = GyroIcons.ChevronRight,
                        contentDescription = null,
                        tint = GyroColors.TextSecondary.copy(alpha = 0.6f),
                        modifier = Modifier
                            .size(18.dp)
                            .rotate(chevronRotation),
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = tween(200)) + fadeIn(animationSpec = tween(180)),
            exit = shrinkVertically(animationSpec = tween(160)) + fadeOut(animationSpec = tween(120)),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                GyroGroupDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    content = content,
                )
            }
        }
    }
}

/**
 * 统一连续微调行：上行标签 + 等宽当前数值；下行 `-` 步进 + 带基准吸附的滑块 + `+` 步进。
 */
@Composable
fun GyroFineTuneSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onValueChangeFinished: ((Float) -> Unit)? = null,
    step: Float = 1f,
    snapValue: Float? = null,
    snapThreshold: Float = 0f,
    isModified: Boolean = false,
    centeredZero: Boolean = false,
    showMpvConfBadge: Boolean = false,
    onStepDown: (() -> Unit)? = null,
    onStepUp: (() -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    var lastSliderReported by remember(value) { mutableFloatStateOf(value) }
    val clampedSliderValue = value.coerceIn(valueRange.start, valueRange.endInclusive)

    // 与竖向推子同一策略：拖动期间用本地值跟手，下发节流，抬手强制落地；
    // 若调用方传入 onValueChangeFinished，则把 DataStore 等持久化写入收敛到抬手 / 点按 / 步进。
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)
    var dragValue by remember { mutableStateOf<Float?>(null) }
    var isDragging by remember { mutableStateOf(false) }
    var lastEmitAtMs by remember { mutableLongStateOf(0L) }
    val displayValue = (dragValue ?: clampedSliderValue)
        .coerceIn(valueRange.start, valueRange.endInclusive)

    fun emit(resolved: Float, immediate: Boolean) {
        dragValue = resolved
        val now = SystemClock.uptimeMillis()
        if (immediate || now - lastEmitAtMs >= SLIDER_EMIT_INTERVAL_MS) {
            lastEmitAtMs = now
            latestOnValueChange(resolved)
        }
    }

    LaunchedEffect(value) {
        if (!isDragging && dragValue != null) dragValue = null
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f, fill = false),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(GyroDimens.InlineGap),
            ) {
                Text(
                    text = label,
                    style = GyroTypography.SectionHeader,
                    color = GyroColors.TextSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (showMpvConfBadge) {
                    GyroMpvConfBadge()
                }
            }
            Text(
                text = valueText,
                style = GyroTypography.RowValue,
                fontWeight = FontWeight.SemiBold,
                color = if (isModified) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(start = 8.dp),
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FineTuneStepButton(
                symbol = "\u2212",
                onClick = {
                    if (onStepDown != null) {
                        onStepDown()
                    } else {
                        val next = (value - step).coerceIn(valueRange.start, valueRange.endInclusive)
                        onValueChange(next)
                        latestOnValueChangeFinished?.invoke(next)
                    }
                },
            )

            SleekFineTuneSlider(
                value = displayValue,
                valueRange = valueRange,
                snapValue = snapValue,
                snapThreshold = snapThreshold,
                centeredZero = centeredZero,
                onValueChange = { resolved, immediate ->
                    val crossedSnap = snapValue != null &&
                        abs(resolved - snapValue) < 1e-4f &&
                        abs(lastSliderReported - snapValue) >= 1e-4f
                    if (crossedSnap) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    lastSliderReported = resolved
                    emit(resolved, immediate)
                },
                onDragStart = { isDragging = true },
                onDragEnd = {
                    isDragging = false
                    // 节流窗口内抬手的最后一次移动必须补发，否则值会停在上一档。
                    val finalValue = dragValue
                    if (finalValue != null) {
                        latestOnValueChange(finalValue)
                        latestOnValueChangeFinished?.invoke(finalValue)
                    }
                    lastEmitAtMs = SystemClock.uptimeMillis()
                },
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 3.dp),
            )

            FineTuneStepButton(
                symbol = "+",
                onClick = {
                    if (onStepUp != null) {
                        onStepUp()
                    } else {
                        val next = (value + step).coerceIn(valueRange.start, valueRange.endInclusive)
                        onValueChange(next)
                        latestOnValueChangeFinished?.invoke(next)
                    }
                },
            )
        }
    }
}

@Composable
private fun SleekFineTuneSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    snapValue: Float?,
    snapThreshold: Float,
    onValueChange: (value: Float, immediate: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    centeredZero: Boolean = false,
    onDragStart: () -> Unit = {},
    onDragEnd: () -> Unit = {},
) {
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-5f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val snapFraction = snapValue?.let { ((it - valueRange.start) / span).coerceIn(0f, 1f) }
    val isCentered = centeredZero && valueRange.start < 0f && valueRange.endInclusive > 0f
    val zeroFraction = if (isCentered) ((0f - valueRange.start) / span).coerceIn(0f, 1f) else 0f

    var isDragging by remember { mutableStateOf(false) }
    val thumbRadiusDp by animateFloatAsState(
        targetValue = if (isDragging) 9f else 7f,
        animationSpec = tween(120),
        label = "sliderThumbRadius",
    )

    val activeColor = GyroColors.Primary
    val inactiveColor = GyroColors.PanelTrack
    val thumbColor = GyroColors.PrimaryLight
    val thumbBorderColor = GyroColors.PanelCard
    val tickColor = GyroColors.TextMuted.copy(alpha = 0.55f)

    val latestOnValueChange by rememberUpdatedState(onValueChange)
    fun resolveAtX(xPx: Float, totalWidthPx: Float, thumbPadPx: Float, immediate: Boolean = false): Float {
        val usable = (totalWidthPx - thumbPadPx * 2f).coerceAtLeast(1f)
        val f = ((xPx - thumbPadPx) / usable).coerceIn(0f, 1f)
        val raw = valueRange.start + f * span
        val resolved = if (snapValue != null &&
            snapThreshold > 0f &&
            abs(raw - snapValue) <= snapThreshold
        ) {
            snapValue
        } else {
            raw
        }
        latestOnValueChange(resolved, immediate)
        return resolved
    }

    Canvas(
        modifier = modifier
            .height(32.dp)
            .pointerInput(valueRange, snapValue, snapThreshold) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val pad = 9.dp.toPx()
                    val widthPx = size.width.toFloat()
                    var horizontalLocked = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (!horizontalLocked) {
                                onDragStart()
                                resolveAtX(change.position.x, widthPx, pad, immediate = true)
                                onDragEnd()
                            } else {
                                isDragging = false
                                onDragEnd()
                            }
                            break
                        }
                        if (!horizontalLocked) {
                            val dx = abs(change.position.x - down.position.x)
                            val dy = abs(change.position.y - down.position.y)
                            if (dy > touchSlop && dy > dx) {
                                break
                            }
                            if (dx > touchSlop && dx >= dy) {
                                horizontalLocked = true
                                isDragging = true
                                change.consume()
                                onDragStart()
                                resolveAtX(change.position.x, widthPx, pad, immediate = true)
                            }
                        } else {
                            change.consume()
                            resolveAtX(change.position.x, widthPx, pad)
                        }
                    }
                    if (isDragging) {
                        isDragging = false
                        onDragEnd()
                    }
                }
            },
    ) {
        val padPx = 9.dp.toPx()
        val trackHeightPx = 4.dp.toPx()
        val usableWidth = (size.width - padPx * 2f).coerceAtLeast(1f)
        val centerY = size.height / 2f
        val startX = padPx
        val endX = size.width - padPx
        val thumbX = startX + usableWidth * fraction
        val corner = CornerRadius(trackHeightPx / 2f, trackHeightPx / 2f)

        drawRoundRect(
            color = inactiveColor,
            topLeft = Offset(startX, centerY - trackHeightPx / 2f),
            size = Size(usableWidth, trackHeightPx),
            cornerRadius = corner,
        )

        val tickFraction = snapFraction ?: if (isCentered) zeroFraction else null
        if (tickFraction != null) {
            val tickX = startX + usableWidth * tickFraction
            drawCircle(
                color = tickColor,
                radius = 2.dp.toPx(),
                center = Offset(tickX, centerY),
            )
        }

        if (isCentered) {
            val zeroX = startX + usableWidth * zeroFraction
            val activeStart = minOf(zeroX, thumbX)
            val activeWidth = abs(thumbX - zeroX)
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(activeStart, centerY - trackHeightPx / 2f),
                size = Size(activeWidth, trackHeightPx),
                cornerRadius = corner,
            )
        } else {
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(startX, centerY - trackHeightPx / 2f),
                size = Size((thumbX - startX).coerceAtLeast(0f), trackHeightPx),
                cornerRadius = corner,
            )
        }

        val thumbRadiusPx = thumbRadiusDp.dp.toPx()
        drawCircle(
            color = thumbBorderColor,
            radius = thumbRadiusPx + 2.dp.toPx(),
            center = Offset(thumbX.coerceIn(startX, endX), centerY),
        )
        drawCircle(
            color = thumbColor,
            radius = thumbRadiusPx,
            center = Offset(thumbX.coerceIn(startX, endX), centerY),
        )
    }
}

/**
 * 抽屉顶部四格快捷瓦片按钮。
 */
@Composable
fun GyroQuickTile(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) GyroColors.Primary.copy(alpha = 0.18f) else GyroColors.PanelCard,
        modifier = modifier.height(62.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = badge?.takeIf { it.isNotBlank() } ?: label,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 标准只读信息展示行（如版本、内核信息）。
 */
@Composable
fun GyroInfoRow(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GyroRowIconAndLabel(
            title = title,
            subtitle = null,
            icon = icon,
            titleColor = GyroColors.TextPrimary,
            iconTint = GyroColors.TextSecondary,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = GyroTypography.RowValue,
            color = GyroColors.TextSecondary,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 180.dp),
        )
    }
}

/**
 * 列表内主强调动作行（如“添加外挂字幕”、“导入本地 .glsl 滤镜”、“清除播放记录”）。
 */
@Composable
fun GyroActionRow(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = GyroDimens.RowMinHeight)
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = GyroDimens.ContentInset, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GyroRowIconAndLabel(
            title = title,
            subtitle = subtitle,
            icon = icon,
            titleColor = GyroColors.PrimaryLight,
            iconTint = GyroColors.PrimaryLight,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 底部单选列表弹窗的数据项模型。
 */
data class GyroOptionItem(
    val title: String,
    val subtitle: String? = null,
    val selected: Boolean = false,
    val enabled: Boolean = true,
)

/**
 * 统一底部单选列表抽屉：淘汰全局设置里风格割裂的居中 AlertDialog。
 */
@Composable
fun GyroOptionBottomSheet(
    title: String,
    options: List<GyroOptionItem>,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dismissOnSelect: Boolean = true,
) {
    GyroBottomSheet(
        title = title,
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
        ) {
            GyroSettingsGroup {
                options.forEachIndexed { index, option ->
                    if (index > 0) GyroGroupDivider()
                    GyroRadioRow(
                        title = option.title,
                        subtitle = option.subtitle,
                        selected = option.selected,
                        enabled = option.enabled,
                        onClick = {
                            onSelect(index)
                            if (dismissOnSelect) onDismiss()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun GyroRowIconAndLabel(
    title: String,
    subtitle: String?,
    icon: ImageVector?,
    titleColor: Color,
    iconTint: Color,
    modifier: Modifier = Modifier,
    titleWeight: FontWeight = FontWeight.Medium,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = GyroTypography.RowTitle.copy(fontWeight = titleWeight),
                color = titleColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun FineTuneStepButton(
    symbol: String,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = GyroColors.PanelCardElevated,
            modifier = Modifier.size(30.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = symbol,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = GyroColors.PrimaryLight,
                )
            }
        }
    }
}

internal fun computeTrailingMaxWidth(
    rowWidth: Dp,
    fraction: Float,
    hardMax: Dp,
): Dp = minOf(hardMax, (rowWidth * fraction).coerceAtLeast(0.dp))
