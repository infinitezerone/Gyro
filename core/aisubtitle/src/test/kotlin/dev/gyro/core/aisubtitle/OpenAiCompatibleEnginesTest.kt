package dev.gyro.core.aisubtitle

import dev.gyro.core.data.repository.AiSubtitleCloudRepository
import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSettings
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiCompatibleEnginesTest {

    @Test
    fun engines_gateAvailabilityOnRequiredCredentialsAndFallback() {
        var settings = AiSubtitleSettings()
        val cloudRepo = mockk<AiSubtitleCloudRepository>(relaxed = true)

        val asrEngine = OpenAiCompatibleTranscriptionEngine(cloudRepo) { settings }
        val trEngine = OpenAiCompatibleTranslationEngine(cloudRepo) { settings }

        assertEquals(AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE, asrEngine.backendKind)
        assertEquals(AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE, trEngine.backendKind)
        assertFalse(asrEngine.isAvailable())
        assertFalse(trEngine.isAvailable())

        settings = settings.copy(asrApiKey = "sk-asr")
        assertTrue(asrEngine.isAvailable())
        // Translation falls back to asrBaseUrl + asrApiKey when its own fields are blank.
        assertTrue(trEngine.isAvailable())

        // Text subtitle translation remains available regardless of live ASR translationEnabled flag.
        settings = settings.copy(translationEnabled = false)
        assertTrue(trEngine.isAvailable())

        settings = settings.copy(translationModel = "")
        assertFalse(trEngine.isAvailable())
    }
}
