package dev.gyro.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// —— JoJo Gyro 齐贝林紫罗兰 (Zeppeli Violet) & 黄金回旋 (Spin Gold) ——
// 灵感溯源：集英社全彩版《JoJo Part 7: Steel Ball Run》杰洛·齐贝林标志性紫罗兰服饰与黄金长方形
val ZeppeliViolet = Color(0xFFA78BFA) // M3 Tone 80: 优雅低彩度暗色主色，柔和不刺眼
val ZeppeliVioletLight = Color(0xFFDDD6FE) // M3 Tone 90
val ZeppeliVioletDeep = Color(0xFF7C3AED) // M3 Tone 40: 浅色模式高对比主色 (5.8:1 WCAG 对比度)
val ZeppeliVioletDeepLight = Color(0xFF8B5CF6)

val SpinGold = Color(0xFFFBBF24) // 黄金回旋 / 黄金长方形点缀色 (Amber 400)
val SpinGoldDark = Color(0xFFD97706) // 浅色模式黄金点缀色 (Amber 600)

val TechBadgeEmerald = Color(0xFF34D399) // 媒体技术参数徽标 (1080P/4K)
val TechBadgeEmeraldDark = Color(0xFF059669)

@Immutable
data class GyroColorScheme(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val topBarBackground: Color,
    val primary: Color,
    val primaryLight: Color,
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
    val overlayFill: Color,
    val overlayStroke: Color,
)

val DarkGyroColorScheme = GyroColorScheme(
    isDark = true,
    background = Color(0xFF0F0E17), // 沉浸式微紫深黑
    surface = Color(0xFF161424),
    surfaceVariant = Color(0xFF1F1B30),
    topBarBackground = Color(0xFF13111E),
    primary = ZeppeliViolet,
    primaryLight = ZeppeliVioletLight,
    secondary = SpinGold,
    accentOrange = SpinGold,
    error = Color(0xFFFF5252),
    textPrimary = Color.White,
    textSecondary = Color.White.copy(alpha = 0.65f),
    textMuted = Color.White.copy(alpha = 0.40f),
    panelBackground = Color(0xFF13111F),
    panelCard = Color(0xFF1C192E),
    panelCardElevated = Color(0xFF26223D),
    panelTrack = Color(0xFF352F52),
    panelDivider = Color.White.copy(alpha = 0.08f),
    panelBorder = Color.White.copy(alpha = 0.08f),
    accentGreenStrong = TechBadgeEmerald,
    overlayFill = Color.Black.copy(alpha = 0.60f),
    overlayStroke = Color.White.copy(alpha = 0.10f),
)

val LightGyroColorScheme = GyroColorScheme(
    isDark = false,
    background = Color(0xFFF8F7FC), // 清透微紫灰白
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFF1EFF8),
    topBarBackground = Color(0xFFFFFFFF),
    primary = ZeppeliVioletDeep,
    primaryLight = ZeppeliVioletDeepLight,
    secondary = SpinGoldDark,
    accentOrange = SpinGoldDark,
    error = Color(0xFFD32F2F),
    textPrimary = Color(0xFF15141F),
    textSecondary = Color(0xFF15141F).copy(alpha = 0.65f),
    textMuted = Color(0xFF15141F).copy(alpha = 0.40f),
    panelBackground = Color(0xFFF2F0F9),
    panelCard = Color(0xFFFFFFFF),
    panelCardElevated = Color(0xFFFFFFFF),
    panelTrack = Color(0xFFE5E1F0),
    panelDivider = Color.Black.copy(alpha = 0.08f),
    panelBorder = Color.Black.copy(alpha = 0.06f),
    accentGreenStrong = TechBadgeEmeraldDark,
    overlayFill = Color.Black.copy(alpha = 0.60f),
    overlayStroke = Color.White.copy(alpha = 0.10f),
)

val LocalGyroColorScheme = staticCompositionLocalOf { DarkGyroColorScheme }

object GyroColors {
    val IsDark: Boolean @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.isDark
    val Background: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.background
    val Surface: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.surface
    val SurfaceVariant: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.surfaceVariant
    val TopBarBackground: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.topBarBackground
    val Primary: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.primary
    val PrimaryLight: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.primaryLight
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
    val OverlayFill: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.overlayFill
    val OverlayStroke: Color @Composable @ReadOnlyComposable get() = LocalGyroColorScheme.current.overlayStroke
}

@Composable
fun GyroTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkGyroColorScheme else LightGyroColorScheme
    CompositionLocalProvider(
        LocalGyroColorScheme provides colorScheme,
        content = content,
    )
}
