package dev.gyro.core.network.cast

import dev.gyro.core.model.CastDevice
import dev.gyro.core.model.CastMediaTarget
import dev.gyro.core.model.CastTransportState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DlnaControlClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: DlnaControlClient
    private lateinit var device: CastDevice

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = DlnaControlClient(OkHttpClient(), Dispatchers.IO)
        device = CastDevice(
            id = "uuid:tv-1",
            name = "Test TV",
            host = server.hostName,
            locationUrl = server.url("/descr.xml").toString(),
            avTransportControlUrl = server.url("/upnp/av").toString(),
            renderingControlUrl = server.url("/upnp/rc").toString(),
            connectionManagerControlUrl = server.url("/upnp/cm").toString(),
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `setMediaAndPlay retries without metadata when renderer rejects DIDL with 500`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("Fault"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("<SetAVTransportURIResponse/>"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("<PlayResponse/>"))

        client.setMediaAndPlay(
            device = device,
            target = CastMediaTarget(
                url = "http://192.168.1.10:9000/abc/movie.mp4",
                mimeType = "video/mp4",
                title = "Movie",
                isProxied = true,
            ),
        )

        val first = server.takeRequest()
        assertTrue(first.getHeader("SOAPACTION")?.contains("SetAVTransportURI") == true)
        assertTrue(first.body.readUtf8().contains("DIDL-Lite"))

        val retry = server.takeRequest()
        assertTrue(retry.getHeader("SOAPACTION")?.contains("SetAVTransportURI") == true)
        assertTrue(retry.body.readUtf8().contains("<CurrentURIMetaData></CurrentURIMetaData>"))

        val playReq = server.takeRequest()
        assertTrue(playReq.getHeader("SOAPACTION")?.contains("Play") == true)
    }

    @Test
    fun `transport and rendering control actions dispatch proper SOAP actions and parse responses`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                "<Envelope><Body><GetPositionInfoResponse>" +
                    "<TrackDuration>01:00:00</TrackDuration><RelTime>00:10:00</RelTime>" +
                    "</GetPositionInfoResponse></Body></Envelope>"
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                "<Envelope><Body><GetTransportInfoResponse>" +
                    "<CurrentTransportState>PLAYING</CurrentTransportState>" +
                    "</GetTransportInfoResponse></Body></Envelope>"
            )
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("<SeekResponse/>"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("<SetVolumeResponse/>"))

        val pos = client.getPositionInfo(device)
        assertEquals(600_000L, pos.positionMs)
        assertEquals(3_600_000L, pos.durationMs)

        assertEquals(CastTransportState.PLAYING, client.getTransportInfo(device))

        client.seek(device, 95_000L)
        client.setVolume(device, 42)

        assertEquals("\"urn:schemas-upnp-org:service:AVTransport:1#GetPositionInfo\"", server.takeRequest().getHeader("SOAPACTION"))
        assertEquals("\"urn:schemas-upnp-org:service:AVTransport:1#GetTransportInfo\"", server.takeRequest().getHeader("SOAPACTION"))

        val seekReq = server.takeRequest()
        assertEquals("\"urn:schemas-upnp-org:service:AVTransport:1#Seek\"", seekReq.getHeader("SOAPACTION"))
        assertTrue(seekReq.body.readUtf8().contains("<Target>00:01:35</Target>"))

        val volReq = server.takeRequest()
        assertEquals("\"urn:schemas-upnp-org:service:RenderingControl:1#SetVolume\"", volReq.getHeader("SOAPACTION"))
        assertTrue(volReq.body.readUtf8().contains("<DesiredVolume>42</DesiredVolume>"))
    }

    @Test
    fun `getSinkProtocolInfo posts ConnectionManager GetProtocolInfo and parses formats`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                    <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
                      <s:Body>
                        <u:GetProtocolInfoResponse xmlns:u="urn:schemas-upnp-org:service:ConnectionManager:1">
                          <Source>http-get:*:video/mp4:*</Source>
                          <Sink>http-get:*:video/mp4:*,http-get:*:audio/mpeg:DLNA.ORG_PN=MP3</Sink>
                        </u:GetProtocolInfoResponse>
                      </s:Body>
                    </s:Envelope>
                """.trimIndent(),
            ),
        )

        val formats = client.getSinkProtocolInfo(device)

        assertEquals(listOf("video/mp4", "audio/mpeg"), formats.map { it.mimeType })
        assertEquals("DLNA.ORG_PN=MP3", formats[1].additionalInfo)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/upnp/cm", request.path)
        assertEquals(
            "\"urn:schemas-upnp-org:service:ConnectionManager:1#GetProtocolInfo\"",
            request.getHeader("SOAPACTION"),
        )
        assertTrue(request.body.readUtf8().contains("<u:GetProtocolInfo"))
    }

    @Test
    fun `getSinkProtocolInfo does not send a request when ConnectionManager is absent`() = runBlocking {
        val result = client.getSinkProtocolInfo(device.copy(connectionManagerControlUrl = null))

        assertTrue(result.isEmpty())
        assertEquals(0, server.requestCount)
    }
}
