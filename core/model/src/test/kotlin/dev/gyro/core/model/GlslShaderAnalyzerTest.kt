package dev.gyro.core.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GlslShaderAnalyzerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun rgbAndOutputStages_doNotRequireCopyBack() {
        assertFalse(GlslShaderAnalyzer.requiresCopyBack("//!HOOK MAIN\n//!BIND HOOKED"))
        assertFalse(GlslShaderAnalyzer.requiresCopyBack("//!HOOK POSTKERNEL\n//!BIND HOOKED"))
        assertFalse(GlslShaderAnalyzer.requiresCopyBack("//!HOOK OUTPUT\n//!BIND HOOKED"))
        assertFalse(GlslShaderAnalyzer.requiresCopyBack("//!HOOK SCALED\n//!BIND HOOKED"))
        assertFalse(GlslShaderAnalyzer.requiresCopyBack("// empty shader"))
    }

    @Test
    fun planarYuvStages_requireCopyBack() {
        assertTrue(GlslShaderAnalyzer.requiresCopyBack("//!HOOK LUMA\n//!BIND HOOKED"))
        assertTrue(GlslShaderAnalyzer.requiresCopyBack("//!HOOK CHROMA\n//!BIND HOOKED"))
        assertTrue(GlslShaderAnalyzer.requiresCopyBack("//!HOOK NATIVE\n//!BIND HOOKED"))
        assertTrue(GlslShaderAnalyzer.requiresCopyBack("//!HOOK ALPHA\n//!BIND HOOKED"))
        assertTrue(GlslShaderAnalyzer.requiresCopyBack("  //!hook luma  "))
        assertTrue(GlslShaderAnalyzer.requiresCopyBack("//!HOOK MAIN LUMA"))
    }

    @Test
    fun fileAnalysis_handlesExistingAndMissingFilesSafely() {
        val mainFile = tempFolder.newFile("cas.glsl").apply {
            writeText("//!HOOK MAIN\n//!BIND HOOKED\nvec4 hook() { return HOOKED_tex(HOOKED_pos); }")
        }
        val anime4kFile = tempFolder.newFile("Anime4K_Upscale_CNN_x2_M.glsl").apply {
            writeText("//!DESC Anime4K\n//!HOOK MAIN\n//!HOOK LUMA\n//!BIND HOOKED")
        }
        val missingFile = File(tempFolder.root, "missing.glsl")

        assertFalse(GlslShaderAnalyzer.requiresCopyBack(mainFile))
        assertTrue(GlslShaderAnalyzer.requiresCopyBack(anime4kFile))
        assertFalse(GlslShaderAnalyzer.requiresCopyBack(missingFile))
    }
}
