package dev.gyro.engine.api.extension

import android.net.Uri
import dev.gyro.core.model.GlslShaderState
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Extension for engines supporting real-time GLSL post-processing shaders (e.g. Anime4K).
 */
interface ShaderExtension {
    val shaderState: StateFlow<GlslShaderState>
    fun setShaders(paths: List<String>)
    fun toggleShader(path: String)
    fun clearShaders()
    fun getCustomShaders(): List<File> = emptyList()
    suspend fun listCustomShaders(): List<File> = getCustomShaders()
    suspend fun importCustomShaders(uris: List<Uri>): List<File> = emptyList()
    suspend fun deleteCustomShader(file: File): Boolean = false
    suspend fun shaderRequiresCopyBack(file: File): Boolean = false
}
