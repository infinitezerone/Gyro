package dev.gyro.engine.video

import android.content.Context
import android.content.ContextWrapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ShaderManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var baseDir: File
    private lateinit var testContext: Context

    @Before
    fun setUp() {
        baseDir = tempFolder.newFolder("app_files")
        testContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = baseDir
        }
    }

    @Test
    fun testListCustomShaders_returnsSortedGlslFilesOnly() {
        val manager = ShaderManager(testContext, baseDir)
        val customDir = File(baseDir, ShaderManager.CUSTOM_DIR).apply { mkdirs() }

        File(customDir, "sharp.glsl").writeText("// Sharp")
        File(customDir, "film_grain.glsl").writeText("// Film grain")
        File(customDir, "readme.txt").writeText("ignore me")

        val listed = manager.listCustomShaders()
        assertEquals(listOf("film_grain.glsl", "sharp.glsl"), listed.map { it.name })
    }

    @Test
    fun testDeleteCustomShader_deletesInternalShaderOnly() {
        val manager = ShaderManager(testContext, baseDir)
        val customDir = File(baseDir, ShaderManager.CUSTOM_DIR).apply { mkdirs() }

        val shader1 = File(customDir, "to_delete.glsl").apply { writeText("// Delete me") }
        assertTrue(shader1.exists())

        val deleted = manager.deleteCustomShader(shader1)
        assertTrue(deleted)
        assertFalse(shader1.exists())

        // File outside custom dir cannot be deleted via deleteCustomShader
        val outsideFile = File(baseDir, "outside.glsl").apply { writeText("// Outside") }
        val deletedOutside = manager.deleteCustomShader(outsideFile)
        assertFalse(deletedOutside)
        assertTrue(outsideFile.exists())
    }
}
