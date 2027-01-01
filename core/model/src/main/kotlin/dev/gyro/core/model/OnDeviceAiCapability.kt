package dev.gyro.core.model

/**
 * Device compute tier for on-device offline AI subtitles.
 * Combines the official Android `MEDIA_PERFORMANCE_CLASS` with measured hardware signals (ABI, memory, CPU `dotprod`).
 */
enum class OnDeviceAiTier {
    UNSUPPORTED,
    CONSTRAINED,
    STANDARD,
    HIGH,
}

/** Per-device suitability assessment result for one on-device model. */
enum class ModelSuitability {
    COMPATIBLE,
    HEAVY,
    UNSUPPORTED,
}

/** Device on-device AI capability detection snapshot. */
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

/** Per-device suitability and storage precheck result for one model. */
data class ModelCompatibility(
    val suitability: ModelSuitability,
    val insufficientStorage: Boolean,
    val requiredStorageMb: Int,
)

/** Pure Kotlin evaluator for on-device AI device tier and model suitability. */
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
            else -> when (capability.tier) {
                OnDeviceAiTier.HIGH, OnDeviceAiTier.STANDARD -> ModelSuitability.COMPATIBLE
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
            OnDeviceAiTier.HIGH -> ModelSuitability.COMPATIBLE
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
}
