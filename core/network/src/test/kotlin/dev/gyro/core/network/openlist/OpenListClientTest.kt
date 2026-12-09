package dev.gyro.core.network.openlist

import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceType
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenListClientTest {

    private fun sourceFor(
        server: MockWebServer,
        username: String = "admin",
        password: String = "secret",
        isAnonymous: Boolean = false,
        basePath: String = "",
    ) = RemoteSource(
        id = "ol-1",
        type = RemoteSourceType.OPENLIST,
        name = "OpenList",
        host = server.hostName,
        port = server.port,
        username = username,
        password = password,
        isAnonymous = isAnonymous,
        params = RemoteSourceParams.OpenList(basePath = basePath),
    )

    @Test
    fun `list logs in once, caches token, and parses thumb and metadata`() {
        MockWebServer().use { server ->
            val loginCalls = AtomicInteger(0)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/auth/login" -> {
                        loginCalls.incrementAndGet()
                        MockResponse().setBody("""{"code":200,"message":"success","data":{"token":"jwt-1"}}""")
                    }
                    "/api/fs/list" -> {
                        if (request.getHeader("Authorization") != "jwt-1") {
                            MockResponse().setBody("""{"code":401,"message":"unauthorized","data":null}""")
                        } else {
                            MockResponse().setBody(
                                """
                                {
                                  "code": 200,
                                  "message": "success",
                                  "data": {
                                    "content": [
                                      {"name": "Anime", "size": 0, "is_dir": true, "modified": "2026-01-01T00:00:00Z", "thumb": ""},
                                      {"name": "ep1.mkv", "size": 1048576, "is_dir": false, "modified": "2026-01-02T00:00:00Z", "thumb": "https://img.example.com/ep1.jpg"},
                                      {"name": "ep2.mkv", "size": 2048, "is_dir": false, "modified": "", "thumb": "/p/thumb/ep2.jpg"}
                                    ]
                                  }
                                }
                                """.trimIndent()
                            )
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            server.start()

            val client = OpenListClient(OkHttpClient())
            val source = sourceFor(server)

            val first = client.list(source, "")
            val second = client.list(source, "")

            assertEquals(1, loginCalls.get())
            assertEquals(3, first.size)
            assertEquals(first, second)

            assertEquals("Anime", first[0].name)
            assertEquals("/Anime", first[0].path)
            assertEquals(true, first[0].isDirectory)
            assertNull(first[0].thumbnailUrl)

            assertEquals("ep1.mkv", first[1].name)
            assertEquals(1048576L, first[1].sizeBytes)
            assertEquals("https://img.example.com/ep1.jpg", first[1].thumbnailUrl)

            assertEquals("http://${server.hostName}:${server.port}/p/thumb/ep2.jpg", first[2].thumbnailUrl)
        }
    }

    @Test
    fun `listPage sends a one-based page and per_page limit and reads total`() {
        MockWebServer().use { server ->
            var lastListBody = ""
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/auth/login" ->
                        MockResponse().setBody("""{"code":200,"message":"success","data":{"token":"jwt-1"}}""")

                    "/api/fs/list" -> {
                        lastListBody = request.body.readUtf8()
                        MockResponse().setBody(
                            """
                            {
                              "code": 200,
                              "message": "success",
                              "data": {
                                "content": [
                                  {"name": "ep1.mkv", "size": 1, "is_dir": false, "modified": "", "thumb": ""}
                                ],
                                "total": 250
                              }
                            }
                            """.trimIndent()
                        )
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }
            server.start()

            val client = OpenListClient(OkHttpClient())

            val page = client.listPage(sourceFor(server), "", offset = 100, limit = 100)

            assertEquals(250, page.total)
            assertEquals(1, page.entries.size)
            assertTrue(lastListBody, lastListBody.contains("\"page\":2"))
            assertTrue(lastListBody, lastListBody.contains("\"per_page\":100"))
        }
    }

    @Test
    fun `expired token returning code 401 triggers re-login once and succeeds`() {
        MockWebServer().use { server ->
            val loginCalls = AtomicInteger(0)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/auth/login" -> {
                        val n = loginCalls.incrementAndGet()
                        MockResponse().setBody("""{"code":200,"message":"ok","data":{"token":"jwt-$n"}}""")
                    }
                    "/api/fs/list" -> {
                        if (request.getHeader("Authorization") == "jwt-2") {
                            MockResponse().setBody("""{"code":200,"message":"ok","data":{"content":[]}}""")
                        } else {
                            MockResponse().setBody("""{"code":401,"message":"token expired","data":null}""")
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            server.start()

            val client = OpenListClient(OkHttpClient())
            val entries = client.list(sourceFor(server), "")

            assertEquals(emptyList<Any>(), entries)
            assertEquals(2, loginCalls.get())
        }
    }

    @Test
    fun `anonymous mode skips login and getFile falls back to signed download url when raw_url is blank`() {
        MockWebServer().use { server ->
            val loginCalls = AtomicInteger(0)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/auth/login" -> {
                        loginCalls.incrementAndGet()
                        MockResponse().setResponseCode(500)
                    }
                    "/api/fs/get" -> MockResponse().setBody(
                        """
                        {
                          "code": 200,
                          "message": "ok",
                          "data": {
                            "raw_url": "",
                            "sign": "abc+123"
                          }
                        }
                        """.trimIndent()
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
            server.start()

            val client = OpenListClient(OkHttpClient())
            val source = sourceFor(server, isAnonymous = true, basePath = "/Movies")
            val info = client.getFile(source, "/My Video.mkv")

            assertEquals(0, loginCalls.get())
            assertEquals(
                "http://${server.hostName}:${server.port}/d/Movies/My%20Video.mkv?sign=abc%2B123",
                info.url,
            )
        }
    }

    @Test
    fun `getFile returns raw_url and parsed headers`() {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/fs/get" -> MockResponse().setBody(
                        """
                        {
                          "code": 200,
                          "message": "ok",
                          "data": {
                            "raw_url": "https://cdn.example.com/video.mkv?t=1",
                            "header": {
                              "User-Agent": "pan.baidu.com",
                              "Referer": ["https://pan.example.com/"]
                            }
                          }
                        }
                        """.trimIndent()
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
            server.start()

            val client = OpenListClient(OkHttpClient())
            val info = client.getFile(sourceFor(server, isAnonymous = true), "/video.mkv")

            assertEquals("https://cdn.example.com/video.mkv?t=1", info.url)
            assertEquals(
                mapOf("User-Agent" to "pan.baidu.com", "Referer" to "https://pan.example.com/"),
                info.headers,
            )
        }
    }
}
