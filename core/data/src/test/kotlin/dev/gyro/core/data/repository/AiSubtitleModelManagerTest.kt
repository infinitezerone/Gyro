package dev.gyro.core.data.repository

import dev.gyro.core.model.OnDeviceAsrModelId
import dev.gyro.core.model.OnDeviceModelInstallState
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AiSubtitleModelManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun extractTarBz2_extractsNestedFilesAndRejectsPathTraversal() {
        val root = tempFolder.newFolder("models")
        val manager = DefaultAiSubtitleModelManager(root, OkHttpClient(), Dispatchers.IO)

        val validArchive = File(tempFolder.root, "valid.tar.bz2")
        writeTarBz2(
            validArchive,
            listOf(
                "nested_dir/model.int8.onnx" to byteArrayOf(1, 2, 3, 4),
                "nested_dir/tokens.txt" to "a 0\nb 1\n".toByteArray(),
            ),
        )
        val destDir = File(root, "extract_ok").apply { mkdirs() }
        manager.extractTarBz2(validArchive, destDir)
        assertTrue(File(destDir, "nested_dir/model.int8.onnx").isFile)
        assertTrue(File(destDir, "nested_dir/tokens.txt").isFile)

        val evilArchive = File(tempFolder.root, "evil.tar.bz2")
        writeTarBz2(evilArchive, listOf("../../escape.txt" to "pwn".toByteArray()))
        val evilDest = File(root, "extract_evil").apply { mkdirs() }
        val result = runCatching { manager.extractTarBz2(evilArchive, evilDest) }
        assertTrue(result.exceptionOrNull() is IOException)
    }

    @Test
    fun measureUsage_deleteModel_andClearAll_manageDiskFootprint() = runBlocking {
        val root = tempFolder.newFolder("models_usage")
        val modelDir = File(root, OnDeviceAsrModelId.SENSE_VOICE_SMALL_INT8.name.lowercase()).apply { mkdirs() }
        File(modelDir, "model.int8.onnx").writeBytes(ByteArray(1_024))
        File(modelDir, "tokens.txt").writeText("tok")

        val manager = DefaultAiSubtitleModelManager(root, OkHttpClient(), Dispatchers.IO)
        assertNotNull(manager.resolveInstalledModelDir(OnDeviceAsrModelId.SENSE_VOICE_SMALL_INT8))
        assertTrue(
            manager.modelStates.value[OnDeviceAsrModelId.SENSE_VOICE_SMALL_INT8] is OnDeviceModelInstallState.Installed,
        )

        val (bytes, count) = manager.measureUsage()
        assertTrue(bytes >= 1_027L)
        assertEquals(1, count)

        val freed = manager.deleteModel(OnDeviceAsrModelId.SENSE_VOICE_SMALL_INT8)
        assertTrue(freed >= 1_027L)
        assertNull(manager.resolveInstalledModelDir(OnDeviceAsrModelId.SENSE_VOICE_SMALL_INT8))

        File(root, "silero_vad_v5.onnx").writeBytes(ByteArray(120_000))
        val cleared = manager.clearAll()
        assertEquals(120_000L, cleared)
        assertNull(manager.resolveSileroVadFile())
    }

    private fun writeTarBz2(outFile: File, entries: List<Pair<String, ByteArray>>) {
        FileOutputStream(outFile).use { fos ->
            BZip2CompressorOutputStream(fos).use { bzOut ->
                TarArchiveOutputStream(bzOut).use { tarOut ->
                    for ((name, bytes) in entries) {
                        val entry = TarArchiveEntry(name)
                        entry.size = bytes.size.toLong()
                        tarOut.putArchiveEntry(entry)
                        tarOut.write(bytes)
                        tarOut.closeArchiveEntry()
                    }
                }
            }
        }
    }
}
