package dev.gyro.engine

import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.engine.state.PlaybackStore
import dev.gyro.engine.video.ShaderController
import dev.gyro.engine.video.ShaderManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GyroPlayerEngineShaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var filesDir: File
    private lateinit var testContext: Context
    private lateinit var fakeBridge: FakeMpvNativeBridge
    private lateinit var shaderManager: ShaderManager
    private lateinit var engine: GyroPlayerEngine

    @Before
    fun setUp() {
        filesDir = tempFolder.newFolder("engine_shaders")
        testContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = filesDir
        }
        fakeBridge = FakeMpvNativeBridge()
        shaderManager = ShaderManager(testContext, filesDir)

        engine = GyroPlayerEngine(
            context = testContext,
            bridge = fakeBridge,
            shaders = ShaderController(fakeBridge, shaderManager)
        )
        engine.warmUp()
    }

    @Test
    fun testSetShaders_chainsMultiplePathsAndDetectsHookRequirements() {
        val shader1 = tempFolder.newFile("01_clamp.glsl").apply {
            writeText("//!HOOK MAIN\n//!BIND HOOKED")
        }
        val shader2 = tempFolder.newFile("02_anime4k.glsl").apply {
            writeText("//!HOOK LUMA\n//!BIND HOOKED")
        }

        engine.shaders.setShaders(listOf(shader1.absolutePath, shader2.absolutePath))

        val expectedJoined = "${shader1.absolutePath}${File.pathSeparator}${shader2.absolutePath}"
        assertTrue(fakeBridge.commands.contains(listOf("change-list", "glsl-shaders", "set", expectedJoined)))

        val state = engine.shaders.shaderState.value
        assertTrue(state.isActive)
        assertTrue(state.requiresCopyBack)
        assertEquals(listOf(shader1.absolutePath, shader2.absolutePath), state.activePaths)
        assertEquals("01_clamp +1", state.summaryLabel)
    }

    @Test
    fun testToggleShader_appendsAndRemovesPreservingOrder() {
        val shader1 = tempFolder.newFile("01_cas.glsl").apply {
            writeText("//!HOOK MAIN\n//!BIND HOOKED")
        }
        val shader2 = tempFolder.newFile("02_denoise.glsl").apply {
            writeText("//!HOOK LUMA\n//!BIND HOOKED")
        }

        engine.shaders.toggleShader(shader1.absolutePath)
        assertEquals(listOf(shader1.absolutePath), engine.shaders.shaderState.value.activePaths)
        assertFalse(engine.shaders.shaderState.value.requiresCopyBack)

        engine.shaders.toggleShader(shader2.absolutePath)
        assertEquals(listOf(shader1.absolutePath, shader2.absolutePath), engine.shaders.shaderState.value.activePaths)
        assertTrue(engine.shaders.shaderState.value.requiresCopyBack)

        engine.shaders.toggleShader(shader2.absolutePath)
        assertEquals(listOf(shader1.absolutePath), engine.shaders.shaderState.value.activePaths)
        assertFalse(engine.shaders.shaderState.value.requiresCopyBack)

        engine.shaders.toggleShader(shader1.absolutePath)
        assertFalse(engine.shaders.shaderState.value.isActive)
        assertEquals(listOf("change-list", "glsl-shaders", "clr", ""), fakeBridge.commands.last())
    }

    @Test
    fun testRelease_resetsShaders() {
        val shader1 = tempFolder.newFile("custom_release.glsl").apply {
            writeText("//!HOOK MAIN\n//!BIND HOOKED")
        }
        engine.shaders.setShaders(listOf(shader1.absolutePath))
        assertTrue(engine.shaders.shaderState.value.isActive)

        engine.release()
        assertFalse(engine.shaders.shaderState.value.isActive)
        assertTrue(engine.shaders.shaderState.value.activePaths.isEmpty())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun testMainThreadDispatch_guardsAgainstClearRace() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val mainLooper = mockk<Looper> {
            every { thread } returns Thread.currentThread()
        }
        val localBridge = FakeMpvNativeBridge()
        val controller = ShaderController(
            bridge = localBridge,
            shaderManager = shaderManager,
            store = PlaybackStore(),
            ioDispatcher = dispatcher,
            scopeProvider = { testScope }
        )

        mockkStatic(Looper::class)
        try {
            every { Looper.getMainLooper() } returns mainLooper

            val customFile = tempFolder.newFile("main_thread_custom.glsl").apply {
                writeText("//!HOOK MAIN\n//!BIND HOOKED")
            }

            // 1. Dispatches off main thread and applies cleanly
            controller.setShaders(listOf(customFile.absolutePath))
            assertTrue(localBridge.commands.isEmpty())

            testScope.advanceUntilIdle()
            assertEquals(listOf(customFile.absolutePath), controller.shaderState.value.activePaths)
            assertTrue(localBridge.commands.contains(listOf("change-list", "glsl-shaders", "set", customFile.absolutePath)))

            // 2. Interrupted by clearShaders() must drop stale command
            localBridge.commands.clear()
            controller.setShaders(listOf(customFile.absolutePath))
            controller.clearShaders()
            testScope.advanceUntilIdle()

            assertFalse(controller.shaderState.value.isActive)
            assertFalse(localBridge.commands.any { it.contains("set") })
            assertEquals(listOf("change-list", "glsl-shaders", "clr", ""), localBridge.commands.last())
        } finally {
            unmockkStatic(Looper::class)
        }
    }

    @Test
    fun testOnEngineInitialized_restoresActiveShadersOnWarmUp() {
        val shader1 = tempFolder.newFile("01_restore.glsl").apply {
            writeText("//!HOOK MAIN\n//!BIND HOOKED")
        }
        engine.shaders.setShaders(listOf(shader1.absolutePath))
        fakeBridge.commands.clear()

        engine.shaders.onEngineInitialized(dev.gyro.core.model.UserSettings(), emptyMap())

        assertTrue(
            fakeBridge.commands.contains(
                listOf("change-list", "glsl-shaders", "set", shader1.absolutePath)
            )
        )
    }
}
