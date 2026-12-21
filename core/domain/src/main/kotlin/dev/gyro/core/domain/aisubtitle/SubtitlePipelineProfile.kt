package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.OnDeviceAsrModelId
import dev.gyro.engine.api.VadSessionConfig

enum class AsrModelFamily {
    CLOUD_REMOTE,
    ON_DEVICE_CTC_TDT,
    ON_DEVICE_AUTOREGRESSIVE,
}

/**
 * Resolved execution profile separating audio-source, ASR-family, and translation-backend strategies.
 */
data class SubtitlePipelineProfile(
    val isRemoteMedia: Boolean = false,
    val lookaheadWindowMs: Long? = null,
    val asrFamily: AsrModelFamily = AsrModelFamily.CLOUD_REMOTE,
    val vadConfig: VadSessionConfig = VadSessionConfig(),
    val useTokenTimestampSplitting: Boolean = false,
    val retryEmptyAsr: Boolean = true,
    val translationBatchSize: Int = 3,
    val translationFirstBatchSize: Int? = null,
    val translationBatchSpanMs: Long? = null,
    val translationContextLines: Int? = null,
    val includeMediaTitleInTranslation: Boolean = true,
    val urgentTranslationLeadMs: Long = 8_000L,
) {
    companion object {
        val DEFAULT = SubtitlePipelineProfile()
    }
}

object SubtitlePipelineProfileResolver {

    private val remoteSchemes = listOf(
        "http://", "https://", "smb://", "webdav://", "webdavs://", "ftp://", "rtsp://", "rtmp://",
    )

    fun asrFamilyFor(
        backendKind: AiSubtitleBackendKind,
        localModelId: OnDeviceAsrModelId,
    ): AsrModelFamily = when {
        backendKind == AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE -> AsrModelFamily.CLOUD_REMOTE
        localModelId == OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8 -> AsrModelFamily.ON_DEVICE_CTC_TDT
        else -> AsrModelFamily.ON_DEVICE_AUTOREGRESSIVE
    }

    fun vadConfigFor(asrFamily: AsrModelFamily): VadSessionConfig = when (asrFamily) {
        AsrModelFamily.ON_DEVICE_CTC_TDT -> VadSessionConfig(
            threshold = 0.30f,
            minSilenceDurationSec = 0.40f,
            minSpeechDurationSec = 0.12f,
            maxSpeechDurationSec = 8.0f,
            minEmittedSpeechMs = 120L,
        )
        AsrModelFamily.ON_DEVICE_AUTOREGRESSIVE,
        AsrModelFamily.CLOUD_REMOTE -> VadSessionConfig(
            threshold = 0.38f,
            minSilenceDurationSec = 0.40f,
            minSpeechDurationSec = 0.20f,
            maxSpeechDurationSec = 8.0f,
            minEmittedSpeechMs = 180L,
        )
    }

    fun isRemoteMediaUri(uri: String): Boolean {
        val lower = uri.trim().lowercase()
        return remoteSchemes.any { lower.startsWith(it) }
    }

    fun resolve(
        mediaUri: String,
        settings: AiSubtitleSettings,
        asrBackend: AiSubtitleBackendKind,
        translationBackend: AiSubtitleBackendKind?,
    ): SubtitlePipelineProfile {
        val isRemote = isRemoteMediaUri(mediaUri)
        val lookaheadCap = if (isRemote) 12_000L else 18_000L
        val effectiveLookahead = minOf(settings.lookaheadWindowMs, lookaheadCap)
        val asrFamily = asrFamilyFor(asrBackend, settings.localModelId)
        val isLocalTranslation = translationBackend == AiSubtitleBackendKind.ON_DEVICE_LOCAL

        return SubtitlePipelineProfile(
            isRemoteMedia = isRemote,
            lookaheadWindowMs = effectiveLookahead,
            asrFamily = asrFamily,
            vadConfig = vadConfigFor(asrFamily),
            useTokenTimestampSplitting = asrFamily == AsrModelFamily.ON_DEVICE_CTC_TDT,
            retryEmptyAsr = asrFamily == AsrModelFamily.CLOUD_REMOTE,
            translationBatchSize = if (isLocalTranslation) 2 else 5,
            translationFirstBatchSize = if (isLocalTranslation) 1 else 3,
            translationBatchSpanMs = if (isLocalTranslation) minOf(settings.chunkDurationMs, 7_000L) else settings.chunkDurationMs,
            translationContextLines = if (isLocalTranslation) {
                settings.contextWindowLines.coerceIn(0, 2)
            } else {
                maxOf(settings.contextWindowLines, 4).coerceAtMost(6)
            },
            includeMediaTitleInTranslation = !isLocalTranslation,
            urgentTranslationLeadMs = 8_000L,
        )
    }
}
