package dev.gyro.engine

import dev.gyro.engine.api.OnDeviceTranslationRuntime

/**
 * llama.cpp JNI bridge for the Hy-MT3 2bit GGUF model.
 * Note: the 2bit model uses Q2_0C quantization and requires a native library that includes llama.cpp PR #19357.
 */
internal object GyroLlamaNative {
    @Volatile
    private var loaded = false

    @Synchronized
    fun ensureLoaded(): Boolean {
        if (loaded) return true
        loaded = runCatching {
            System.loadLibrary("gyro_llama")
            true
        }.onFailure { error ->
            android.util.Log.w("Gyro/Llama", "Failed to load gyro_llama", error)
        }.getOrDefault(false)
        return loaded
    }

    fun isLoaded(): Boolean = ensureLoaded()

    external fun nativeGenerate(
        modelPath: String,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        repeatPenalty: Float,
    ): String

    external fun nativeGenerateTurn(
        modelPath: String,
        systemPrompt: String,
        userTurn: String,
        maxTokens: Int,
        repeatPenalty: Float,
    ): String

    external fun nativeResetSession()

    external fun nativeCancel()

    external fun nativeRelease()
}

class LlamaHyMt3Runtime : OnDeviceTranslationRuntime {
    override fun isAvailable(): Boolean = GyroLlamaNative.isLoaded()

    override fun generate(
        modelPath: String,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        repeatPenalty: Float,
    ): String {
        check(GyroLlamaNative.isLoaded()) { "gyro_llama native library is unavailable" }
        return GyroLlamaNative.nativeGenerate(
            modelPath = modelPath,
            prompt = prompt,
            maxTokens = maxTokens,
            temperature = temperature,
            topP = topP,
            topK = topK,
            repeatPenalty = repeatPenalty,
        )
    }

    override fun supportsRollingSession(): Boolean = isAvailable()

    override fun generateTurn(
        modelPath: String,
        systemPrompt: String,
        userTurn: String,
        maxTokens: Int,
        repeatPenalty: Float,
    ): String {
        check(GyroLlamaNative.isLoaded()) { "gyro_llama native library is unavailable" }
        return GyroLlamaNative.nativeGenerateTurn(
            modelPath = modelPath,
            systemPrompt = systemPrompt,
            userTurn = userTurn,
            maxTokens = maxTokens,
            repeatPenalty = repeatPenalty,
        )
    }

    override fun resetSession() {
        if (GyroLlamaNative.isLoaded()) {
            runCatching { GyroLlamaNative.nativeResetSession() }
        }
    }

    override fun cancel() {
        if (GyroLlamaNative.isLoaded()) {
            runCatching { GyroLlamaNative.nativeCancel() }
        }
    }

    override fun release() {
        if (GyroLlamaNative.isLoaded()) {
            runCatching { GyroLlamaNative.nativeRelease() }
        }
    }
}
