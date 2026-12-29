package dev.gyro.core.designsystem.component.overlay
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroPlayer
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroButtonStyle

/**
 * 统一规范的弹窗容器，收口圆角（20dp）、表面底色与标题/正文色阶，
 * 避免业务页面各自调用默认 Material3 [AlertDialog] 造成暗/浅色割裂。
 */
@Composable
fun GyroAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    shape: Shape = GyroShapes.Dialog,
    containerColor: Color = GyroColors.PanelCardElevated,
) {
    // Translucent landscape player sheets override PanelCardElevated to 13% white alpha;
    // dialogs must always sit on an opaque surface so inputs and text stay legible over video.
    val resolvedContainerColor = if (containerColor.alpha < 0.99f) {
        GyroPlayer.Tokens.sheetBackground
    } else {
        containerColor
    }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            Box(
                modifier = Modifier.heightIn(min = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                confirmButton()
            }
        },
        modifier = modifier,
        dismissButton = dismissButton?.let { button ->
            {
                Box(
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    button()
                }
            }
        },
        icon = icon,
        title = title?.let { { ProvideTextStyle(GyroTypography.DialogTitle, it) } },
        text = text?.let { { ProvideTextStyle(GyroTypography.Body, it) } },
        shape = shape,
        containerColor = resolvedContainerColor,
        iconContentColor = GyroColors.PrimaryLight,
        titleContentColor = GyroColors.TextPrimary,
        textContentColor = GyroColors.TextSecondary,
    )
}

/**
 * 统一确认弹窗：自动应用标题/正文规范字号，并使用胶囊 [GyroButton] 作为主确认按钮（支持危险操作红底）。
 */
@Composable
fun GyroConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dismissText: String? = null,
    isDestructive: Boolean = false,
    icon: (@Composable () -> Unit)? = null,
    messageMaxLines: Int = Int.MAX_VALUE,
) {
    GyroAlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        icon = icon,
        title = {
            Text(
                text = title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Text(
                text = message,
                maxLines = messageMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
        },
        confirmButton = {
            GyroButton(
                text = confirmText,
                onClick = onConfirm,
                style = if (isDestructive) GyroButtonStyle.Destructive else GyroButtonStyle.Primary,
                height = 38.dp,
                contentPadding = PaddingValues(horizontal = 16.dp),
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = dismissText ?: stringResource(R.string.action_cancel),
                    color = GyroColors.TextSecondary,
                )
            }
        },
    )
}

/**
 * 技术/引擎状态柔和胶囊徽标（如 HW+、Anime4K、HDR、Live）：
 * 使用薄荷绿软透明底 + 高对比翡翠绿文字，兼顾舒适观感与技术辨识度。
 */
@Composable
fun GyroTechBadge(
    text: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = GyroShapes.Badge,
        color = GyroColors.AccentGreenContainer,
    ) {
        Text(
            text = text,
            style = GyroTypography.Badge,
            color = GyroColors.AccentGreenStrong,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
