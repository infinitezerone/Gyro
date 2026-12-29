package dev.gyro.feature.player.component

import androidx.compose.ui.graphics.Color
import dev.gyro.core.model.LiveSubtitleCue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiLiveSubtitleOverlayTest {

    @Test
    fun parseSubtitleHexColor_supportsRgbArgbAndFallback() {
        assertEquals(Color(0xFFFFFFFF.toInt()), parseSubtitleHexColor("#FFFFFFFF", Color.Black))
        assertEquals(Color(0x80000000.toInt()), parseSubtitleHexColor("#80000000", Color.White))
        assertEquals(Color(0xFFFFD600.toInt()), parseSubtitleHexColor("FFD600", Color.White))
        assertEquals(Color.White, parseSubtitleHexColor("invalid", Color.White))
        assertEquals(Color.Transparent, parseSubtitleHexColor("#1234", Color.Transparent))
    }

    @Test
    fun resolveAiSubtitleContainerColor_usesDefaultTranslucentBackdropWhenMissing() {
        assertEquals(
            Color(0x8C000000.toInt()),
            resolveAiSubtitleContainerColor(Color.Transparent, useDefaultBackdrop = true),
        )
        assertEquals(
            Color.Transparent,
            resolveAiSubtitleContainerColor(Color.Transparent, useDefaultBackdrop = false),
        )
        assertEquals(
            Color(0xCC000000.toInt()),
            resolveAiSubtitleContainerColor(Color(0xCC000000.toInt()), useDefaultBackdrop = false),
        )
    }

    @Test
    fun resolveOverlayDisplayLines_keepsOriginalInStableSecondarySlotWhenBilingual() {
        val untranslated = LiveSubtitleCue(0L, 1_000L, originalText = "おはよう", translatedText = null)
        val before = resolveOverlayDisplayLines(untranslated, showBilingual = true, translationEnabled = true)
        assertEquals("", before.primaryText)
        assertEquals("おはよう", before.secondaryText)
        assertFalse(before.primaryIsTranslation)

        val translated = untranslated.copy(translatedText = "早上好")
        val after = resolveOverlayDisplayLines(translated, showBilingual = true, translationEnabled = true)
        assertEquals("早上好", after.primaryText)
        assertEquals("おはよう", after.secondaryText)
        assertTrue(after.primaryIsTranslation)
    }

    @Test
    fun resolveOverlayDisplayLines_usesPrimarySlotWhenSingleLineOrTranslationDisabled() {
        val cue = LiveSubtitleCue(0L, 1_000L, originalText = "Hello", translatedText = "你好")

        val single = resolveOverlayDisplayLines(cue, showBilingual = false, translationEnabled = true)
        assertEquals("你好", single.primaryText)
        assertEquals("", single.secondaryText)
        assertTrue(single.primaryIsTranslation)

        val noTranslate = resolveOverlayDisplayLines(
            cue.copy(translatedText = null),
            showBilingual = true,
            translationEnabled = false,
        )
        assertEquals("Hello", noTranslate.primaryText)
        assertEquals("", noTranslate.secondaryText)
        assertFalse(noTranslate.primaryIsTranslation)
    }

    @Test
    fun computeAiSubtitleBottomPaddingDp_avoidsHudAndRespectsPositionPercent() {
        assertEquals(124, computeAiSubtitleBottomPaddingDp(showControls = true, isLandscape = true, positionPercent = 100L))
        assertEquals(132, computeAiSubtitleBottomPaddingDp(showControls = true, isLandscape = false, positionPercent = 100L))
        assertEquals(24, computeAiSubtitleBottomPaddingDp(showControls = false, isLandscape = true, positionPercent = 100L))
        assertEquals(36, computeAiSubtitleBottomPaddingDp(showControls = false, isLandscape = false, positionPercent = 100L))
        assertEquals(96, computeAiSubtitleBottomPaddingDp(showControls = false, isLandscape = false, positionPercent = 80L))
        // Clamped at 20%
        assertEquals(
            computeAiSubtitleBottomPaddingDp(showControls = false, isLandscape = true, positionPercent = 20L),
            computeAiSubtitleBottomPaddingDp(showControls = false, isLandscape = true, positionPercent = 0L),
        )
    }

    @Test
    fun computeAiSubtitleBottomPaddingDp_avoidsNativeSubtitlesOnlyWhenEnabled() {
        val landscapeBase = computeAiSubtitleBottomPaddingDp(
            showControls = false,
            isLandscape = true,
            positionPercent = 100L,
        )
        val avoid = computeAiSubtitleBottomPaddingDp(
            showControls = false,
            isLandscape = true,
            positionPercent = 100L,
            avoidNativeSubtitle = true,
            nativeSubtitleVisible = true,
        )
        assertEquals(landscapeBase + AI_AVOID_NATIVE_SUBTITLE_DP, avoid)

        // Turning avoidance off keeps the normal bottom position even with native subtitles visible.
        assertEquals(
            landscapeBase,
            computeAiSubtitleBottomPaddingDp(
                showControls = false,
                isLandscape = true,
                positionPercent = 100L,
                avoidNativeSubtitle = false,
                nativeSubtitleVisible = true,
            ),
        )
        // No native subtitles -> no avoidance offset.
        assertEquals(
            landscapeBase,
            computeAiSubtitleBottomPaddingDp(
                showControls = false,
                isLandscape = true,
                positionPercent = 100L,
                avoidNativeSubtitle = true,
                nativeSubtitleVisible = false,
            ),
        )
        // Controls already lift the overlay above the subtitle area, so no extra offset is added.
        assertEquals(
            124,
            computeAiSubtitleBottomPaddingDp(
                showControls = true,
                isLandscape = true,
                positionPercent = 100L,
                avoidNativeSubtitle = true,
                nativeSubtitleVisible = true,
            ),
        )
    }

    @Test
    fun canAnchorAiSubtitleBelowVideo_requiresEnoughSpace() {
        assertTrue(canAnchorAiSubtitleBelowVideo(containerHeightDp = 800f, videoBottomDp = 500f))
        assertFalse(canAnchorAiSubtitleBelowVideo(containerHeightDp = 800f, videoBottomDp = 760f))
        assertFalse(canAnchorAiSubtitleBelowVideo(containerHeightDp = 800f, videoBottomDp = null))
    }
}
