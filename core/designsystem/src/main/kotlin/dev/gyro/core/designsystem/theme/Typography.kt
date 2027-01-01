package dev.gyro.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Gyro global typography semantic system.
 *
 * Converges font sizes, line heights, weights and tabular figures (`tnum`) for browse and settings into one semantic layer,
 * bridged to Material3 [Typography] via [GyroTheme]; later custom fonts or type scale adjustments
 * only need to replace the [GyroTypographySpec] instance to apply globally.
 */
@Immutable
data class GyroTypographySpec(
    val fontFamily: FontFamily = FontFamily.Default,
    val displayTitle: TextStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.Bold,
    ),
    val topBarTitle: TextStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Bold,
    ),
    val dialogTitle: TextStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Bold,
    ),
    val sheetTitle: TextStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Bold,
    ),
    val cardTitle: TextStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    val itemTitle: TextStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    val rowTitle: TextStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Medium,
    ),
    val body: TextStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
    ),
    val rowValue: TextStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Normal,
        fontFeatureSettings = "tnum",
    ),
    val sectionHeader: TextStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    val subtitle: TextStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Normal,
    ),
    val caption: TextStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
    ),
    val badge: TextStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = 10.5.sp,
        lineHeight = 13.sp,
        fontWeight = FontWeight.SemiBold,
    ),
) {
    fun toMaterialTypography(): Typography = Typography(
        headlineSmall = displayTitle,
        titleLarge = topBarTitle,
        titleMedium = cardTitle,
        titleSmall = rowTitle,
        bodyLarge = itemTitle,
        bodyMedium = body,
        bodySmall = subtitle,
        labelLarge = rowTitle,
        labelMedium = sectionHeader,
        labelSmall = badge,
    )
}

val DefaultGyroTypographySpec = GyroTypographySpec()

val ExpressiveGyroTypographySpec = GyroTypographySpec(
    displayTitle = TextStyle(
        fontFamily = FontFamily.Default,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.3).sp,
    ),
    topBarTitle = TextStyle(
        fontFamily = FontFamily.Default,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.2).sp,
    ),
    dialogTitle = TextStyle(
        fontFamily = FontFamily.Default,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        fontWeight = FontWeight.ExtraBold,
    ),
    sheetTitle = TextStyle(
        fontFamily = FontFamily.Default,
        fontSize = 17.sp,
        lineHeight = 23.sp,
        fontWeight = FontWeight.ExtraBold,
    ),
    cardTitle = TextStyle(
        fontFamily = FontFamily.Default,
        fontSize = 15.5.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Bold,
    ),
    sectionHeader = TextStyle(
        fontFamily = FontFamily.Default,
        fontSize = 12.5.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Bold,
    ),
)

val LocalGyroTypography = staticCompositionLocalOf { DefaultGyroTypographySpec }

object GyroTypography {
    val DisplayTitle: TextStyle @Composable @ReadOnlyComposable get() = LocalGyroTypography.current.displayTitle
    val TopBarTitle: TextStyle @Composable @ReadOnlyComposable get() = LocalGyroTypography.current.topBarTitle
    val DialogTitle: TextStyle @Composable @ReadOnlyComposable get() = LocalGyroTypography.current.dialogTitle
    val SheetTitle: TextStyle @Composable @ReadOnlyComposable get() = LocalGyroTypography.current.sheetTitle
    val CardTitle: TextStyle @Composable @ReadOnlyComposable get() = LocalGyroTypography.current.cardTitle
    val ItemTitle: TextStyle @Composable @ReadOnlyComposable get() = LocalGyroTypography.current.itemTitle
    val RowTitle: TextStyle @Composable @ReadOnlyComposable get() = LocalGyroTypography.current.rowTitle
    val Body: TextStyle @Composable @ReadOnlyComposable get() = LocalGyroTypography.current.body
    val RowValue: TextStyle @Composable @ReadOnlyComposable get() = LocalGyroTypography.current.rowValue
    val SectionHeader: TextStyle @Composable @ReadOnlyComposable get() = LocalGyroTypography.current.sectionHeader
    val Subtitle: TextStyle @Composable @ReadOnlyComposable get() = LocalGyroTypography.current.subtitle
    val Caption: TextStyle @Composable @ReadOnlyComposable get() = LocalGyroTypography.current.caption
    val Badge: TextStyle @Composable @ReadOnlyComposable get() = LocalGyroTypography.current.badge
}
