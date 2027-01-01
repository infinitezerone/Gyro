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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors

/**
 * Inverted-trapezoid back-pocket clip shape (both sides taper inward, echoing the front pocket's perspective lines):
 * 1. the top edge extends sideways, leaving slanted side ears visible;
 * 2. both sides slant inward downward by [flareDp];
 * 3. the bottom matches the front pocket bottom.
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
 * Inverted-trapezoid front-pocket clip shape with a top-left tab (wider top, narrower bottom + signature front tab):
 * 1. the top-left rises naturally into the signature folder tab (width [tabWidthDp], height [tabHeightDp]);
 * 2. the pocket mouth extends right, both sides slanting inward like an inverted trapezoid by [flareDp];
 * 3. creates the layered physical feel of a front sleeve holding the video cover.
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

private data class FolderMaterialPalette(
    val backColor: Color,
    val dividerColor: Color,
    val frontTopColor: Color,
    val frontBottomColor: Color,
    val frontBorderColor: Color,
    val highlightAlpha: Float,
)

private fun folderMaterialPalette(isDark: Boolean): FolderMaterialPalette =
    if (isDark) {
        FolderMaterialPalette(
            backColor = Color(0xFF1A1A1E),
            dividerColor = Color(0xFF33333A),
            frontTopColor = Color(0xFF2C2C32),
            frontBottomColor = Color(0xFF242429),
            frontBorderColor = Color.White.copy(alpha = 0.14f),
            highlightAlpha = 0.35f,
        )
    } else {
        FolderMaterialPalette(
            backColor = Color(0xFFD4D4DC),
            dividerColor = Color(0xFFC0C0CA),
            frontTopColor = Color(0xFFF5F5F7),
            frontBottomColor = Color(0xFFEAEAEF),
            frontBorderColor = Color.White.copy(alpha = 0.72f),
            highlightAlpha = 0.65f,
        )
    }

/**
 * Pure skeuomorphic 3D folder graphic (`100dp x 84dp`) without label text, shared across local
 * folder grids and remote directory grids.
 */
@Composable
fun GyroFolderIcon(
    modifier: Modifier = Modifier,
    placeholderIcon: ImageVector = GyroIcons.Movie,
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
    val palette = remember(isDark) { folderMaterialPalette(isDark) }
    val coverShadow = remember(isDark) {
        Shadow(
            radius = 3.dp,
            offset = DpOffset(0.dp, 1.dp),
            alpha = if (isDark) 0.28f else 0.12f,
        )
    }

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
                .background(palette.backColor)
                .border(
                    BorderStroke(0.8.dp, palette.dividerColor),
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
                        imageVector = placeholderIcon,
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
    val palette = remember(isDark) { folderMaterialPalette(isDark) }
    val flapShadow = remember(isDark) {
        Shadow(
            radius = 4.dp,
            offset = DpOffset(0.dp, 2.dp),
            alpha = if (isDark) 0.30f else 0.12f,
        )
    }

    Box(
        modifier = modifier
            .height(frontFlapHeight)
            .dropShadow(shape = frontFlapShape, shadow = flapShadow)
            .clip(frontFlapShape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        palette.frontTopColor,
                        palette.frontBottomColor,
                    )
                )
            )
            .border(
                BorderStroke(0.8.dp, palette.frontBorderColor),
                frontFlapShape,
            )
            .drawWithContent {
                drawContent()
                val tabWPx = tabWidth.toPx()
                val tabHPx = tabHeight.toPx()
                drawLine(
                    brush = Brush.horizontalGradient(
                        listOf(
                            Color.White.copy(alpha = palette.highlightAlpha * 0.9f),
                            Color.White.copy(alpha = palette.highlightAlpha * 0.4f),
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
                            Color.White.copy(alpha = palette.highlightAlpha * 0.5f),
                            Color.White.copy(alpha = palette.highlightAlpha * 0.9f),
                            Color.White.copy(alpha = palette.highlightAlpha * 0.5f),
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

/**
 * Compact, closed 3D skeuomorphic folder graphic (`54dp x 46dp`) for list rows.
 * Shares the same material palette and pocket silhouette as [GyroFolderIcon], with a single
 * tucked default card instead of an expanded preview.
 */
@Composable
fun GyroCompactFolderIcon(
    modifier: Modifier = Modifier,
) {
    val flareWidth = 2.5.dp
    val tabWidth = 19.dp
    val tabHeight = 5.5.dp
    val backFlapShape = remember {
        FolderTrapezoidBackShape(
            flareDp = flareWidth,
            cornerRadiusDp = 5.dp,
        )
    }
    val cardShape = remember { RoundedCornerShape(4.5.dp) }
    val frontFlapShape = remember {
        FolderTabbedFrontShape(
            flareDp = flareWidth,
            tabWidthDp = tabWidth,
            tabHeightDp = tabHeight,
            cornerRadiusDp = 5.5.dp,
        )
    }

    val isDark = GyroColors.IsDark
    val palette = remember(isDark) { folderMaterialPalette(isDark) }
    val cardShadow = remember(isDark) {
        Shadow(
            radius = 2.5.dp,
            offset = DpOffset(0.dp, 0.75.dp),
            alpha = if (isDark) 0.24f else 0.10f,
        )
    }
    val flapShadow = remember(isDark) {
        Shadow(
            radius = 3.dp,
            offset = DpOffset(0.dp, 1.25.dp),
            alpha = if (isDark) 0.28f else 0.12f,
        )
    }
    val cardBrush = remember(isDark) {
        Brush.linearGradient(
            if (isDark) {
                listOf(Color(0xFF34343C), Color(0xFF202026))
            } else {
                listOf(Color(0xFFFFFFFF), Color(0xFFE4E4EC))
            }
        )
    }
    val cardBorderColor = if (isDark) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.85f)

    Box(
        modifier = modifier.size(width = 54.dp, height = 46.dp),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = 4.dp)
                .width(50.dp)
                .height(37.dp)
                .clip(backFlapShape)
                .background(palette.backColor)
                .border(BorderStroke(0.7.dp, palette.dividerColor), backFlapShape),
        )

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = 7.dp)
                .size(width = 44.dp, height = 28.dp)
                .dropShadow(shape = cardShape, shadow = cardShadow)
                .clip(cardShape)
                .background(cardBrush)
                .border(BorderStroke(0.7.dp, cardBorderColor), cardShape),
        )

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(y = (-1.5).dp)
                .fillMaxWidth()
                .height(34.dp)
                .dropShadow(shape = frontFlapShape, shadow = flapShadow)
                .clip(frontFlapShape)
                .background(
                    Brush.verticalGradient(
                        listOf(palette.frontTopColor, palette.frontBottomColor)
                    )
                )
                .border(BorderStroke(0.7.dp, palette.frontBorderColor), frontFlapShape)
                .drawWithContent {
                    drawContent()
                    val tabWPx = tabWidth.toPx()
                    val tabHPx = tabHeight.toPx()
                    drawLine(
                        brush = Brush.horizontalGradient(
                            listOf(
                                Color.White.copy(alpha = palette.highlightAlpha * 0.9f),
                                Color.White.copy(alpha = palette.highlightAlpha * 0.4f),
                            )
                        ),
                        start = Offset(0f, 0f),
                        end = Offset(tabWPx, 0f),
                        strokeWidth = 1.1.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        brush = Brush.horizontalGradient(
                            listOf(
                                Color.White.copy(alpha = palette.highlightAlpha * 0.5f),
                                Color.White.copy(alpha = palette.highlightAlpha * 0.9f),
                                Color.White.copy(alpha = palette.highlightAlpha * 0.5f),
                            )
                        ),
                        start = Offset(tabWPx + 2.5f, tabHPx),
                        end = Offset(size.width, tabHPx),
                        strokeWidth = 0.85.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                },
        )
    }
}
