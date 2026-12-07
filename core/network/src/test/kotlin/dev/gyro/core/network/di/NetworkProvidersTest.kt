package dev.gyro.core.network.di

import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkProvidersTest {

    @Test
    fun `base http client sets default User-Agent when omitted`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("ok"))
            val client = NetworkProviders.provideBaseHttpClient()

            val request = Request.Builder()
                .url(server.url("/ping"))
                .build()
            client.newCall(request).execute().use { resp ->
                assertEquals(200, resp.code)
            }

            val recorded = server.takeRequest()
            assertEquals("Gyro-android", recorded.getHeader("User-Agent"))
        }
    }

    @Test
    fun `base http client preserves caller-supplied User-Agent`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("ok"))
            val client = NetworkProviders.provideBaseHttpClient()

            val request = Request.Builder()
                .url(server.url("/ping"))
                .header("User-Agent", "CustomPlayer/2.0")
                .build()
            client.newCall(request).execute().use { resp ->
                assertEquals(200, resp.code)
            }

            val recorded = server.takeRequest()
            assertEquals("CustomPlayer/2.0", recorded.getHeader("User-Agent"))
        }
    }
}
