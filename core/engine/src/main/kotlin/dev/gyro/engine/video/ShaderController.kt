package dev.gyro.engine.video

import android.net.Uri
import android.os.Looper
import dev.gyro.core.model.GlslShaderAnalyzer
import dev.gyro.core.model.GlslShaderEntry
import dev.gyro.core.model.GlslShaderState
import dev.gyro.core.model.UserSettings
import dev.gyro.engine.EngineSubsystem
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.api.extension.ShaderExtension
import dev.gyro.engine.state.PlaybackStore
import dev.gyro.engine.trace.EngineLog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Controller responsible for custom GLSL post-processing shaders (supports multi-pass chaining).
 */
class ShaderController(
    private val bridge: MpvNativeBridge,
    private val shaderManager: ShaderManager = ShaderManager(),
    private val store: PlaybackStore = PlaybackStore(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val scopeProvider: () -> CoroutineScope = { CoroutineScope(SupervisorJob() + ioDispatcher) },
) : EngineSubsystem, ShaderExtension {
    companion object {
        private const val TAG = "ShaderController"
    }

    private val _shaderState = store.property({ it.shaderState }) { s, v -> s.copy(shaderState = v) }
    override val shaderState: StateFlow<GlslShaderState> = _shaderState.asStateFlow()

    private val applyLock = Any()
    private val shaderGeneration = AtomicLong(0L)

    @Volatile
    private var pendingShaderJob: Job? = null

    @Volatile
    private var boundScopeProvider: (() -> CoroutineScope)? = null

    internal fun bindScopeProvider(provider: () -> CoroutineScope) {
        boundScopeProvider = provider
    }

    private fun resolveScope(): CoroutineScope = (boundScopeProvider ?: scopeProvider).invoke()

    private fun isOffMainThread(): Boolean =
        runCatching { Looper.getMainLooper()?.thread !== Thread.currentThread() }.getOrDefault(true)

    override fun reset() {
        clearShaders()
    }

    override fun onEngineInitialized(settings: UserSettings, userOptions: Map<String, String>) {
        restoreActiveShader()
    }

    fun restoreActiveShader() {
        val activePaths = _shaderState.value.activePaths
        if (activePaths.isNotEmpty()) {
            bridge.command(arrayOf("change-list", "glsl-shaders", "set", activePaths.joinToString(File.pathSeparator)))
        }
    }

    override fun setShaders(paths: List<String>) {
        val normalized = paths.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (normalized.isEmpty()) {
            clearShaders()
            return
        }

        if (isOffMainThread()) {
            val entries = resolveExistingEntries(normalized)
            synchronized(applyLock) {
                shaderGeneration.incrementAndGet()
                pendingShaderJob?.cancel()
                pendingShaderJob = null
                applyEntriesLocked(entries)
            }
            return
        }

        val gen: Long
        synchronized(applyLock) {
            gen = shaderGeneration.incrementAndGet()
            pendingShaderJob?.cancel()
            pendingShaderJob = null
        }

        val job = resolveScope().launch(ioDispatcher) {
            val entries = resolveExistingEntries(normalized)
            if (!isActive || shaderGeneration.get() != gen) return@launch
            synchronized(applyLock) {
                if (!isActive || shaderGeneration.get() != gen) return@launch
                applyEntriesLocked(entries)
            }
        }
        synchronized(applyLock) {
            if (shaderGeneration.get() == gen) {
                pendingShaderJob = job
            } else {
                job.cancel()
            }
        }
    }

    override fun toggleShader(path: String) {
        val current = _shaderState.value.activePaths
        val updated = if (path in current) {
            current.filterNot { it == path }
        } else {
            current + path
        }
        setShaders(updated)
    }

    override fun clearShaders() {
        synchronized(applyLock) {
            shaderGeneration.incrementAndGet()
            pendingShaderJob?.cancel()
            pendingShaderJob = null
            bridge.command(arrayOf("change-list", "glsl-shaders", "clr", ""))
            _shaderState.value = GlslShaderState()
        }
        EngineLog.i(TAG, "Cleared glsl-shaders")
    }

    override suspend fun importCustomShaders(uris: List<Uri>): List<File> =
        withContext(ioDispatcher) {
            if (uris.isEmpty()) return@withContext emptyList()
            val imported = uris.mapNotNull { uri ->
                shaderManager.importCustomShader(uri).getOrNull()
            }
            if (imported.isNotEmpty()) {
                val mergedPaths = (_shaderState.value.activePaths + imported.map { it.absolutePath }).distinct()
                setShaders(mergedPaths)
            }
            imported
        }

    override suspend fun deleteCustomShader(file: File): Boolean =
        withContext(ioDispatcher) {
            val currentPaths = _shaderState.value.activePaths
            if (file.absolutePath in currentPaths) {
                setShaders(currentPaths.filterNot { it == file.absolutePath })
            }
            shaderManager.deleteCustomShader(file)
        }

    override fun getCustomShaders(): List<File> = shaderManager.listCustomShaders()

    override suspend fun listCustomShaders(): List<File> =
        withContext(ioDispatcher) { shaderManager.listCustomShaders() }

    override suspend fun shaderRequiresCopyBack(file: File): Boolean =
        withContext(ioDispatcher) { GlslShaderAnalyzer.requiresCopyBack(file) }

    private fun resolveExistingEntries(paths: List<String>): List<GlslShaderEntry> =
        paths.mapNotNull { path ->
            val file = File(path)
            if (!file.exists()) {
                EngineLog.w(TAG, "Custom shader file missing, skipping: $path")
                null
            } else {
                GlslShaderEntry(
                    path = file.absolutePath,
                    displayName = file.nameWithoutExtension,
                    requiresCopyBack = GlslShaderAnalyzer.requiresCopyBack(file),
                )
            }
        }

    private fun applyEntriesLocked(entries: List<GlslShaderEntry>) {
        if (entries.isEmpty()) {
            bridge.command(arrayOf("change-list", "glsl-shaders", "clr", ""))
            _shaderState.value = GlslShaderState()
            return
        }
        val joined = entries.joinToString(File.pathSeparator) { it.path }
        bridge.command(arrayOf("change-list", "glsl-shaders", "set", joined))
        _shaderState.value = GlslShaderState(activeShaders = entries)
        EngineLog.i(TAG, "Applied ${entries.size} GLSL shader(s): $joined")
    }
}
