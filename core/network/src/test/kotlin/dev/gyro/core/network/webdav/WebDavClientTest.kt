package dev.gyro.core.network.webdav

import dev.gyro.core.model.RemoteError
import dev.gyro.core.model.RemoteOperationException
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
}
