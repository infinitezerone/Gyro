package dev.gyro.core.designsystem.component.media
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors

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
            lineTo(w - r, 0f)
            quadraticTo(w, 0f, w, r)
            lineTo(w - flarePx + r * 0.3f, h - r)
            quadraticTo(w - flarePx, h, w - flarePx - r, h)
            lineTo(flarePx + r, h)
            quadraticTo(flarePx, h, flarePx - r * 0.3f, h - r)
            lineTo(0f, r)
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

        val tabR = minOf(r, tabH * 0.65f, tabW * 0.5f)
        val fillet = minOf(4f, (tabH - tabR).coerceAtLeast(0f))

        val path = Path().apply {
            moveTo(0f, tabR)
            quadraticTo(0f, 0f, tabR, 0f)
            lineTo(tabW - tabR, 0f)
            quadraticTo(tabW, 0f, tabW, tabR)
            if (fillet > 0f) {
                lineTo(tabW, tabH - fillet)
                quadraticTo(tabW, tabH, tabW + fillet * 1.5f, tabH)
            } else {
                lineTo(tabW, tabH)
            }
            lineTo(w - r, tabH)
            quadraticTo(w, tabH, w, tabH + r)
            lineTo(w - flarePx + r * 0.3f, h - r)
            quadraticTo(w - flarePx, h, w - flarePx - r, h)
            lineTo(flarePx + r, h)
            quadraticTo(flarePx, h, flarePx, h - r)
            lineTo(0f, tabH)
            lineTo(0f, tabR)
            close()
        }
        return Outline.Generic(path)
    }
}

/**
 * Pure skeuomorphic 3D folder graphic (`100dp x 84dp`) without label text, shared across local
 * folder grids and remote directory grids.
 */
@Composable
fun GyroFolderIcon(
    modifier: Modifier = Modifier,
    previewContent: (@Composable () -> Unit)? = null,
) {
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

    val folderBackColor = if (isDark) Color(0xFF1A1A1E) else Color(0xFFD4D4DC)
    val dividerColor = if (isDark) Color(0xFF33333A) else Color(0xFFC0C0CA)

    Box(
        modifier = modifier
            .size(width = folderGraphicWidth, height = folderGraphicHeight),
    ) {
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
                    backFlapShape,
                ),
        )

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = 16.dp)
                .size(width = 82.dp, height = 46.dp)
                .dropShadow(shape = coverShape, shadow = coverShadow)
                .clip(coverShape)
                .background(GyroColors.Background)
                .border(
                    BorderStroke(0.8.dp, Color.White.copy(alpha = 0.22f)),
                    coverShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (previewContent != null) {
                previewContent()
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

        FolderCardFrontFlap(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter),
        )
    }
}

/**
 * Skeuomorphic tabbed front pocket flap shared between [GyroFolderIcon] and the brief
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
                frontFlapShape,
            )
            .drawWithContent {
                drawContent()
                val tabWPx = tabWidth.toPx()
                val tabHPx = tabHeight.toPx()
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
            },
    )
}
