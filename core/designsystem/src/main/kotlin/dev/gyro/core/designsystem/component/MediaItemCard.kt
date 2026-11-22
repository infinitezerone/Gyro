package dev.gyro.core.designsystem.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors

/**
 * 本地视频与远程来源（SMB / WebDAV）共用的全幅平铺媒体行。
 *
 * 「左 16:9 封面槽 + 中 垂直居中紧凑标题与元数据 + 右 更多操作」，
 * 支持缩进至正文起点的极弱发丝分隔线与物理微弹性按压。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaItemCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onMoreClick: (() -> Unit)? = null,
    accentBadge: String? = null,
    durationBadge: String? = null,
    progressFraction: Float? = null,
    isCompleted: Boolean = false,
    showDivider: Boolean = false,
    thumbnail: @Composable BoxScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val activeProgress = progressFraction?.takeIf { it > 0f && !isCompleted }
    val hasProgressBar = activeProgress != null

    Column(
        modifier = modifier
            .fillMaxWidth()
            .expressivePress(
                interactionSource = interactionSource,
                pressedScale = 0.985f,
            )
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick ?: onMoreClick,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 16.dp,
                    end = if (onMoreClick != null) 8.dp else 16.dp,
                    top = 10.dp,
                    bottom = 10.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 1. 左侧 16:9 封面视觉槽
            Box(
                modifier = Modifier
                    .width(128.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(GyroColors.SurfaceVariant),
            ) {
                thumbnail()

                if (isCompleted) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(4.dp)
                            .background(Color.Black.copy(alpha = 0.72f), CircleShape)
                            .padding(4.dp),
                    ) {
                        Icon(
                            imageVector = GyroIcons.Check,
                            contentDescription = null,
                            tint = GyroColors.Primary,
                            modifier = Modifier.size(10.dp),
                        )
                    }
                }

                if (!durationBadge.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(
                                end = 4.dp,
                                bottom = if (hasProgressBar) 7.dp else 4.dp,
                            )
                            .background(Color.Black.copy(alpha = 0.76f), RoundedCornerShape(5.dp))
                            .padding(horizontal = 5.dp, vertical = 1.5.dp),
                    ) {
                        Text(
                            text = durationBadge,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }

                if (activeProgress != null) {
                    LinearProgressIndicator(
                        progress = { activeProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .align(Alignment.BottomCenter),
                        color = GyroColors.Primary,
                        trackColor = Color.White.copy(alpha = 0.22f),
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            // 2. 中部垂直居中紧凑信息区（避免单行标题与元数据之间出现大段留白）
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = GyroColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (!accentBadge.isNullOrBlank()) {
                        Text(
                            text = accentBadge,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = GyroColors.Primary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(GyroColors.Primary.copy(alpha = 0.12f))
                                .padding(horizontal = 4.5.dp, vertical = 1.dp),
                        )
                    }

                    Text(
                        text = subtitle,
                        fontSize = 12.sp,
                        color = GyroColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }

            // 3. 右侧更多操作入口
            if (onMoreClick != null) {
                IconButton(
                    onClick = onMoreClick,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = GyroIcons.MoreVert,
                        contentDescription = stringResource(R.string.cd_more_options),
                        tint = GyroColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 156.dp, end = 16.dp),
                thickness = 0.5.dp,
                color = GyroColors.PanelDivider,
            )
        }
    }
}

/**
 * 媒体卡片底部操作菜单项模型。
 */
data class MediaActionItem(
    val label: String,
    val icon: ImageVector,
    val isDestructive: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * 媒体卡片统一底部操作抽屉（由 `⋮` 按钮或长按触发）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaActionBottomSheet(
    title: String,
    subtitle: String?,
    actions: List<MediaActionItem>,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = GyroColors.PanelBackground,
        contentColor = GyroColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = GyroColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    fontSize = 12.5.sp,
                    color = GyroColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        HorizontalDivider(color = GyroColors.PanelDivider)

        actions.forEach { action ->
            val tint = if (action.isDestructive) GyroColors.Error else GyroColors.TextPrimary
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onDismiss()
                        action.onClick()
                    }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = action.icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(14.dp))
                Text(
                    text = action.label,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = tint,
                )
            }
        }

        Spacer(
            modifier = Modifier
                .navigationBarsPadding()
                .height(8.dp),
        )
    }
}
