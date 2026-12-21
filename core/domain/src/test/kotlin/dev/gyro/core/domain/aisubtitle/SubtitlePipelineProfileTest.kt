package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.OnDeviceAsrModelId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitlePipelineProfileTest {

    @Test
    fun `resolves local Parakeet and Hy-MT3 with loose VAD and compact local translation profile`() {
        val settings = AiSubtitleSettings(
            backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL,
            localModelId = OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8,
            translationBackendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL,
            lookaheadWindowMs = 25_000L,
            chunkDurationMs = 15_000L,
            contextWindowLines = 5,
        )
        val profile = SubtitlePipelineProfileResolver.resolve(
            mediaUri = "content://media/external/video/media/6039",
            settings = settings,
            asrBackend = AiSubtitleBackendKind.ON_DEVICE_LOCAL,
            translationBackend = AiSubtitleBackendKind.ON_DEVICE_LOCAL,
        )

        assertFalse(profile.isRemoteMedia)
        assertEquals(18_000L, profile.lookaheadWindowMs)
        assertEquals(AsrModelFamily.ON_DEVICE_CTC_TDT, profile.asrFamily)
        assertEquals(0.30f, profile.vadConfig.threshold, 0.001f)
        assertEquals(0.12f, profile.vadConfig.minSpeechDurationSec, 0.001f)
        assertEquals(120L, profile.vadConfig.minEmittedSpeechMs)
        assertTrue(profile.useTokenTimestampSplitting)
        assertFalse(profile.retryEmptyAsr)
        assertEquals(2, profile.translationBatchSize)
        assertEquals(1, profile.translationFirstBatchSize)
        assertEquals(7_000L, profile.translationBatchSpanMs)
        assertEquals(2, profile.translationContextLines)
        assertFalse(profile.includeMediaTitleInTranslation)
    }

    @Test
    fun `resolves remote Moonshine and cloud translation with tight VAD and richer cloud context`() {
        val settings = AiSubtitleSettings(
            backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL,
            localModelId = OnDeviceAsrModelId.MOONSHINE_BASE_JA_INT8,
            translationBackendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE,
            lookaheadWindowMs = 25_000L,
            chunkDurationMs = 15_000L,
            contextWindowLines = 2,
        )
        val profile = SubtitlePipelineProfileResolver.resolve(
            mediaUri = "https://example.com/anime.mkv",
            settings = settings,
            asrBackend = AiSubtitleBackendKind.ON_DEVICE_LOCAL,
            translationBackend = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE,
        )

        assertTrue(profile.isRemoteMedia)
        assertEquals(12_000L, profile.lookaheadWindowMs)
        assertEquals(AsrModelFamily.ON_DEVICE_AUTOREGRESSIVE, profile.asrFamily)
        assertEquals(0.38f, profile.vadConfig.threshold, 0.001f)
        assertEquals(0.20f, profile.vadConfig.minSpeechDurationSec, 0.001f)
        assertFalse(profile.useTokenTimestampSplitting)
        assertFalse(profile.retryEmptyAsr)
        assertEquals(5, profile.translationBatchSize)
        assertEquals(3, profile.translationFirstBatchSize)
        assertEquals(15_000L, profile.translationBatchSpanMs)
        assertEquals(4, profile.translationContextLines)
        assertTrue(profile.includeMediaTitleInTranslation)
    }

    @Test
    fun `resolves cloud ASR with empty retry enabled`() {
        val profile = SubtitlePipelineProfileResolver.resolve(
            mediaUri = "smb://nas/video.mkv",
            settings = AiSubtitleSettings(backendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE),
            asrBackend = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE,
            translationBackend = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE,
        )

        assertTrue(profile.isRemoteMedia)
        assertEquals(AsrModelFamily.CLOUD_REMOTE, profile.asrFamily)
        assertTrue(profile.retryEmptyAsr)
        assertEquals(0.38f, profile.vadConfig.threshold, 0.001f)
    }
}
