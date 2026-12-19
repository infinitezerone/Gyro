package dev.gyro.feature.player.component.sheet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerSettingsSheetHeightTest {

    @Test
    fun danmakuUsesStandardPortraitHeightCap() {
        val fraction = portraitSheetHeightFraction(PlayerSheetRoute.DANMAKU)

        assertEquals(0.62f, fraction, 0.0001f)
        assertTrue(fraction < portraitSheetHeightFraction(PlayerSheetRoute.ONLINE_SUBTITLES))
    }

    @Test
    fun onlineSubtitleSearchKeepsItsTallerPortraitSheet() {
        assertEquals(0.78f, portraitSheetHeightFraction(PlayerSheetRoute.ONLINE_SUBTITLES), 0.0001f)
    }
}
