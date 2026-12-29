package dev.gyro.core.data.repository

import dev.gyro.core.model.OnDeviceAsrModelId
import dev.gyro.core.model.OnDeviceModelInstallState
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AiSubtitleModelManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var mirrorServer: MockWebServer
    private lateinit var officialServer: MockWebServer

    @Before
    fun startServers() {
        mirrorServer = MockWebServer().apply { start() }
        officialServer = MockWebServer().apply { start() }
    }

    @After
    fun stopServers() {
        mirrorServer.shutdown()
        officialServer.shutdown()
    }

    @Test
    fun resolveSileroVad_prefersCurrentModelAndIgnoresTen() {
        val root = tempFolder.newFolder("vad_models")
        val ten = File(root, "ten-vad.onnx").apply { writeBytes(ByteArray(120_000)) }
        val manager = DefaultAiSubtitleModelManager(root, OkHttpClient(), Dispatchers.IO)
        assertNull(manager.resolveSileroVadFile())
        assertEquals(false, manager.sileroVadInstalled.value)

        val legacy = File(root, "silero_vad_v5.onnx").apply { writeBytes(ByteArray(120_000)) }
        assertEquals(legacy, manager.resolveSileroVadFile())
        assertEquals(false, manager.sileroVadInstalled.value)

        val current = File(root, "silero_vad_v6_3.onnx").apply { writeBytes(ByteArray(120_000)) }
        val reloaded = DefaultAiSubtitleModelManager(root, OkHttpClient(), Dispatchers.IO)
        assertEquals(current, reloaded.resolveSileroVadFile())
        assertEquals(true, reloaded.sileroVadInstalled.value)
        assertTrue(ten.exists())
    }

    @Test
    fun removedSenseVoiceLeftoversArePurgedWhenManagerStarts() {
        val root = tempFolder.newFolder("retired_models")
        val installedDir = File(root, "sense_voice_int8").apply { mkdirs() }
        File(installedDir, "model.int8.onnx").writeBytes(ByteArray(16))
        val hfDir = File(root, "sense_voice_int8_hf").apply { mkdirs() }
        val partialArchive = File(
            root,
            "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09.tar.bz2.part",
        ).apply { writeBytes(ByteArray(8)) }

        DefaultAiSubtitleModelManager(root, OkHttpClient(), Dispatchers.IO)

        assertFalse(installedDir.exists())
        assertFalse(hfDir.exists())
        assertFalse(partialArchive.exists())
    }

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
        val modelDir = File(root, OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8.name.lowercase()).apply { mkdirs() }
        File(modelDir, "model.int8.onnx").writeBytes(ByteArray(1_024))
        File(modelDir, "tokens.txt").writeText("tok")

        val manager = DefaultAiSubtitleModelManager(root, OkHttpClient(), Dispatchers.IO)
        assertNotNull(manager.resolveInstalledModelDir(OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8))
        assertTrue(
            manager.modelStates.value[OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8] is OnDeviceModelInstallState.Installed,
        )

        val (bytes, count) = manager.measureUsage()
        assertTrue(bytes >= 1_027L)
        assertEquals(1, count)

        val freed = manager.deleteModel(OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8)
        assertTrue(freed >= 1_027L)
        assertNull(manager.resolveInstalledModelDir(OnDeviceAsrModelId.PARAKEET_TDT_JA_INT8))

        File(root, "silero_vad_v5.onnx").writeBytes(ByteArray(120_000))
        val cleared = manager.clearAll()
        assertEquals(120_000L, cleared)
        assertNull(manager.resolveSileroVadFile())
    }

    @Test
    fun translationModel_importResolveAndDelete() = runBlocking {
        val root = tempFolder.newFolder("models_translation")
        val manager = DefaultAiSubtitleModelManager(root, OkHttpClient(), Dispatchers.IO)
        val gguf = ByteArray(1_048_576 + 4)
        gguf[0] = 'G'.code.toByte()
        gguf[1] = 'G'.code.toByte()
        gguf[2] = 'U'.code.toByte()
        gguf[3] = 'F'.code.toByte()

        val imported = manager.importLocalTranslationModel(
            dev.gyro.core.model.OnDeviceTranslationModelId.HY_MT3_1_8B_2BIT,
            gguf.inputStream(),
        )
        assertTrue(imported.isSuccess)
        val installed = manager.resolveInstalledTranslationModel(
            dev.gyro.core.model.OnDeviceTranslationModelId.HY_MT3_1_8B_2BIT,
        )
        assertNotNull(installed)
        assertTrue(
            manager.translationModelStates.value[
                dev.gyro.core.model.OnDeviceTranslationModelId.HY_MT3_1_8B_2BIT
            ] is OnDeviceModelInstallState.Installed,
        )
        val (bytes, count) = manager.measureUsage()
        assertTrue(bytes >= gguf.size.toLong())
        assertEquals(1, count)

        val freed = manager.deleteTranslationModel(
            dev.gyro.core.model.OnDeviceTranslationModelId.HY_MT3_1_8B_2BIT,
        )
        assertTrue(freed >= gguf.size.toLong())
        assertNull(
            manager.resolveInstalledTranslationModel(
                dev.gyro.core.model.OnDeviceTranslationModelId.HY_MT3_1_8B_2BIT,
            ),
        )
    }

    @Test
    fun importLocalArchive_extractsAndInstallsModel() = runBlocking {
        val root = tempFolder.newFolder("models_import")
        val archive = tempFolder.newFile("parakeet-tdt-v3.tar.bz2")
        writeTarBz2(
            archive,
            listOf(
                "parakeet-tdt-v3/encoder.int8.onnx" to ByteArray(64) { 7 },
                "parakeet-tdt-v3/decoder.int8.onnx" to ByteArray(64) { 9 },
                "parakeet-tdt-v3/joiner.int8.onnx" to ByteArray(64) { 11 },
                "parakeet-tdt-v3/tokens.txt" to "tok\n".toByteArray(),
            ),
        )

        val manager = DefaultAiSubtitleModelManager(root, OkHttpClient(), Dispatchers.IO)
        val result = archive.inputStream().use { stream ->
            manager.importLocalArchive(OnDeviceAsrModelId.PARAKEET_TDT_V3_INT8, stream)
        }
        assertTrue(result.isSuccess)
        val installedDir = manager.resolveInstalledModelDir(OnDeviceAsrModelId.PARAKEET_TDT_V3_INT8)
        assertNotNull(installedDir)
        assertTrue(File(installedDir, "encoder.int8.onnx").isFile)
        assertTrue(
            manager.modelStates.value[OnDeviceAsrModelId.PARAKEET_TDT_V3_INT8] is OnDeviceModelInstallState.Installed,
        )
    }

    @Test
    fun downloadUrls_tamperedSameSizeMirrorFallsBackToOfficialWithMatchingSha256() = runBlocking {
        val expected = "official-model-bytes".repeat(1_000).toByteArray()
        val tampered = ByteArray(expected.size) { (it % 251).toByte() }
        assertEquals(expected.size, tampered.size)
        serveAlways(mirrorServer, tampered)
        serveAlways(officialServer, expected)

        val root = tempFolder.newFolder("verified_dl_fallback")
        val part = File(root, "model.onnx.part")
        val workDir = File(root, "chunks")
        val manager = DefaultAiSubtitleModelManager(root, OkHttpClient(), Dispatchers.IO)

        manager.downloadUrlsWithEngine(
            urls = listOf(mirrorServer.url("/model.onnx").toString(), officialServer.url("/model.onnx").toString()),
            workDir = workDir,
            destFile = part,
            integrity = ExpectedFileIntegrity(sha256(expected), expected.size.toLong()),
        )

        assertArrayEquals(expected, part.readBytes())
        assertEquals(2, mirrorServer.requestCount)
        assertEquals(2, officialServer.requestCount)
        assertFalse(File(workDir, ".chunks").exists())
    }

    @Test
    fun downloadUrls_unexpectedRemoteSizeRejectedBeforeStreamingAndFallsBack() = runBlocking {
        val expected = ByteArray(32_768) { 7 }
        serveAlways(mirrorServer, ByteArray(expected.size + 512) { 1 })
        serveAlways(officialServer, expected)

        val root = tempFolder.newFolder("verified_dl_size")
        val part = File(root, "model.onnx.part")
        val manager = DefaultAiSubtitleModelManager(root, OkHttpClient(), Dispatchers.IO)

        manager.downloadUrlsWithEngine(
            urls = listOf(mirrorServer.url("/model.onnx").toString(), officialServer.url("/model.onnx").toString()),
            workDir = File(root, "chunks"),
            destFile = part,
            integrity = ExpectedFileIntegrity(sha256(expected), expected.size.toLong()),
        )

        assertArrayEquals(expected, part.readBytes())
        assertEquals(1, mirrorServer.requestCount)
        assertEquals(2, officialServer.requestCount)
    }

    @Test
    fun downloadUrls_allCandidatesFailHash_throwsAndDeletesCorruptPartial() = runBlocking {
        val expected = "expected-content".repeat(500).toByteArray()
        serveAlways(mirrorServer, ByteArray(expected.size) { 0x11 })
        serveAlways(officialServer, ByteArray(expected.size) { 0x22 })

        val root = tempFolder.newFolder("verified_dl_all_bad")
        val part = File(root, "model.onnx.part")
        val manager = DefaultAiSubtitleModelManager(root, OkHttpClient(), Dispatchers.IO)

        val failure = runCatching {
            manager.downloadUrlsWithEngine(
                urls = listOf(
                    mirrorServer.url("/model.onnx").toString(),
                    officialServer.url("/model.onnx").toString(),
                ),
                workDir = File(root, "chunks"),
                destFile = part,
                integrity = ExpectedFileIntegrity(sha256(expected), expected.size.toLong()),
            )
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertTrue(failure?.message.orEmpty().contains("SHA-256 mismatch"))
        assertFalse(part.exists())
        assertEquals(2, mirrorServer.requestCount)
        assertEquals(2, officialServer.requestCount)
    }

    private fun serveAlways(server: MockWebServer, bytes: ByteArray) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = okBody(bytes)
        }
    }

    private fun okBody(bytes: ByteArray): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/octet-stream")
            .setBody(okio.Buffer().write(bytes))

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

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
