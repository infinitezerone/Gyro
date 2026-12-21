package dev.gyro.engine.api

/**
 * 端侧翻译运行时契约（当前由内置 llama.cpp + Hy-MT3 2bit GGUF 实现）。
 * 实现负责按需加载/复用模型与释放内存，调用方只关心 prompt -> 文本输出。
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
