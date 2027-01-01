package dev.gyro.core.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Player-specific value layer (player profile).
 *
 * The player does not build a second design system: color semantics, type sizes, radii and row contracts are all shared globally. Only three things
 * cannot be expressed in the common spec and live here:
 *
 * 1. **Media ink**: controls sit on video whose brightness is unpredictable, so foreground contrast relies on their own backing (HUD capsule / scrim);
 * text on media therefore always uses bright white ink and never flips with the light/dark theme;
 * 2. **Dim levels**: only light / medium / heavy are allowed; per-spot alpha tuning is forbidden (the landscape sheet's old 0.92f was hand-tuned);
 * 3. **Panel values**: sheet backgrounds follow the theme, but the translucent version used when floating over video is player-only.
 *
 * Layering rule: this layer may only consume [GyroColorScheme] and must never affect the global palette.
 */
@Immutable
data class GyroPlayerTokens(
    /** Primary ink on media (titles, main values). */
    val ink: Color,
    /** Secondary ink on media (units, supporting copy). */
    val inkSecondary: Color,
    /** Muted ink on media (dividers, decoration, disabled). */
    val inkMuted: Color,
    /** Light dim: supports a single line of text. */
    val scrimSoft: Color,
    /** Medium dim: backing for HUD capsules and floating buttons. */
    val scrimMedium: Color,
    /** Heavy dim: full-screen masks and buffering/error overlays. */
    val scrimStrong: Color,
    /** HUD capsule fill. */
    val hudFill: Color,
    /** HUD capsule stroke. */
    val hudBorder: Color,
    /** Dark ink on inverted HUD capsules (light backing). */
    val hudInvertedInk: Color,
    /** Opaque sheet background (used when docked at the bottom in portrait). */
    val sheetBackground: Color,
    /** Translucent sheet background (used when floating over video in landscape). */
    val sheetBackgroundTranslucent: Color,
    /** Translucent track background for segmented controls inside the landscape sheet. */
    val sheetSurfaceTranslucent: Color = Color.White.copy(alpha = 0.06f),
    /** Translucent background for cards and quick tiles inside the landscape sheet. */
    val sheetCardTranslucent: Color = Color.White.copy(alpha = 0.08f),
    /** Translucent background for the floating search bar / highlighted elements inside the landscape sheet. */
    val sheetCardElevatedTranslucent: Color = Color.White.copy(alpha = 0.13f),
    /** Translucent background for slider tracks and capsules inside the landscape sheet. */
    val sheetTrackTranslucent: Color = Color.White.copy(alpha = 0.16f),
    /** Accent color for the A-B loop range on the timeline. */
    val timelineLoopAccent: Color,
    /** Accent color for skippable segments (intro/outro) on the timeline. */
    val timelineSkipAccent: Color,
) {
    /** Maps the base palette to the landscape translucent sheet palette so cards, sliders and switches let the video show through. */
    fun translucentSheetColorScheme(base: GyroColorScheme): GyroColorScheme = base.copy(
        surface = sheetSurfaceTranslucent,
        panelBackground = sheetBackgroundTranslucent,
        panelCard = sheetCardTranslucent,
        panelCardElevated = sheetCardElevatedTranslucent,
        panelTrack = sheetTrackTranslucent,
    )

    companion object {
        private val InvertedInk = Color(0xFF141414)
        private val TimelineLoopAccent = Color(0xFFFFB74D)
        private val TimelineSkipAccent = Color(0xFF64B5F6)

        /** Derived from the global palette: media ink and dim levels are fixed, panel colors follow the theme. */
        fun from(scheme: GyroColorScheme): GyroPlayerTokens = GyroPlayerTokens(
            ink = Color.White,
            inkSecondary = Color.White.copy(alpha = 0.70f),
            inkMuted = Color.White.copy(alpha = 0.52f),
            scrimSoft = Color.Black.copy(alpha = 0.35f),
            scrimMedium = Color.Black.copy(alpha = 0.58f),
            scrimStrong = Color.Black.copy(alpha = 0.82f),
            hudFill = Color.Black.copy(alpha = 0.58f),
            hudBorder = Color.White.copy(alpha = 0.18f),
            hudInvertedInk = InvertedInk,
            sheetBackground = scheme.panelBackground,
            sheetBackgroundTranslucent = scheme.panelBackground.copy(alpha = 0.84f),
            sheetSurfaceTranslucent = scheme.surface.copy(alpha = 0.45f),
            sheetCardTranslucent = Color.White.copy(alpha = 0.08f),
            sheetCardElevatedTranslucent = Color.White.copy(alpha = 0.13f),
            sheetTrackTranslucent = Color.White.copy(alpha = 0.16f),
            timelineLoopAccent = TimelineLoopAccent,
            timelineSkipAccent = TimelineSkipAccent,
        )
    }
}

val LocalGyroPlayerTokens = staticCompositionLocalOf { GyroPlayerTokens.from(DarkGyroColorScheme) }

object GyroPlayer {
    val Tokens: GyroPlayerTokens
        @Composable @ReadOnlyComposable get() = LocalGyroPlayerTokens.current
}
