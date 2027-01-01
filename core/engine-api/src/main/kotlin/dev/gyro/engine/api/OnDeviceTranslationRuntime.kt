package dev.gyro.engine.api

/**
 * On-device translation runtime contract (currently implemented by the built-in llama.cpp + Hy-MT3 2bit GGUF).
 * Implementations load/reuse models and free memory on demand; callers only care about prompt -> text output.
 */
interface OnDeviceTranslationRuntime {
    fun isAvailable(): Boolean = true

    fun generate(
        modelPath: String,
        prompt: String,
        maxTokens: Int = 256,
        temperature: Float = 0.7f,
        topP: Float = 0.6f,
        topK: Int = 20,
        repeatPenalty: Float = 1.05f,
    ): String

    fun supportsRollingSession(): Boolean = false

    fun generateTurn(
        modelPath: String,
        systemPrompt: String,
        userTurn: String,
        maxTokens: Int = 256,
        repeatPenalty: Float = 1.05f,
    ): String = generate(
        modelPath = modelPath,
        prompt = systemPrompt + userTurn,
        maxTokens = maxTokens,
        repeatPenalty = repeatPenalty,
    )

    fun resetSession() = Unit

    fun cancel()

    fun release()
}
