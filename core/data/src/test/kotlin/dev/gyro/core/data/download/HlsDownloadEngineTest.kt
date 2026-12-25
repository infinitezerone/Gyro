package dev.gyro.core.data.download

import dev.gyro.core.model.HlsProbeResult
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HlsDownloadEngineTest {

    private lateinit var server: MockWebServer
    private lateinit var tempDir: File
    private lateinit var engine: HlsDownloadEngine

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        tempDir = Files.createTempDirectory("hls-engine-test").toFile()
        engine = HlsDownloadEngine(OkHttpClient.Builder().build(), Dispatchers.IO)
    }

    @After
    fun tearDown() {
        server.shutdown()
        tempDir.deleteRecursively()
    }

    @Test
    fun `merges pure ts segments cleans temp dir and forwards headers`() = runBlocking {
        val seg0 = ByteArray(188) { 0x47 }
        val seg1 = ByteArray(188) { (it % 127).toByte() }
        val seenHeaders = CopyOnWriteArrayList<String?>()

        val manifest = """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXTINF:4.0,
            seg0.ts
            #EXTINF:4.0,
            seg1.ts
            #EXT-X-ENDLIST
        """.trimIndent()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seenHeaders += request.getHeader("X-Custom-Token")
                return when (request.path) {
                    "/vod/index.m3u8" -> MockResponse().setBody(manifest)
                    "/vod/seg0.ts" -> MockResponse().setBody(Buffer().write(seg0))
                    "/vod/seg1.ts" -> MockResponse().setBody(Buffer().write(seg1))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val progressEvents = mutableListOf<HlsDownloadProgress>()
        val outcome = engine.download(
            taskDir = tempDir,
            playlistUrl = server.url("/vod/index.m3u8").toString(),
            displayName = "Episode 1",
            headers = mapOf("X-Custom-Token" to "secret-123"),
            onProgress = { progressEvents += it },
        )

        assertEquals("Episode 1.ts", outcome.finalFile.name)
        assertTrue(outcome.finalFile.isFile)
        assertArrayEquals(seg0 + seg1, outcome.finalFile.readBytes())
        assertEquals((seg0.size + seg1.size).toLong(), outcome.totalBytes)
        assertFalse(File(tempDir, HlsDownloadEngine.HLS_DIR).exists())
        assertTrue(seenHeaders.isNotEmpty() && seenHeaders.all { it == "secret-123" })
        assertEquals(2, progressEvents.last().completedSegments)
    }

    @Test
    fun `decrypts aes-128 segments with explicit and implicit sequence iv`() = runBlocking {
        val key = ByteArray(16) { (it + 1).toByte() }
        val explicitIv = ByteArray(16) { (0x10 + it).toByte() }
        val explicitIvHex = "0x" + explicitIv.joinToString("") { "%02x".format(it) }
        val seq11Iv = ByteBuffer.allocate(16).putLong(8, 11L).array()

        val plain0 = "segment-zero-payload-for-aes-test".toByteArray()
        val plain1 = "segment-one-payload-implicit-iv".toByteArray()
        val enc0 = encryptAes128Cbc(plain0, key, explicitIv)
        val enc1 = encryptAes128Cbc(plain1, key, seq11Iv)

        val manifest = """
            #EXTM3U
            #EXT-X-TARGETDURATION:5
            #EXT-X-MEDIA-SEQUENCE:10
            #EXT-X-KEY:METHOD=AES-128,URI="enc.key",IV=$explicitIvHex
            #EXTINF:5.0,
            seg0.ts
            #EXT-X-KEY:METHOD=AES-128,URI="enc.key"
            #EXTINF:5.0,
            seg1.ts
            #EXT-X-ENDLIST
        """.trimIndent()

        var keyFetches = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/enc/list.m3u8" -> MockResponse().setBody(manifest)
                "/enc/enc.key" -> {
                    keyFetches++
                    MockResponse().setBody(Buffer().write(key))
                }
                "/enc/seg0.ts" -> MockResponse().setBody(Buffer().write(enc0))
                "/enc/seg1.ts" -> MockResponse().setBody(Buffer().write(enc1))
                else -> MockResponse().setResponseCode(404)
            }
        }

        val outcome = engine.download(
            taskDir = tempDir,
            playlistUrl = server.url("/enc/list.m3u8").toString(),
            displayName = "Encrypted.m3u8",
            headers = emptyMap(),
        )

        assertEquals("Encrypted.ts", outcome.finalFile.name)
        assertArrayEquals(plain0 + plain1, outcome.finalFile.readBytes())
        assertEquals(1, keyFetches)
    }

    @Test
    fun `resumes by skipping already completed segment files`() = runBlocking {
        val seg0 = "already-downloaded".toByteArray()
        val seg1 = "freshly-downloaded".toByteArray()
        val hlsDir = File(tempDir, HlsDownloadEngine.HLS_DIR).apply { mkdirs() }
        File(hlsDir, "v_00000.seg").writeBytes(seg0)

        val requestedPaths = CopyOnWriteArrayList<String>()
        val manifest = """
            #EXTM3U
            #EXT-X-TARGETDURATION:3
            #EXTINF:3.0,
            seg0.ts
            #EXTINF:3.0,
            seg1.ts
            #EXT-X-ENDLIST
        """.trimIndent()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestedPaths += request.path.orEmpty()
                return when (request.path) {
                    "/resume/list.m3u8" -> MockResponse().setBody(manifest)
                    "/resume/seg0.ts" -> MockResponse().setBody(Buffer().write(ByteArray(1)))
                    "/resume/seg1.ts" -> MockResponse().setBody(Buffer().write(seg1))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val outcome = engine.download(
            taskDir = tempDir,
            playlistUrl = server.url("/resume/list.m3u8").toString(),
            displayName = "ResumeDemo",
            headers = emptyMap(),
        )

        assertFalse(requestedPaths.contains("/resume/seg0.ts"))
        assertTrue(requestedPaths.contains("/resume/seg1.ts"))
        assertArrayEquals(seg0 + seg1, outcome.finalFile.readBytes())
    }

    @Test
    fun `writes local rewritten index manifest for fmp4 with separate audio track`() = runBlocking {
        val initVideo = byteArrayOf(0, 1, 2, 3)
        val segVideo = byteArrayOf(4, 5, 6, 7)
        val initAudio = byteArrayOf(8, 9)
        val segAudio = byteArrayOf(10, 11)

        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Main",LANGUAGE="en",DEFAULT=YES,URI="audio.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=4000000,RESOLUTION=1920x1080,FRAME-RATE=30.0,AUDIO="aud"
            1080p.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1500000,RESOLUTION=1280x720,AUDIO="aud"
            720p.m3u8
        """.trimIndent()
        val media720 = """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-TARGETDURATION:4
            #EXT-X-MAP:URI="v_init.mp4"
            #EXTINF:4.0,
            v0.m4s
            #EXT-X-ENDLIST
        """.trimIndent()
        val mediaAudio = """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-TARGETDURATION:4
            #EXT-X-MAP:URI="a_init.mp4"
            #EXTINF:4.0,
            a0.m4s
            #EXT-X-ENDLIST
        """.trimIndent()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/fmp4/master.m3u8" -> MockResponse().setBody(master)
                "/fmp4/720p.m3u8" -> MockResponse().setBody(media720)
                "/fmp4/audio.m3u8" -> MockResponse().setBody(mediaAudio)
                "/fmp4/v_init.mp4" -> MockResponse().setBody(Buffer().write(initVideo))
                "/fmp4/v0.m4s" -> MockResponse().setBody(Buffer().write(segVideo))
                "/fmp4/a_init.mp4" -> MockResponse().setBody(Buffer().write(initAudio))
                "/fmp4/a0.m4s" -> MockResponse().setBody(Buffer().write(segAudio))
                else -> MockResponse().setResponseCode(404)
            }
        }

        val variant720Url = server.url("/fmp4/720p.m3u8").toString()
        engine.saveSelectedVariant(tempDir, variant720Url)

        val outcome = engine.download(
            taskDir = tempDir,
            playlistUrl = server.url("/fmp4/master.m3u8").toString(),
            displayName = "Movie",
            headers = emptyMap(),
        )

        assertEquals("index.m3u8", outcome.finalFile.name)
        val indexContent = outcome.finalFile.readText()
        assertTrue(indexContent.contains("audio.m3u8"))
        assertTrue(indexContent.contains("video.m3u8"))
        assertTrue(indexContent.contains("RESOLUTION=1280x720"))

        val videoContent = File(tempDir, "video.m3u8").readText()
        assertTrue(videoContent.contains("#EXT-X-MAP:URI=\"hls/vmap_000.mp4\""))
        assertTrue(videoContent.contains("hls/v_00000.seg"))
        assertTrue(videoContent.contains("#EXT-X-ENDLIST"))

        assertArrayEquals(initVideo, File(tempDir, "hls/vmap_000.mp4").readBytes())
        assertArrayEquals(segVideo, File(tempDir, "hls/v_00000.seg").readBytes())
        assertArrayEquals(initAudio, File(tempDir, "hls/amap_000.mp4").readBytes())
        assertArrayEquals(segAudio, File(tempDir, "hls/a_00000.seg").readBytes())
    }

    @Test
    fun `probe distinguishes master live and unsupported encryption`() = runBlocking {
        val liveManifest = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4.0,\nseg.ts"
        val drmManifest = """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://key"
            #EXTINF:4.0,
            seg.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val masterManifest = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            360p.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=4000000,RESOLUTION=1920x1080
            1080p.m3u8
        """.trimIndent()
        val vodManifest = "#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXTINF:10.0,\nseg.ts\n#EXT-X-ENDLIST"

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/live.m3u8" -> MockResponse().setBody(liveManifest)
                "/drm.m3u8" -> MockResponse().setBody(drmManifest)
                "/master.m3u8" -> MockResponse().setBody(masterManifest)
                "/1080p.m3u8" -> MockResponse().setBody(vodManifest)
                else -> MockResponse().setResponseCode(404)
            }
        }

        assertEquals(HlsProbeResult.LiveNotSupported, engine.probe(server.url("/live.m3u8").toString()))

        val drm = engine.probe(server.url("/drm.m3u8").toString())
        assertEquals(HlsProbeResult.UnsupportedEncryption("SAMPLE-AES"), drm)

        val master = engine.probe(server.url("/master.m3u8").toString()) as HlsProbeResult.ReadyMaster
        assertEquals(2, master.variants.size)
        assertEquals(1080, master.variants[0].variant.height)
        assertEquals(5_000_000L, master.variants[0].estimatedBytes)
        assertEquals(360, master.variants[1].variant.height)
        assertEquals(1_000_000L, master.variants[1].estimatedBytes)
    }

    private fun encryptAes128Cbc(plain: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(plain)
    }
}
