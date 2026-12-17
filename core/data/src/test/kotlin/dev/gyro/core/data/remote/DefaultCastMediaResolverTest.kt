package dev.gyro.core.data.remote

import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.network.cast.CastMediaServer
import dev.gyro.core.network.cast.CastServeUrls
import dev.gyro.core.network.cast.CastStreamSource
import dev.gyro.core.network.openlist.OpenListClient
import dev.gyro.core.network.openlist.OpenListRangeReader
import dev.gyro.core.network.smb.SmbBrowser
import dev.gyro.core.network.webdav.WebDavRangeReader
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DefaultCastMediaResolverTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val sourceRepository = mockk<RemoteSourceRepository>()
    private val castMediaServer = mockk<CastMediaServer>()
    private val smbBrowser = mockk<SmbBrowser>()
    private val webDavRangeReader = mockk<WebDavRangeReader>()
    private val openListClient = mockk<OpenListClient>()
    private val openListRangeReader = mockk<OpenListRangeReader>()

    private val resolver = DefaultCastMediaResolver(
        context = null,
        sourceRepository = sourceRepository,
        castMediaServer = castMediaServer,
        smbBrowser = smbBrowser,
        webDavRangeReader = webDavRangeReader,
        openListClient = openListClient,
        openListRangeReader = openListRangeReader,
        ioDispatcher = Dispatchers.IO,
        testMode = true,
    )

    @Test
    fun `plain http url casts directly without proxy while header-protected http proxies`() = runBlocking {
        val direct = resolver.resolveForCast(
            uri = "https://cdn.example.com/shows/ep01.mkv",
            title = "Episode 1",
            httpHeaders = emptyMap(),
        )
        assertFalse(direct.isProxied)
        assertEquals("https://cdn.example.com/shows/ep01.mkv", direct.url)
        assertEquals("video/x-matroska", direct.mimeType)
        assertEquals("Episode 1", direct.title)

        every {
            castMediaServer.startServingSession(match { it is CastStreamSource.ProxiedHttp }, null)
        } returns CastServeUrls(mediaUrl = "http://192.168.1.5:8000/tok/ep01.mp4")
        val proxied = resolver.resolveForCast(
            uri = "https://cdn.example.com/ep01.mp4",
            title = null,
            httpHeaders = mapOf("Referer" to "https://cdn.example.com"),
        )
        assertTrue(proxied.isProxied)
        assertEquals("http://192.168.1.5:8000/tok/ep01.mp4", proxied.url)
        verify(exactly = 1) {
            castMediaServer.startServingSession(match { it is CastStreamSource.ProxiedHttp }, null)
        }
    }

    @Test
    fun `smb, webdav, and header-protected openlist resolve via CastMediaServer`() = runBlocking {
        val smbSource = RemoteSource(
            id = "s1",
            type = RemoteSourceType.SMB,
            name = "NAS",
            host = "192.168.1.20",
            port = 445,
            params = RemoteSourceParams.Smb("video"),
        )
        val davSource = RemoteSource(
            id = "d1",
            type = RemoteSourceType.WEBDAV,
            name = "DAV",
            host = "192.168.1.21",
            port = 5005,
        )
        val openListSource = RemoteSource(
            id = "o1",
            type = RemoteSourceType.OPENLIST,
            name = "OL",
            host = "192.168.1.22",
            port = 5244,
        )

        coEvery { sourceRepository.getSource("s1") } returns smbSource
        coEvery { sourceRepository.getSource("d1") } returns davSource
        coEvery { sourceRepository.getSource("o1") } returns openListSource
        every { openListClient.getFile(openListSource, "/direct.mp4") } returns OpenListClient.OpenListFileInfo(
            url = "https://oss.example.com/direct.mp4",
            headers = emptyMap(),
        )
        every { openListClient.getFile(openListSource, "/authed.mkv") } returns OpenListClient.OpenListFileInfo(
            url = "https://oss.example.com/authed.mkv",
            headers = mapOf("User-Agent" to "PanClient"),
        )
        every { castMediaServer.startServingSession(any(), any()) } returns CastServeUrls(
            mediaUrl = "http://192.168.1.5:9001/tok/media",
        )

        val smbTarget = resolver.resolveForCast("gyrosmb://s1/anime/ep01.mkv", null, emptyMap())
        assertTrue(smbTarget.isProxied)
        assertEquals("ep01.mkv", smbTarget.title)

        val davTarget = resolver.resolveForCast("gyrodav://d1/movie.mp4", "Movie", emptyMap())
        assertTrue(davTarget.isProxied)
        assertEquals("Movie", davTarget.title)

        val olDirect = resolver.resolveForCast("gyroopenlist://o1/direct.mp4", null, emptyMap())
        assertFalse(olDirect.isProxied)
        assertEquals("https://oss.example.com/direct.mp4", olDirect.url)

        val olProxied = resolver.resolveForCast("gyroopenlist://o1/authed.mkv", null, emptyMap())
        assertTrue(olProxied.isProxied)
    }

    @Test
    fun `local file path resolves via CastMediaServer LocalFile`() = runBlocking {
        every {
            castMediaServer.startServingSession(match { it is CastStreamSource.LocalFile }, null)
        } returns CastServeUrls(mediaUrl = "http://192.168.1.5:9002/tok/demo.mp4")
        val target = resolver.resolveForCast("file:///storage/emulated/0/Movies/demo.mp4", null, emptyMap())
        assertTrue(target.isProxied)
        assertEquals("video/mp4", target.mimeType)
        assertEquals("demo.mp4", target.title)
    }

    @Test
    fun `direct http stream serves local companion subtitle when subtitlePath exists`() = runBlocking {
        val sub = tempFolder.newFile("demo.srt").apply { writeText("1\n00:00:01,000 --> 00:00:02,000\nHi\n") }
        every { castMediaServer.startServingSession(null, sub.absolutePath) } returns CastServeUrls(
            mediaUrl = null,
            subtitleUrl = "http://192.168.1.5:9003/tok/sub/demo.srt",
            subtitleMimeType = "application/x-subrip",
        )

        val target = resolver.resolveForCast(
            uri = "https://cdn.example.com/demo.mp4",
            title = "Demo",
            httpHeaders = emptyMap(),
            subtitlePath = sub.absolutePath,
        )
        assertTrue(target.isProxied)
        assertEquals("https://cdn.example.com/demo.mp4", target.url)
        assertEquals("http://192.168.1.5:9003/tok/sub/demo.srt", target.subtitleUrl)
        assertEquals("application/x-subrip", target.subtitleMimeType)
    }
}
