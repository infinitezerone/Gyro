package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDeviceAiCapabilityTest {

    @Test
    fun `effectiveTranslationTarget skips same-language on-device pairs`() {
        assertNull(
            AiSubtitleSettings(
                backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL,
                translationBackendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL,
                localModelId = OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8,
                targetLanguage = "ja",
            ).effectiveTranslationTarget(),
        )
        assertEquals(
            "zh-CN",
            AiSubtitleSettings(
                backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL,
                localModelId = OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8,
                targetLanguage = "zh-CN",
            ).effectiveTranslationTarget(),
        )
        assertNull(
            AiSubtitleSettings(
                backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL,
                localModelId = OnDeviceAsrModelId.FIRERED_ASR_CTC_ZH_EN_INT8,
                targetLanguage = "zh-TW",
            ).effectiveTranslationTarget(),
        )
        assertNull(
            AiSubtitleSettings(
                backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL,
                localModelId = OnDeviceAsrModelId.PARAKEET_TDT_V3_INT8,
                targetLanguage = "en-US",
            ).effectiveTranslationTarget(),
        )
        assertNull(
            AiSubtitleSettings(
                backendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE,
                sourceLanguage = "ja",
                targetLanguage = "ja",
            ).effectiveTranslationTarget(),
        )
        assertEquals(
            "zh-CN",
            AiSubtitleSettings(
                backendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE,
                sourceLanguage = "auto",
                targetLanguage = "zh-CN",
            ).effectiveTranslationTarget(),
        )
        assertNull(
            AiSubtitleSettings(translationEnabled = false, targetLanguage = "zh-CN").effectiveTranslationTarget(),
        )
    }

    @Test
    fun `MPC 34 or higher yields HIGH tier and accepts heavy models`() {
        val capability = capability(
            mediaPerformanceClass = 35,
            totalRamMb = 15_500L,
            hasDotProd = true,
        )
        assertEquals(OnDeviceAiTier.HIGH, capability.tier)

        val hyMt3 = OnDeviceAiCapabilityEvaluator.evaluateTranslation(
            capability,
            OnDeviceTranslationModelCatalog.specFor(OnDeviceTranslationModelId.HY_MT3_1_8B_2BIT),
        )
        assertEquals(ModelSuitability.COMPATIBLE, hyMt3.suitability)
        assertFalse(hyMt3.insufficientStorage)

        val qwen3 = OnDeviceAiCapabilityEvaluator.evaluateAsr(
            capability,
            OnDeviceAsrModelCatalog.specFor(OnDeviceAsrModelId.QWEN3_ASR_0_6B_INT8),
        )
        assertEquals(ModelSuitability.COMPATIBLE, qwen3.suitability)
    }

    @Test
    fun `uncertified flagship with MPC 0 and 12GB dotprod still gets HIGH tier`() {
        val capability = capability(
            mediaPerformanceClass = 0,
            totalRamMb = 12_288L,
            hasDotProd = true,
        )
        assertEquals(OnDeviceAiTier.HIGH, capability.tier)
    }

    @Test
    fun `8GB device without dotprod gets STANDARD tier and marks Hy-MT3 HEAVY`() {
        val capability = capability(
            mediaPerformanceClass = 0,
            totalRamMb = 8_192L,
            hasDotProd = false,
        )
        assertEquals(OnDeviceAiTier.STANDARD, capability.tier)

        val parakeet = OnDeviceAiCapabilityEvaluator.evaluateAsr(
            capability,
            OnDeviceAsrModelCatalog.specFor(OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8),
        )
        assertEquals(ModelSuitability.COMPATIBLE, parakeet.suitability)

        val hyMt3 = OnDeviceAiCapabilityEvaluator.evaluateTranslation(
            capability,
            OnDeviceTranslationModelCatalog.specFor(OnDeviceTranslationModelId.HY_MT3_1_8B_2BIT),
        )
        assertEquals(ModelSuitability.HEAVY, hyMt3.suitability)
    }

    @Test
    fun `low ram or under 6GB device gets CONSTRAINED tier and rejects Qwen3`() {
        val capability = capability(
            mediaPerformanceClass = 0,
            totalRamMb = 4_096L,
            isLowRamDevice = true,
            hasDotProd = false,
        )
        assertEquals(OnDeviceAiTier.CONSTRAINED, capability.tier)

        val parakeet = OnDeviceAiCapabilityEvaluator.evaluateAsr(
            capability,
            OnDeviceAsrModelCatalog.specFor(OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8),
        )
        assertEquals(ModelSuitability.HEAVY, parakeet.suitability)

        val qwen3 = OnDeviceAiCapabilityEvaluator.evaluateAsr(
            capability,
            OnDeviceAsrModelCatalog.specFor(OnDeviceAsrModelId.QWEN3_ASR_0_6B_INT8),
        )
        assertEquals(ModelSuitability.UNSUPPORTED, qwen3.suitability)

        val hyMt3 = OnDeviceAiCapabilityEvaluator.evaluateTranslation(
            capability,
            OnDeviceTranslationModelCatalog.specFor(OnDeviceTranslationModelId.HY_MT3_1_8B_2BIT),
        )
        assertEquals(ModelSuitability.UNSUPPORTED, hyMt3.suitability)
    }

    @Test
    fun `non arm64 device is UNSUPPORTED for all models`() {
        val capability = capability(isArm64 = false, totalRamMb = 16_384L, hasDotProd = true)
        assertEquals(OnDeviceAiTier.UNSUPPORTED, capability.tier)
        assertEquals(
            ModelSuitability.UNSUPPORTED,
            OnDeviceAiCapabilityEvaluator.evaluateAsr(
                capability,
                OnDeviceAsrModelCatalog.specFor(OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8),
            ).suitability,
        )
        assertEquals(
            ModelSuitability.UNSUPPORTED,
            OnDeviceAiCapabilityEvaluator.evaluateTranslation(
                capability,
                OnDeviceTranslationModelCatalog.specFor(OnDeviceTranslationModelId.HY_MT3_1_8B_2BIT),
            ).suitability,
        )
    }

    @Test
    fun `insufficient storage is flagged when available space is below required`() {
        val capability = capability(availableStorageMb = 300L)
        val compat = OnDeviceAiCapabilityEvaluator.evaluateAsr(
            capability,
            OnDeviceAsrModelCatalog.specFor(OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8),
        )
        assertTrue(compat.insufficientStorage)
        assertTrue(compat.requiredStorageMb > 300)
    }

    private fun capability(
        isArm64: Boolean = true,
        totalRamMb: Long = 12_288L,
        availableRamMb: Long = 6_144L,
        isLowRamDevice: Boolean = false,
        availableStorageMb: Long = 20_480L,
        mediaPerformanceClass: Int = 34,
        hasDotProd: Boolean = true,
        cpuCores: Int = 8,
    ): OnDeviceAiCapability {
        val tier = OnDeviceAiCapabilityEvaluator.classifyTier(
            isArm64 = isArm64,
            totalRamMb = totalRamMb,
            isLowRamDevice = isLowRamDevice,
            mediaPerformanceClass = mediaPerformanceClass,
            hasDotProd = hasDotProd,
        )
        return OnDeviceAiCapability(
            isArm64 = isArm64,
            totalRamMb = totalRamMb,
            availableRamMb = availableRamMb,
            isLowRamDevice = isLowRamDevice,
            availableStorageMb = availableStorageMb,
            mediaPerformanceClass = mediaPerformanceClass,
            hasDotProd = hasDotProd,
            cpuCores = cpuCores,
            tier = tier,
        )
    }
}
