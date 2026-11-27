package dev.gyro.feature.home.component

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.component.expressivePress
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.feature.home.VideoThumbnail

/**
 * 文件夹显示模式：网格或列表。
 */
enum class FolderViewMode {
    GRID,
    LIST,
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
    val folderName: String? = null,
)

/**
 * 倒梯形后袋剪裁形（两边斜线向内收束，与前袋透视斜线呼应）：
 * 1. 顶边向左右展开，提供两侧露出斜边耳朵；
 * 2. 左右两侧向下斜切收束 [flareDp]；
 * 3. 底部与前袋底部协调一致。
 */
data class FolderTrapezoidBackShape(
    private val flareDp: Dp = 4.dp,
    private val cornerRadiusDp: Dp = 7.dp,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val flarePx = with(density) { flareDp.toPx() }
        val r = with(density) { cornerRadiusDp.toPx() }
        val w = size.width
        val h = size.height

        val path = Path().apply {
            moveTo(r, 0f)
            // 顶边
            lineTo(w - r, 0f)
            // 右上圆角
            quadraticTo(w, 0f, w, r)
            // 右斜边（向下内收 flarePx）
            lineTo(w - flarePx + r * 0.3f, h - r)
            // 右下圆角
            quadraticTo(w - flarePx, h, w - flarePx - r, h)
            // 底边
            lineTo(flarePx + r, h)
            // 左下圆角
            quadraticTo(flarePx, h, flarePx - r * 0.3f, h - r)
            // 左斜边（向上展开）
            lineTo(0f, r)
            // 左上圆角
            quadraticTo(0f, 0f, r, 0f)
            close()
        }
        return Outline.Generic(path)
    }
}

/**
 * 带左上角 Tab 的倒梯形前袋剪裁形（上宽下窄 + 前置标志性 Tab）：
 * 1. 左上角自然挺拔升起标志性文件夹 Tab（宽 [tabWidthDp]，高 [tabHeightDp]）；
 * 2. 主袋口向右延伸，左右两侧呈倒梯形斜切向内收束 [flareDp]；
 * 3. 形成前置活页袋扣住视频封面的立体物理质感。
 */
data class FolderTabbedFrontShape(
    private val flareDp: Dp = 8.dp,
    private val tabWidthDp: Dp = 54.dp,
    private val tabHeightDp: Dp = 14.dp,
    private val cornerRadiusDp: Dp = 12.dp,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val flarePx = with(density) { flareDp.toPx() }
        val tabW = with(density) { tabWidthDp.toPx() }
        val tabH = with(density) { tabHeightDp.toPx() }
        val r = with(density) { cornerRadiusDp.toPx() }
        val w = size.width
        val h = size.height

        val path = Path().apply {
            // 1. Tab 左上圆角
            moveTo(0f, r)
            quadraticTo(0f, 0f, r, 0f)
            // 2. Tab 顶边
            lineTo(tabW - r, 0f)
            // 3. Tab 右上圆角
            quadraticTo(tabW, 0f, tabW, r)
            // 4. Tab 右侧下切并平滑过渡到主袋口水平线
            lineTo(tabW, tabH - 4f)
            quadraticTo(tabW, tabH, tabW + 6f, tabH)
            // 5. 主袋口平直顶边（向前拉开的开口）
            lineTo(w - r, tabH)
            // 6. 右上圆角
            quadraticTo(w, tabH, w, tabH + r)
            // 7. 右斜边（倒梯形向内收束）
            lineTo(w - flarePx + r * 0.3f, h - r)
            // 8. 右下圆角
            quadraticTo(w - flarePx, h, w - flarePx - r, h)
            // 9. 底边
            lineTo(flarePx + r, h)
            // 10. 左下圆角
            quadraticTo(flarePx, h, flarePx, h - r)
            // 11. 左斜边向上展开至 Tab 底部
            lineTo(0f, tabH)
            // 12. 回到 Tab 左侧垂直线
            lineTo(0f, r)
            close()
        }
        return Outline.Generic(path)
    }
}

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
@Composable
fun FolderGridCard(
    name: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconModifier: Modifier = Modifier,
    coverModifier: Modifier = Modifier,
    frontFlapModifier: Modifier = Modifier,
    previewUriString: String? = null,
    countBadge: Int = 0,
    interactive: Boolean = true,
    onPreviewBitmapReady: ((ImageBitmap?) -> Unit)? = null,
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
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Button,
                            onClick = onClick,
                        )
                } else {
                    Modifier
                }
            )
    ) {
        // -------------------------------------------------------------
        // 上部：文件夹拟物立体图标 (Folder Graphic Icon - 100dp 精致图标比例，拒绝扁宽拉伸)
        // -------------------------------------------------------------
        FolderCardIcon(
            previewUriString = previewUriString,
            onPreviewBitmapReady = onPreviewBitmapReady,
            coverModifier = coverModifier,
            frontFlapModifier = frontFlapModifier,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .then(iconModifier),
        )

        Spacer(modifier = Modifier.height(6.dp))

        // -------------------------------------------------------------
        // 下部：文件夹名称与统计信息（独立排列在卡片下方，规整清晰）
        // -------------------------------------------------------------
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp),
        ) {
            Text(
                text = name,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(modifier = Modifier.height(1.dp))

            Text(
                text = subtitle,
                fontSize = 11.5.sp,
                color = GyroColors.TextSecondary,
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
    previewUriString: String? = null,
    modifier: Modifier = Modifier,
    coverModifier: Modifier = Modifier,
    frontFlapModifier: Modifier = Modifier,
    isTransitionGhost: Boolean = false,
    preloadedPreviewBitmap: ImageBitmap? = null,
    onPreviewBitmapReady: ((ImageBitmap?) -> Unit)? = null,
) {
    val thumbnailUri: Uri? = remember(previewUriString) {
        previewUriString?.takeIf { it.isNotBlank() }?.toUri()
    }

    val folderGraphicWidth = 100.dp
    val folderGraphicHeight = 84.dp
    val flareWidth = 4.dp
    val coverShape = remember { RoundedCornerShape(6.dp) }
    val backFlapShape = remember {
        FolderTrapezoidBackShape(
            flareDp = flareWidth,
            cornerRadiusDp = 7.dp,
        )
    }

    val isDark = GyroColors.IsDark
    val coverShadow = remember(isDark) {
        Shadow(
            radius = 3.dp,
            offset = DpOffset(0.dp, 1.dp),
            alpha = if (isDark) 0.28f else 0.12f,
        )
    }

    // 中性白黑灰色彩层次（前盖更明亮、后背板深邃，形成真实的前后透视深度，去除旧蓝灰偏色）
    val folderBackColor = if (isDark) Color(0xFF1A1A1E) else Color(0xFFD4D4DC)
    val dividerColor = if (isDark) Color(0xFF33333A) else Color(0xFFC0C0CA)

    Box(
        modifier = modifier
            .size(width = folderGraphicWidth, height = folderGraphicHeight),
    ) {
        // Layer 1: 紧凑矮平的倒梯形斜线后背板 (Shorter Trapezoid Back Plate with Sloped Sides)
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .width(94.dp)
                .offset(y = 36.dp)
                .height(38.dp)
                .clip(backFlapShape)
                .background(folderBackColor)
                .border(
                    BorderStroke(0.8.dp, dividerColor),
                    backFlapShape
                )
        )

        // Layer 2: 夹在中间的视频封面（约四分之三露于袋口外，与前袋交错更具真实收纳纵深）
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = 16.dp)
                .then(coverModifier)
                .size(width = 82.dp, height = 46.dp)
                .dropShadow(shape = coverShape, shadow = coverShadow)
                .clip(coverShape)
                .background(GyroColors.Background)
                .border(
                    BorderStroke(0.8.dp, Color.White.copy(alpha = 0.22f)),
                    coverShape
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (preloadedPreviewBitmap != null) {
                Image(
                    bitmap = preloadedPreviewBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (thumbnailUri != null) {
                VideoThumbnail(
                    uri = thumbnailUri,
                    modifier = Modifier.fillMaxSize(),
                    crossfade = !isTransitionGhost,
                    showPlaceholder = !isTransitionGhost,
                    onBitmapLoaded = onPreviewBitmapReady,
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                if (isDark) {
                                    listOf(Color(0xFF28282E), Color(0xFF141417))
                                } else {
                                    listOf(Color(0xFFE4E4EA), Color(0xFFD0D0D8))
                                }
                            )
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = GyroIcons.Movie,
                        contentDescription = null,
                        tint = GyroColors.TextMuted.copy(alpha = 0.45f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        // Layer 3: 带左上角 Tab 的倒梯形前袋 (Clean Front Flap with Top-Left Tab)
        FolderCardFrontFlap(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .then(frontFlapModifier),
        )
    }
}

/**
 * Skeuomorphic tabbed front pocket flap shared between [FolderCardIcon] and the brief
 * foreground cover-extract transition overlay.
 */
@Composable
fun FolderCardFrontFlap(
    modifier: Modifier = Modifier,
) {
    val flareWidth = 4.dp
    val frontFlapHeight = 40.dp
    val tabWidth = 32.dp
    val tabHeight = 7.dp
    val frontFlapShape = remember {
        FolderTabbedFrontShape(
            flareDp = flareWidth,
            tabWidthDp = tabWidth,
            tabHeightDp = tabHeight,
            cornerRadiusDp = 7.dp,
        )
    }

    val isDark = GyroColors.IsDark
    val flapShadow = remember(isDark) {
        Shadow(
            radius = 4.dp,
            offset = DpOffset(0.dp, 2.dp),
            alpha = if (isDark) 0.30f else 0.12f,
        )
    }
    val highlightAlpha = if (isDark) 0.35f else 0.65f
    val frontFlapTopColor = if (isDark) Color(0xFF2C2C32) else Color(0xFFF5F5F7)
    val folderFrontColor = if (isDark) Color(0xFF242429) else Color(0xFFEAEAEF)
    val frontBorderColor = if (isDark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.72f)

    Box(
        modifier = modifier
            .height(frontFlapHeight)
            .dropShadow(shape = frontFlapShape, shadow = flapShadow)
            .clip(frontFlapShape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        frontFlapTopColor,
                        folderFrontColor,
                    )
                )
            )
            .border(
                BorderStroke(0.8.dp, frontBorderColor),
                frontFlapShape
            )
            .drawWithContent {
                drawContent()
                val tabWPx = tabWidth.toPx()
                val tabHPx = tabHeight.toPx()
                // 1. Tab 顶沿高光反光
                drawLine(
                    brush = Brush.horizontalGradient(
                        listOf(
                            Color.White.copy(alpha = highlightAlpha * 0.9f),
                            Color.White.copy(alpha = highlightAlpha * 0.4f),
                        )
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(tabWPx, 0f),
                    strokeWidth = 1.4.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                // 2. 主袋口顶沿高光反光
                drawLine(
                    brush = Brush.horizontalGradient(
                        listOf(
                            Color.White.copy(alpha = highlightAlpha * 0.5f),
                            Color.White.copy(alpha = highlightAlpha * 0.9f),
                            Color.White.copy(alpha = highlightAlpha * 0.5f),
                        )
                    ),
                    start = Offset(tabWPx + 3f, tabHPx),
                    end = Offset(size.width, tabHPx),
                    strokeWidth = 1.0.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
    )
}
