package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.network.aisubtitle.OpenAiTranscriptionClient
import dev.gyro.core.network.aisubtitle.OpenAiTranslationClient
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiCompatibleEnginesTest {

    @Test
    fun engines_gateAvailabilityOnRequiredCredentialsAndFallback() {
        var settings = AiSubtitleSettings()
        val asrClient = OpenAiTranscriptionClient(OkHttpClient(), Dispatchers.IO)
        val trClient = OpenAiTranslationClient(OkHttpClient(), Dispatchers.IO)

        val asrEngine = OpenAiCompatibleTranscriptionEngine(asrClient) { settings }
        val trEngine = OpenAiCompatibleTranslationEngine(trClient) { settings }

        assertEquals(AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE, asrEngine.backendKind)
        assertEquals(AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE, trEngine.backendKind)
        assertFalse(asrEngine.isAvailable())
        assertFalse(trEngine.isAvailable())

        settings = settings.copy(asrApiKey = "sk-asr")
        assertTrue(asrEngine.isAvailable())
        // Translation falls back to asrBaseUrl + asrApiKey when its own fields are blank.
        assertTrue(trEngine.isAvailable())

        settings = settings.copy(translationEnabled = false)
        assertFalse(trEngine.isAvailable())
    }
}
