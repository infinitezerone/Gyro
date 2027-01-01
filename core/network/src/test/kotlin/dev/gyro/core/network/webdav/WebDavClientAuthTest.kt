package dev.gyro.core.network.webdav

import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceType
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WebDAV client auth wiring test:
 * - Preemptive Basic interceptor: passes on the first attempt when the server accepts Basic, with no retry;
 * - Digest fallback: when the server rejects Basic and sends a Digest challenge, the authenticator retries per RFC2617.
 */
class WebDavClientAuthTest {

    private fun client(): OkHttpClient {
        val factory = WebDavClientFactory(OkHttpClient())
        return factory.create(
            RemoteSource(
                id = "test",
                type = RemoteSourceType.WEBDAV,
                name = "test",
                host = "localhost",
                port = 0,
                username = "user",
                password = "pass",
            )
        )
    }

    @Test
    fun `server accepting basic passes on the preemptive header without retry`() {
        MockWebServer().use { server ->
            val expected = Credentials.basic("user", "pass")
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (request.getHeader("Authorization") == expected) {
                        MockResponse().setResponseCode(200).setBody("ok")
                    } else {
                        MockResponse().setResponseCode(401)
                    }
            }
            server.start()

            val response = client().newCall(Request.Builder().url(server.url("/dav/")).build()).execute()

            assertEquals(200, response.code)
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun `digest challenge falls back from basic to digest authorization`() {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val auth = request.getHeader("Authorization")
                    return if (auth?.startsWith("Digest ") == true) {
                        MockResponse().setResponseCode(200).setBody("ok")
                    } else {
                        MockResponse().setResponseCode(401)
                            .setHeader(
                                "WWW-Authenticate",
                                "Digest realm=\"test\", nonce=\"abc123\", qop=\"auth\"",
                            )
                    }
                }
            }
            server.start()

            val response = client().newCall(Request.Builder().url(server.url("/dav/")).build()).execute()

            assertEquals(200, response.code)
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun `anonymous client sends no authorization header and still connects`() {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (request.getHeader("Authorization") == null) {
                        MockResponse().setResponseCode(200).setBody("ok")
                    } else {
                        MockResponse().setResponseCode(401)
                    }
            }
            server.start()

            val anonymous = WebDavClientFactory(OkHttpClient()).create(
                RemoteSource(
                    id = "test",
                    type = RemoteSourceType.WEBDAV,
                    name = "test",
                    host = "localhost",
                    port = 0,
                    username = "",
                    password = "",
                )
            )
            val response = anonymous.newCall(Request.Builder().url(server.url("/dav/")).build()).execute()

            assertEquals(200, response.code)
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun `custom User-Agent header overrides base client header and clients are cached`() {
        MockWebServer().use { server ->
            var userAgents: List<String> = emptyList()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    userAgents = request.headers.values("User-Agent")
                    return MockResponse().setResponseCode(200).setBody("ok")
                }
            }
            server.start()

            val base = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    chain.proceed(chain.request().newBuilder().header("User-Agent", "Gyro-android").build())
                }
                .build()
            val factory = WebDavClientFactory(base)
            val source = RemoteSource(
                id = "test",
                type = RemoteSourceType.WEBDAV,
                name = "test",
                host = "localhost",
                port = 0,
                params = RemoteSourceParams.WebDav(customHeaders = "User-Agent: CustomUA/2.0"),
            )

            val firstClient = factory.create(source)
            val secondClient = factory.create(source.copy(name = "renamed"))
            assertTrue(firstClient === secondClient)

            firstClient.newCall(Request.Builder().url(server.url("/dav/")).build()).execute()
            assertEquals(listOf("CustomUA/2.0"), userAgents)
        }
    }
}
