package dev.gyro.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography

/**
 * 悬浮页面顶栏通用样式默认值。
 */
object GyroFloatingTopBarDefaults {
    @Composable
    fun actionContainerColor(): Color =
        if (GyroColors.IsDark) GyroColors.SurfaceVariant else Color.White
}

/**
 * 悬浮顶栏统一 40dp 圆形操作按钮（用于返回、搜索、刷新、新建、设置等顶栏动作）。
 */
@Composable
fun GyroFloatingTopBarActionButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = GyroColors.TextPrimary,
) {
    GyroCircleActionButton(
        onClick = onClick,
        icon = icon,
        contentDescription = contentDescription,
        modifier = modifier,
        enabled = enabled,
        size = 40.dp,
        iconSize = 20.dp,
        containerColor = GyroFloatingTopBarDefaults.actionContainerColor(),
        contentColor = tint,
        border = null,
    )
}

/**
 * 统一的悬浮沉浸式顶栏，配合 [GyroFloatingPageScaffold] 使用：
 * 左侧固定 40dp 返回圆钮，中间支持主标题 + 可选副标题与标题后缀，右侧支持动作按钮槽。
 */
@Composable
fun GyroFloatingTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    backContentDescription: String = stringResource(R.string.action_back),
    titleTrailing: (@Composable RowScope.() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GyroFloatingTopBarActionButton(
                onClick = onBack,
                icon = GyroIcons.Back,
                contentDescription = backContentDescription,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f, fill = false)) {
                Text(
                    text = title,
                    style = GyroTypography.TopBarTitle,
                    color = GyroColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = GyroTypography.Caption,
                        color = GyroColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (titleTrailing != null) {
                titleTrailing()
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = actions,
        )
    }
}
