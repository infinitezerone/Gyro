package dev.gyro.core.ui

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.component.media.GyroFolderIcon
import dev.gyro.core.designsystem.component.control.expressivePress
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.UserSettings

/**
 * 文件夹显示模式：网格或列表。
 */
enum class FolderViewMode {
    GRID,
    LIST;

    fun toSettingsValue(): String = when (this) {
        GRID -> UserSettings.VIEW_MODE_GRID
        LIST -> UserSettings.VIEW_MODE_LIST
    }

    companion object {
        fun fromSettingsValue(raw: String, default: FolderViewMode = GRID): FolderViewMode = when (raw) {
            UserSettings.VIEW_MODE_GRID -> GRID
            UserSettings.VIEW_MODE_LIST -> LIST
            else -> default
        }
    }
}

/**
 * 文件夹网格项展示模型。
 */
data class LocalFolderGridItem(
    val id: String,
    val name: String,
    val subtitle: String,
    val previewUriString: String?,
    val countBadge: Int,
    val onClick: () -> Unit,
    /** 文件夹身份，用于长按隐藏；显示名在 [name] 里。 */
    val folderId: FolderId? = null,
    val placeholderIcon: ImageVector? = null,
)

/**
 * 半打开文件夹网格卡片（独立文件夹图形 + 下置标题信息）：
 *
 * 1. 【上部拟物文件夹主体】：
 *    - 【矮后背板】：紧凑垫在下半部，纯作背部依托；
 *    - 【中间视频封面（呼之欲出）】：高达 108dp，无角标遮挡，纯净大面积展现画面主角；
 *    - 【带左上角 Tab 的倒梯形前袋】：上宽下窄向前张开，干净纯粹地扣住封面底部。
 * 2. 【下部独立文字排版】：
 *    - 文件夹名称与视频统计独立排列在文件夹卡片下方，排版通透规整，与 macOS / iOS / 系统相册网格规范完全契合。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FolderGridCard(
    name: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconModifier: Modifier = Modifier,
    previewUriString: String? = null,
    placeholderIcon: ImageVector = GyroIcons.Movie,
    countBadge: Int = 0,
    interactive: Boolean = true,
    onLongClick: (() -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (interactive) {
                    Modifier
                        .expressivePress(
                            interactionSource = interactionSource,
                            pressedScale = 0.97f,
                        )
                        .combinedClickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Button,
                            onClick = onClick,
                            onLongClick = onLongClick,
                        )
                } else {
                    Modifier
                }
            )
    ) {
        // -------------------------------------------------------------
        // 上部：文件夹拟物立体图标 (Folder Graphic Icon - 100dp 精致图标比例，拒绝扁宽拉伸)
        // -------------------------------------------------------------
        // Keep outer layout at 100x84dp while expanding the sharedBounds GraphicsLayer to 116x100dp
        // so GyroFolderIcon's front-flap dropShadow is never clipped during list/grid transitions.
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .size(width = 100.dp, height = 84.dp)
                .wrapContentSize(unbounded = true, align = Alignment.Center)
                .then(iconModifier)
                .size(width = 116.dp, height = 100.dp),
            contentAlignment = Alignment.Center,
        ) {
            FolderCardIcon(
                previewUriString = previewUriString,
                placeholderIcon = placeholderIcon,
            )
        }

        Spacer(modifier = Modifier.height(7.dp))

        // -------------------------------------------------------------
        // 下部：文件夹名称与统计信息（与 MediaFolderGridCard 字阶保持一致）
        // -------------------------------------------------------------
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = name,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
                color = GyroColors.TextPrimary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = subtitle,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                color = GyroColors.TextSecondary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Pure skeuomorphic 3D folder graphic (`100dp x 84dp`) without label text, shared by [FolderGridCard]
 * and the foreground launch-transition ghost overlay.
 */
@Composable
fun FolderCardIcon(
    modifier: Modifier = Modifier,
    previewUriString: String? = null,
    placeholderIcon: ImageVector = GyroIcons.Movie,
) {
    val thumbnailUri: Uri? = remember(previewUriString) {
        previewUriString?.takeIf { it.isNotBlank() }?.toUri()
    }
    GyroFolderIcon(
        modifier = modifier,
        placeholderIcon = placeholderIcon,
        previewContent = thumbnailUri?.let { uri ->
            {
                // Share the default 320x180 size key with VideoCard so folder covers and video
                // items reuse the same memory and disk cache entries without placeholder flicker.
                VideoThumbnail(
                    uri = uri,
                    crossfade = false,
                    showPlaceholder = false,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        },
    )
}
