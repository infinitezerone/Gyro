package dev.gyro.engine

import dev.gyro.engine.api.OnDeviceTranslationRuntime

/**
 * Hy-MT3 2bit GGUF 的 llama.cpp JNI 桥接。
 * 注意：2bit 模型使用 Q2_0C 量化，需要带 llama.cpp PR #19357 的原生库。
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
        return runWithBackgroundPriority {
            GyroLlamaNative.nativeGenerate(
                modelPath = modelPath,
                prompt = prompt,
                maxTokens = maxTokens,
                temperature = temperature,
                topP = topP,
                topK = topK,
                repeatPenalty = repeatPenalty,
            )
        }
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
        return runWithBackgroundPriority {
            GyroLlamaNative.nativeGenerateTurn(
                modelPath = modelPath,
                systemPrompt = systemPrompt,
                userTurn = userTurn,
                maxTokens = maxTokens,
                repeatPenalty = repeatPenalty,
            )
        }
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

    private inline fun <T> runWithBackgroundPriority(block: () -> T): T {
        val previous = runCatching {
            val tid = android.os.Process.myTid()
            val prev = android.os.Process.getThreadPriority(tid)
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            prev
        }.getOrNull()
        return try {
            block()
        } finally {
            if (previous != null) {
                runCatching { android.os.Process.setThreadPriority(previous) }
            }
        }
    }
}
