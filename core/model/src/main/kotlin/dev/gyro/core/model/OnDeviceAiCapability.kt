package dev.gyro.core.model

/**
 * 端侧离线 AI 字幕的设备算力分级。
 * 结合 Android 官方 `MEDIA_PERFORMANCE_CLASS` 与硬件实测指标（ABI、内存、CPU `dotprod`）。
 */
enum class OnDeviceAiTier {
    UNSUPPORTED,
    CONSTRAINED,
    STANDARD,
    HIGH,
}

/**
 * 单个端侧模型在当前设备上的适配度评估结果。
 */
enum class ModelSuitability {
    RECOMMENDED,
    COMPATIBLE,
    HEAVY,
    UNSUPPORTED,
}

/**
 * 设备端侧 AI 能力探测快照。
 */
data class OnDeviceAiCapability(
    val isArm64: Boolean,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val isLowRamDevice: Boolean,
    val availableStorageMb: Long,
    val mediaPerformanceClass: Int,
    val hasDotProd: Boolean,
    val cpuCores: Int,
    val tier: OnDeviceAiTier,
)

/**
 * 单个模型在当前设备上的适配度与空间预检结果。
 */
data class ModelCompatibility(
    val suitability: ModelSuitability,
    val insufficientStorage: Boolean,
    val requiredStorageMb: Int,
)

/**
 * 纯 Kotlin 端侧 AI 设备分级与模型适配度评估器。
 */
object OnDeviceAiCapabilityEvaluator {

    fun classifyTier(
        isArm64: Boolean,
        totalRamMb: Long,
        isLowRamDevice: Boolean,
        mediaPerformanceClass: Int,
        hasDotProd: Boolean,
    ): OnDeviceAiTier {
        if (!isArm64) return OnDeviceAiTier.UNSUPPORTED
        if (isLowRamDevice || totalRamMb < 6_000L) return OnDeviceAiTier.CONSTRAINED
        if (mediaPerformanceClass >= 34 || (mediaPerformanceClass == 0 && totalRamMb >= 11_000L && hasDotProd)) {
            return OnDeviceAiTier.HIGH
        }
        if (mediaPerformanceClass >= 31 || totalRamMb >= 7_500L) {
            return OnDeviceAiTier.STANDARD
        }
        return OnDeviceAiTier.CONSTRAINED
    }

    fun evaluateAsr(
        capability: OnDeviceAiCapability,
        spec: OnDeviceAsrModelSpec,
    ): ModelCompatibility {
        val requiredStorageMb = (spec.approxSizeMb * 2.2f).toInt().coerceAtLeast(spec.approxSizeMb)
        val insufficientStorage = capability.availableStorageMb in 0 until requiredStorageMb
        val suitability = when {
            capability.tier == OnDeviceAiTier.UNSUPPORTED -> ModelSuitability.UNSUPPORTED
            spec.isAutoregressive -> when (capability.tier) {
                OnDeviceAiTier.HIGH -> ModelSuitability.COMPATIBLE
                OnDeviceAiTier.STANDARD -> ModelSuitability.HEAVY
                OnDeviceAiTier.CONSTRAINED, OnDeviceAiTier.UNSUPPORTED -> ModelSuitability.UNSUPPORTED
            }
            spec.id == OnDeviceAsrModelId.SENSE_VOICE_INT8 -> ModelSuitability.RECOMMENDED
            else -> when (capability.tier) {
                OnDeviceAiTier.HIGH -> ModelSuitability.RECOMMENDED
                OnDeviceAiTier.STANDARD -> ModelSuitability.COMPATIBLE
                OnDeviceAiTier.CONSTRAINED -> ModelSuitability.HEAVY
                OnDeviceAiTier.UNSUPPORTED -> ModelSuitability.UNSUPPORTED
            }
        }
        return ModelCompatibility(
            suitability = suitability,
            insufficientStorage = insufficientStorage,
            requiredStorageMb = requiredStorageMb,
        )
    }

    fun evaluateTranslation(
        capability: OnDeviceAiCapability,
        spec: OnDeviceTranslationModelSpec,
    ): ModelCompatibility {
        val requiredStorageMb = (spec.approxSizeMb * 1.25f).toInt().coerceAtLeast(spec.approxSizeMb)
        val insufficientStorage = capability.availableStorageMb in 0 until requiredStorageMb
        val suitability = when (capability.tier) {
            OnDeviceAiTier.UNSUPPORTED -> ModelSuitability.UNSUPPORTED
            OnDeviceAiTier.HIGH -> ModelSuitability.RECOMMENDED
            OnDeviceAiTier.STANDARD -> {
                if (capability.hasDotProd && capability.totalRamMb >= spec.minRecommendedRamMb - 512) {
                    ModelSuitability.COMPATIBLE
                } else {
                    ModelSuitability.HEAVY
                }
            }
            OnDeviceAiTier.CONSTRAINED -> {
                if (capability.isLowRamDevice || capability.totalRamMb < 6_000L) {
                    ModelSuitability.UNSUPPORTED
                } else {
                    ModelSuitability.HEAVY
                }
            }
        }
        return ModelCompatibility(
            suitability = suitability,
            insufficientStorage = insufficientStorage,
            requiredStorageMb = requiredStorageMb,
        )
    }

    fun recommendAsrModel(
        capability: OnDeviceAiCapability,
        sourceLanguage: String,
    ): OnDeviceAsrModelId {
        val normalized = sourceLanguage.trim().lowercase()
        if (capability.tier == OnDeviceAiTier.HIGH || capability.tier == OnDeviceAiTier.STANDARD) {
            return when (normalized) {
                "ja" -> OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8
                "en" -> OnDeviceAsrModelId.PARAKEET_TDT_V3_INT8
                else -> OnDeviceAsrModelId.SENSE_VOICE_INT8
            }
        }
        return OnDeviceAsrModelId.SENSE_VOICE_INT8
    }
}
