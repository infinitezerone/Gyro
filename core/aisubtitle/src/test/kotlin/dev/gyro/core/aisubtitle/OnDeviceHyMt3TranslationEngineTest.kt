package dev.gyro.core.aisubtitle

import dev.gyro.core.model.AiSubtitleSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class OnDeviceHyMt3TranslationEngineTest {

    private val engine = OnDeviceHyMt3TranslationEngine(
        runtime = null,
        modelManager = null,
        settingsProvider = { AiSubtitleSettings() },
    )

    @Test
    fun maxTokensFor_tightensShortAndLongUtterances() {
        assertEquals(13, engine.maxTokensFor("あ"))
        assertEquals(14, engine.maxTokensFor("はい"))
        assertEquals(19, engine.maxTokensFor("そうですね"))
        assertEquals(40, engine.maxTokensFor("あ".repeat(20)))
        assertEquals(128, engine.maxTokensFor("あ".repeat(200)))
    }
}
