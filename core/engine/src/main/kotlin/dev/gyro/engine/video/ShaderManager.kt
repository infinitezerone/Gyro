package dev.gyro.engine.video

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dev.gyro.core.model.CUSTOM_SHADERS_DIR_NAME
import dev.gyro.engine.trace.EngineLog
import java.io.File
import java.io.IOException

/**
 * Manages caching and storage of SAF-imported custom GLSL shaders.
 */
class ShaderManager(
    private val context: Context? = null,
    private val baseDir: File = runCatching { context?.filesDir }.getOrNull()
        ?: File(System.getProperty("java.io.tmpdir"), "gyro_shaders")
) {

    companion object {
        private const val TAG = "ShaderManager"
        const val CUSTOM_DIR = CUSTOM_SHADERS_DIR_NAME
    }

    private val customDir: File by lazy {
        File(baseDir, CUSTOM_DIR).apply { mkdirs() }
    }

    /**
     * Caches a user-selected SAF custom shader into `filesDir/shaders/custom/`.
     * Sanitizes file name against directory traversal.
     */
    fun importCustomShader(uri: Uri): Result<File> = runCatching {
        val ctx = context ?: throw IOException("Context is required to import custom shader from URI: $uri")
        val displayName = queryDisplayName(ctx, uri) ?: "custom_${System.currentTimeMillis()}.glsl"
        val safeName = sanitizeFileName(displayName)
        val targetFile = File(customDir, safeName)

        val resolver = ctx.contentResolver
        val bytesCopied = resolver.openInputStream(uri)?.use { input ->
            targetFile.outputStream().use { output ->
                input.copyTo(output)
            }
        } ?: throw IOException("Failed to open input stream for URI: $uri")

        if (bytesCopied == 0L || !targetFile.exists()) {
            targetFile.delete()
            throw IOException("Imported shader file is empty: $safeName")
        }

        EngineLog.i(TAG, "Imported custom shader to ${targetFile.absolutePath} ($bytesCopied bytes)")
        targetFile
    }

    /**
     * Lists all imported custom shaders, sorted deterministically by name.
     */
    fun listCustomShaders(): List<File> {
        if (!customDir.exists()) return emptyList()
        return customDir.listFiles { file ->
            file.isFile && file.extension.equals("glsl", ignoreCase = true)
        }?.sortedBy { it.name.lowercase() } ?: emptyList()
    }

    /**
     * Deletes a cached custom shader file.
     */
    fun deleteCustomShader(file: File): Boolean {
        return if (file.parentFile?.canonicalPath == customDir.canonicalPath) {
            file.delete()
        } else false
    }

    private fun queryDisplayName(ctx: Context, uri: Uri): String? {
        return runCatching {
            ctx.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull() ?: uri.lastPathSegment
    }

    private fun sanitizeFileName(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        val clean = base.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return if (clean.endsWith(".glsl", ignoreCase = true)) clean else "$clean.glsl"
    }
}
