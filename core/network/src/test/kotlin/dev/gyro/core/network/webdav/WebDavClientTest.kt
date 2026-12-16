package dev.gyro.core.network.webdav

import dev.gyro.core.model.RemoteError
import dev.gyro.core.model.RemoteOperationException
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDavClientTest {

    @Test
    fun `parseMultistatus filters full-URL self href while keeping same-name subdirectory`() {
        val xml = """
            <D:multistatus xmlns:D="DAV:">
              <D:response>
                <D:href>https://nas.example.com:5006/dav/Anime/</D:href>
                <D:propstat>
                  <D:prop>
                    <D:resourcetype><D:collection/></D:resourcetype>
                  </D:prop>
                  <D:status>HTTP/1.1 200 OK</D:status>
                </D:propstat>
              </D:response>
              <D:response>
                <D:href>https://nas.example.com:5006/dav/Anime/Anime/</D:href>
                <D:propstat>
                  <D:prop>
                    <D:resourcetype><D:collection/></D:resourcetype>
                    <D:getlastmodified>2026-11-28T10:15:30Z</D:getlastmodified>
                  </D:prop>
                  <D:status>HTTP/1.1 200 OK</D:status>
                </D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/Anime/Episode%2001.mkv</D:href>
                <D:propstat>
                  <D:prop>
                    <D:resourcetype/>
                    <D:getcontentlength>1024</D:getcontentlength>
                    <D:getlastmodified>Sat, 28 Nov 2026 10:15:30 GMT</D:getlastmodified>
                  </D:prop>
                  <D:status>HTTP/1.1 200 OK</D:status>
                </D:propstat>
              </D:response>
            </D:multistatus>
        """.trimIndent()

        val entries = WebDavClient().parseMultistatus(xml, "/dav/Anime/")

        assertEquals(2, entries.size)
        assertEquals("Anime", entries[0].name)
        assertTrue(entries[0].isDirectory)
        assertTrue(entries[0].lastModifiedMs > 0L)
        assertEquals("Episode 01.mkv", entries[1].name)
        assertEquals(1024L, entries[1].sizeBytes)
        assertEquals(entries[0].lastModifiedMs, entries[1].lastModifiedMs)
    }

    @Test
    fun `list maps HTTP 401 and 404 into typed RemoteOperationException`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(MockResponse().setResponseCode(404))
            server.start()

            val davClient = WebDavClient()
            val okHttp = OkHttpClient()

            val authErr = runCatching { davClient.list(okHttp, server.url("/dav/")) }.exceptionOrNull()
            assertTrue(authErr is RemoteOperationException)
            assertEquals(RemoteError.AuthFailed, (authErr as RemoteOperationException).error)

            val notFoundErr = runCatching { davClient.list(okHttp, server.url("/dav/")) }.exceptionOrNull()
            assertTrue(notFoundErr is RemoteOperationException)
            assertEquals(RemoteError.NotFound, (notFoundErr as RemoteOperationException).error)
        }
    }

    @Test
    fun `parseMultistatus handles 404 propstat before 200 propstat`() {
        val xml = """
            <D:multistatus xmlns:D="DAV:">
              <D:response>
                <D:href>/dav/Anime/</D:href>
                <D:propstat>
                  <D:prop><D:getcontentlength/></D:prop>
                  <D:status>HTTP/1.1 404 Not Found</D:status>
                </D:propstat>
                <D:propstat>
                  <D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop>
                  <D:status>HTTP/1.1 200 OK</D:status>
                </D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/Anime/SubDir/</D:href>
                <D:propstat>
                  <D:prop><D:getcontentlength/></D:prop>
                  <D:status>HTTP/1.1 404 Not Found</D:status>
                </D:propstat>
                <D:propstat>
                  <D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop>
                  <D:status>HTTP/1.1 200 OK</D:status>
                </D:propstat>
              </D:response>
            </D:multistatus>
        """.trimIndent()

        val entries = WebDavClient().parseMultistatus(xml, "/dav/Anime/")
        assertEquals(1, entries.size)
        assertEquals("SubDir", entries[0].name)
        assertTrue(entries[0].isDirectory)
    }

    @Test
    fun `list strips self entry after HTTP redirect`() {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(301)
                    .addHeader("Location", "/webdav/dav/")
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(207)
                    .setBody(
                        """
                        <D:multistatus xmlns:D="DAV:">
                          <D:response>
                            <D:href>/webdav/dav/</D:href>
                            <D:propstat>
                              <D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop>
                              <D:status>HTTP/1.1 200 OK</D:status>
                            </D:propstat>
                          </D:response>
                          <D:response>
                            <D:href>/webdav/dav/video.mkv</D:href>
                            <D:propstat>
                              <D:prop><D:resourcetype/><D:getcontentlength>512</D:getcontentlength></D:prop>
                              <D:status>HTTP/1.1 200 OK</D:status>
                            </D:propstat>
                          </D:response>
                        </D:multistatus>
                        """.trimIndent()
                    )
            )
            server.start()

            val entries = WebDavClient().list(OkHttpClient(), server.url("/dav/"))
            assertEquals(1, entries.size)
            assertEquals("video.mkv", entries[0].name)
        }
    }

    @Test
    fun `ensureDirectory creates missing nested collections and skips existing ones`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(207).setBody("<D:multistatus xmlns:D=\"DAV:\"/>"))
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setResponseCode(201))
            server.start()

            val davClient = WebDavClient()
            val okHttp = OkHttpClient()
            davClient.ensureDirectory(
                client = okHttp,
                host = server.hostName,
                port = server.port,
                useTls = false,
                basePath = "/dav",
                subPath = "GyroBackups/Sub",
            )

            val r1 = server.takeRequest()
            val r2 = server.takeRequest()
            val r3 = server.takeRequest()
            assertEquals("PROPFIND", r1.method)
            assertEquals("/dav/GyroBackups", r1.path)
            assertEquals("PROPFIND", r2.method)
            assertEquals("/dav/GyroBackups/Sub", r2.path)
            assertEquals("MKCOL", r3.method)
            assertEquals("/dav/GyroBackups/Sub", r3.path)
        }
    }

    @Test
    fun `put and get roundtrip binary backup payload and respect maxBytes`() {
        MockWebServer().use { server ->
            val payload = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2, 3)
            server.enqueue(MockResponse().setResponseCode(201))
            server.enqueue(MockResponse().setResponseCode(200).setBody(okio.Buffer().write(payload)))
            server.enqueue(MockResponse().setResponseCode(200).setBody(okio.Buffer().write(ByteArray(32))))
            server.start()

            val davClient = WebDavClient()
            val okHttp = OkHttpClient()
            val url = server.url("/dav/GyroBackups/backup.gyrobackup")

            davClient.put(okHttp, url, payload)
            val putReq = server.takeRequest()
            assertEquals("PUT", putReq.method)
            assertArrayEquals(payload, putReq.body.readByteArray())

            val downloaded = davClient.get(okHttp, url)
            assertArrayEquals(payload, downloaded)

            val tooLarge = runCatching { davClient.get(okHttp, url, maxBytes = 8L) }.exceptionOrNull()
            assertTrue(tooLarge is RemoteOperationException)
        }
    }
}
