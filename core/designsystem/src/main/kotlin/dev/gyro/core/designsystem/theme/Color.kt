package dev.gyro.core.designsystem.theme

import android.os.Build
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

// -- Gyro brand scale: neutral white/black/gray base + Dusk Lavender (mpv) + cyber mint (engine tech) --
val DuskLavender = Color(0xFF8264C2) // Dark primary interaction / progress / switch track (low-saturation dusk purple; 4.61:1 with white text, low glare)
val DuskLavenderSoft = Color(0xFFB59CE6) // Dark text and thin icon highlight (7.32:1 on #1A1A1E)
val DuskLavenderDeep = Color(0xFF6B4FA8) // Light high-contrast primary (6.35:1 on white & white-on-primary)
val DuskLavenderTint = Color(0xFFE4DCF5)

val CyberMint = Color(0xFF34D399) // Dark technical-state badge (HW+ / Anime4K / performance health)
val CyberMintDark = Color(0xFF047857) // Light high-contrast technical-state badge (5.48:1 on white)
val CyberMintTint = Color(0xFF10B981) // Light soft capsule backing base color

val SpinGold = Color(0xFFFBBF24) // Warning / Dolby Vision / unsaved marker accent
val SpinGoldDark = Color(0xFFB45309) // Light high-contrast warm amber (5.02:1 on white, avoiding a yellowish tint on light backgrounds)

// Backward-compatible alias
val ElectricIris = DuskLavender
val SoftIris = DuskLavenderSoft
val DeepIris = DuskLavenderDeep
val SoftIrisTint = DuskLavenderTint
val ZeppeliViolet = DuskLavenderSoft
val ZeppeliVioletLight = DuskLavenderTint
val ZeppeliVioletDeep = DuskLavenderDeep
val ZeppeliVioletDeepLight = DuskLavender
val TechBadgeEmerald = CyberMint
val TechBadgeEmeraldDark = CyberMintDark

@Immutable
data class GyroColorScheme(
    val isDark: Boolean,
    val isMonochrome: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val topBarBackground: Color,
    val primary: Color,
    val primaryLight: Color,
    val onPrimary: Color,
    val secondary: Color,
    val accentOrange: Color,
    val error: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val panelBackground: Color,
    val panelCard: Color,
    val panelCardElevated: Color,
    val panelTrack: Color,
    val panelDivider: Color,
    val panelBorder: Color,
    val accentGreenStrong: Color,
    val accentGreenContainer: Color,
    val overlayFill: Color,
    val overlayStroke: Color,
)

val DarkGyroColorScheme = GyroColorScheme(
    isDark = true,
    isMonochrome = false,
    background = Color(0xFF0B0B0D), // Pure neutral deep black base
    surface = Color(0xFF141417),
    surfaceVariant = Color(0xFF1C1C20),
    topBarBackground = Color(0xFF0B0B0D),
    primary = DuskLavender,
    primaryLight = DuskLavenderSoft,
    onPrimary = Color.White,
    secondary = SpinGold,
    accentOrange = SpinGold,
    error = Color(0xFFF26D72),
    textPrimary = Color(0xFFF4F4F6),
    textSecondary = Color(0xFFF4F4F6).copy(alpha = 0.68f),
    textMuted = Color(0xFFF4F4F6).copy(alpha = 0.50f),
    panelBackground = Color(0xFF121215),
    panelCard = Color(0xFF1A1A1E),
    panelCardElevated = Color(0xFF232329),
    panelTrack = Color(0xFF2E2E35),
    panelDivider = Color.White.copy(alpha = 0.08f),
    panelBorder = Color.White.copy(alpha = 0.08f),
    accentGreenStrong = CyberMint,
    accentGreenContainer = CyberMint.copy(alpha = 0.12f),
    overlayFill = Color.Black.copy(alpha = 0.58f),
    overlayStroke = Color.White.copy(alpha = 0.12f),
)

val LightGyroColorScheme = GyroColorScheme(
    isDark = false,
    isMonochrome = false,
    background = Color(0xFFF7F7F9), // Pure neutral light gray-white base
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFEFEFF3),
    topBarBackground = Color(0xFFFFFFFF),
    primary = DuskLavenderDeep,
    primaryLight = DuskLavenderDeep, // Small text and icons in light mode uniformly use high-contrast DuskLavenderDeep (6.35:1)
    onPrimary = Color.White,
    secondary = SpinGoldDark,
    accentOrange = SpinGoldDark,
    error = Color(0xFFD32F2F),
    textPrimary = Color(0xFF141416),
    textSecondary = Color(0xFF141416).copy(alpha = 0.72f),
    textMuted = Color(0xFF141416).copy(alpha = 0.60f),
    panelBackground = Color(0xFFF3F3F6),
    panelCard = Color(0xFFFFFFFF),
    panelCardElevated = Color(0xFFFFFFFF),
    panelTrack = Color(0xFFE4E4E9),
    panelDivider = Color.Black.copy(alpha = 0.08f),
    panelBorder = Color.Black.copy(alpha = 0.06f),
    accentGreenStrong = CyberMintDark,
    accentGreenContainer = CyberMintTint.copy(alpha = 0.12f),
    overlayFill = Color.Black.copy(alpha = 0.58f),
    overlayStroke = Color.White.copy(alpha = 0.12f),
)

/** Player-only optically neutral black/white/gray theme: strips all brand hue so HDR / movie white balance has zero interference. */
val MonochromePlayerColorScheme = GyroColorScheme(
    isDark = true,
    isMonochrome = true,
    background = Color(0xFF000000),
    surface = Color(0xFF121214),
    surfaceVariant = Color(0xFF1C1C1F),
    topBarBackground = Color(0xFF101012),
    primary = Color.White,
    primaryLight = Color.White,
    onPrimary = Color(0xFF111114),
    secondary = Color(0xFFD4D4D8),
    accentOrange = Color(0xFFD4D4D8),
    error = Color(0xFFEF5350),
    textPrimary = Color(0xFFF5F5F7),
    textSecondary = Color(0xFFF5F5F7).copy(alpha = 0.68f),
    textMuted = Color(0xFFF5F5F7).copy(alpha = 0.50f),
    panelBackground = Color(0xFF101012),
    panelCard = Color(0xFF1C1C20),
    panelCardElevated = Color(0xFF26262B),
    panelTrack = Color(0xFF34343B),
    panelDivider = Color.White.copy(alpha = 0.09f),
    panelBorder = Color.White.copy(alpha = 0.08f),
    accentGreenStrong = Color(0xFFE4E4E7),
    accentGreenContainer = Color.White.copy(alpha = 0.12f),
    overlayFill = Color.Black.copy(alpha = 0.58f),
    overlayStroke = Color.White.copy(alpha = 0.14f),
)

val LocalGyroColorScheme = staticCompositionLocalOf { DarkGyroColorScheme }

object GyroColors {
    val IsDark: Boolean @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.isDark
    val IsMonochrome: Boolean @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.isMonochrome
    val Background: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.background
    val Surface: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.surface
    val SurfaceVariant: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.surfaceVariant
    val TopBarBackground: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.topBarBackground
    val Primary: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.primary
    val PrimaryLight: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.primaryLight
    val OnPrimary: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.onPrimary
    val Secondary: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.secondary
    val AccentOrange: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.accentOrange
    val Error: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.error
    val TextPrimary: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.textPrimary
    val TextSecondary: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.textSecondary
    val TextMuted: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.textMuted
    val PanelBackground: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.panelBackground
    val PanelCard: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.panelCard
    val PanelCardElevated: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.panelCardElevated
    val PanelTrack: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.panelTrack
    val PanelDivider: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.panelDivider
    val PanelBorder: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.panelBorder
    val AccentGreenStrong: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.accentGreenStrong
    val AccentGreenContainer: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.accentGreenContainer
    val OverlayFill: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.overlayFill
    val OverlayStroke: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.overlayStroke
}

/**
 * Generates a custom accent theme from the neutral base, ready for a future 'custom accent color' feature:
 * background, text, dividers and the optically neutral player surfaces stay unchanged; only the primary interaction and technical badge scale are replaced.
 */
fun createGyroColorScheme(
    darkTheme: Boolean,
    primary: Color,
    primaryLight: Color = primary,
    onPrimary: Color = Color.White,
    accentGreen: Color = if (darkTheme) CyberMint else CyberMintDark,
    accentGreenContainer: Color = (if (darkTheme) CyberMint else CyberMintTint).copy(alpha = 0.12f),
    secondary: Color = if (darkTheme) SpinGold else SpinGoldDark,
): GyroColorScheme {
    val base = if (darkTheme) DarkGyroColorScheme else LightGyroColorScheme
    return base.copy(
        primary = primary,
        primaryLight = primaryLight,
        onPrimary = onPrimary,
        secondary = secondary,
        accentOrange = secondary,
        accentGreenStrong = accentGreen,
        accentGreenContainer = accentGreenContainer,
    )
}

@Composable
fun GyroTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    monochrome: Boolean = false,
    dynamicColor: Boolean = false,
    expressive: Boolean = false,
    customColorScheme: GyroColorScheme? = null,
    typography: GyroTypographySpec = if (expressive) ExpressiveGyroTypographySpec else DefaultGyroTypographySpec,
    shapes: GyroShapeSpec = if (expressive) ExpressiveGyroShapeSpec else DefaultGyroShapeSpec,
    motionScheme: MotionScheme = if (expressive) GyroMotion.expressiveScheme else GyroMotion.scheme,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        monochrome -> MonochromePlayerColorScheme
        customColorScheme != null -> customColorScheme
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val dynamicScheme = if (darkTheme) {
                dynamicDarkColorScheme(context)
            } else {
                dynamicLightColorScheme(context)
            }
            remember(darkTheme, dynamicScheme) {
                createGyroColorScheme(
                    darkTheme = darkTheme,
                    primary = dynamicScheme.primary,
                    primaryLight = dynamicScheme.primary,
                    onPrimary = dynamicScheme.onPrimary,
                    secondary = dynamicScheme.tertiary,
                )
            }
        }
        darkTheme -> DarkGyroColorScheme
        else -> LightGyroColorScheme
    }
    val materialColorScheme = if (colorScheme.isDark) {
        darkColorScheme(
            primary = colorScheme.primary,
            onPrimary = colorScheme.onPrimary,
            primaryContainer = colorScheme.primary.copy(alpha = 0.18f),
            onPrimaryContainer = colorScheme.primaryLight,
            secondary = colorScheme.secondary,
            onSecondary = Color(0xFF141416),
            background = colorScheme.background,
            onBackground = colorScheme.textPrimary,
            surface = colorScheme.surface,
            onSurface = colorScheme.textPrimary,
            surfaceVariant = colorScheme.surfaceVariant,
            onSurfaceVariant = colorScheme.textSecondary,
            surfaceContainerLow = colorScheme.panelBackground,
            surfaceContainer = colorScheme.panelCard,
            surfaceContainerHigh = colorScheme.panelCardElevated,
            surfaceContainerHighest = colorScheme.panelTrack,
            outline = colorScheme.panelBorder,
            outlineVariant = colorScheme.panelDivider,
            error = colorScheme.error,
            onError = Color.White,
        )
    } else {
        lightColorScheme(
            primary = colorScheme.primary,
            onPrimary = colorScheme.onPrimary,
            primaryContainer = colorScheme.primary.copy(alpha = 0.12f),
            onPrimaryContainer = colorScheme.primary,
            secondary = colorScheme.secondary,
            onSecondary = Color.White,
            background = colorScheme.background,
            onBackground = colorScheme.textPrimary,
            surface = colorScheme.surface,
            onSurface = colorScheme.textPrimary,
            surfaceVariant = colorScheme.surfaceVariant,
            onSurfaceVariant = colorScheme.textSecondary,
            surfaceContainerLow = colorScheme.panelBackground,
            surfaceContainer = colorScheme.panelCard,
            surfaceContainerHigh = colorScheme.surfaceVariant,
            surfaceContainerHighest = colorScheme.panelTrack,
            outline = colorScheme.panelBorder,
            outlineVariant = colorScheme.panelDivider,
            error = colorScheme.error,
            onError = Color.White,
        )
    }

    val playerTokens = remember(colorScheme) { GyroPlayerTokens.from(colorScheme) }
    val overscrollFactory = rememberGyroBounceOverscrollFactory()

    CompositionLocalProvider(
        LocalGyroColorScheme provides colorScheme,
        LocalGyroTypography provides typography,
        LocalGyroShapes provides shapes,
        LocalGyroPlayerTokens provides playerTokens,
        LocalGyroExpressive provides expressive,
        LocalOverscrollFactory provides overscrollFactory,
    ) {
        MaterialTheme(
            colorScheme = materialColorScheme,
            typography = typography.toMaterialTypography(),
            shapes = shapes.toMaterialShapes(),
            motionScheme = motionScheme,
            content = content,
        )
    }
}
