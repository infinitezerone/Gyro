package dev.gyro.core.network.cast

import dev.gyro.core.model.CastTransportState
import dev.gyro.core.model.DlnaProtocolInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaXmlParserTest {

    @Test
    fun `parseSsdpLocation extracts location for MediaRenderer and ignores unrelated packets`() {
        val ssdpResponse = """
            HTTP/1.1 200 OK
            CACHE-CONTROL: max-age=1800
            LOCATION: http://192.168.1.50:49152/description.xml
            SERVER: Linux/4.9 UPnP/1.0 Cling/2.0
            ST: urn:schemas-upnp-org:device:MediaRenderer:1
            USN: uuid:tv-1234::urn:schemas-upnp-org:device:MediaRenderer:1
        """.trimIndent()
        assertEquals(
            "http://192.168.1.50:49152/description.xml",
            DlnaXmlParser.parseSsdpLocation(ssdpResponse),
        )

        val gatewayPacket = """
            HTTP/1.1 200 OK
            LOCATION: http://192.168.1.1:1900/igd.xml
            ST: urn:schemas-upnp-org:device:InternetGatewayDevice:1
        """.trimIndent()
        assertNull(DlnaXmlParser.parseSsdpLocation(gatewayPacket))
    }

    @Test
    fun `parseDeviceDescription resolves relative control URLs and extracts device metadata`() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <root xmlns="urn:schemas-upnp-org:device-1-0">
              <specVersion><major>1</major><minor>0</minor></specVersion>
              <device>
                <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
                <friendlyName>Living Room TV</friendlyName>
                <manufacturer>Sony</manufacturer>
                <modelName>BRAVIA XR</modelName>
                <UDN>uuid:bravia-001</UDN>
                <serviceList>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                    <serviceId>urn:upnp-org:serviceId:AVTransport</serviceId>
                    <controlURL>/upnp/control/AVTransport1</controlURL>
                  </service>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
                    <serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId>
                    <controlURL>control/RenderingControl1</controlURL>
                  </service>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:ConnectionManager:1</serviceType>
                    <serviceId>urn:upnp-org:serviceId:ConnectionManager</serviceId>
                    <controlURL>/upnp/control/ConnectionManager1</controlURL>
                  </service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()

        val device = DlnaXmlParser.parseDeviceDescription(
            xml = xml,
            locationUrl = "http://192.168.1.88:52235/dmr/descr.xml",
        )
        assertNotNull(device)
        assertEquals("uuid:bravia-001", device?.id)
        assertEquals("Living Room TV", device?.name)
        assertEquals("192.168.1.88", device?.host)
        assertEquals("Sony", device?.manufacturer)
        assertEquals("BRAVIA XR", device?.modelName)
        assertEquals("http://192.168.1.88:52235/upnp/control/AVTransport1", device?.avTransportControlUrl)
        assertEquals("http://192.168.1.88:52235/dmr/control/RenderingControl1", device?.renderingControlUrl)
        assertEquals("http://192.168.1.88:52235/upnp/control/ConnectionManager1", device?.connectionManagerControlUrl)
    }

    @Test
    fun `parseDeviceDescription returns null when AVTransport service is absent`() {
        val mediaServerXml = """
            <root xmlns="urn:schemas-upnp-org:device-1-0">
              <device>
                <deviceType>urn:schemas-upnp-org:device:MediaServer:1</deviceType>
                <friendlyName>NAS Server</friendlyName>
                <UDN>uuid:nas-1</UDN>
                <serviceList>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:ContentDirectory:1</serviceType>
                    <controlURL>/ctl/ContentDir</controlURL>
                  </service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()

        assertNull(
            DlnaXmlParser.parseDeviceDescription(mediaServerXml, "http://192.168.1.2:8200/rootDesc.xml"),
        )
    }

    @Test
    fun `SOAP builders escape XML characters and format timestamps`() {
        val soap = DlnaXmlParser.buildSetAvTransportUriSoap(
            mediaUrl = "http://192.168.1.10:8080/tok/A & B <1>.mkv",
            title = "Episode \"01\" & <Test>",
            mimeType = "video/x-matroska",
            subtitleUrl = "http://192.168.1.10:8080/tok/sub/ep01.srt",
            subtitleMimeType = "application/x-subrip",
        )
        assertTrue(soap.contains("A &amp; B &lt;1&gt;.mkv"))
        assertTrue(soap.contains("&amp;quot;01&amp;quot;"))
        assertTrue(soap.contains("CaptionInfoEx"))
        assertTrue(soap.contains("ep01.srt"))
        assertFalse(soap.contains("Episode \"01\""))

        assertEquals("01:05:09", DlnaXmlParser.formatDlnaTime(3_909_400L))
        assertEquals(3_909_500L, DlnaXmlParser.parseDlnaTimeMs("01:05:09.5"))
        assertEquals(0L, DlnaXmlParser.parseDlnaTimeMs("NOT_IMPLEMENTED"))
    }

    @Test
    fun `SOAP response parsers extract position, transport state, volume, and mute`() {
        val positionXml = """
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
              <s:Body>
                <u:GetPositionInfoResponse xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                  <TrackDuration>00:42:10</TrackDuration>
                  <RelTime>00:12:34</RelTime>
                </u:GetPositionInfoResponse>
              </s:Body>
            </s:Envelope>
        """.trimIndent()
        val pos = DlnaXmlParser.parsePositionInfo(positionXml)
        assertEquals(754_000L, pos.positionMs)
        assertEquals(2_530_000L, pos.durationMs)

        val transportXml = """
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
              <s:Body>
                <u:GetTransportInfoResponse xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                  <CurrentTransportState>PAUSED_PLAYBACK</CurrentTransportState>
                </u:GetTransportInfoResponse>
              </s:Body>
            </s:Envelope>
        """.trimIndent()
        assertEquals(CastTransportState.PAUSED, DlnaXmlParser.parseTransportState(transportXml))

        val volXml = """
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
              <s:Body>
                <u:GetVolumeResponse xmlns:u="urn:schemas-upnp-org:service:RenderingControl:1">
                  <CurrentVolume>35</CurrentVolume>
                </u:GetVolumeResponse>
              </s:Body>
            </s:Envelope>
        """.trimIndent()
        assertEquals(35, DlnaXmlParser.parseVolume(volXml))

        val muteXml = """
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
              <s:Body>
                <u:GetMuteResponse xmlns:u="urn:schemas-upnp-org:service:RenderingControl:1">
                  <CurrentMute>1</CurrentMute>
                </u:GetMuteResponse>
              </s:Body>
            </s:Envelope>
        """.trimIndent()
        assertEquals(true, DlnaXmlParser.parseMute(muteXml))
    }

    @Test
    fun `parseSinkProtocolInfo reads sink formats and ignores malformed or duplicate entries`() {
        val xml = """
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
              <s:Body>
                <u:GetProtocolInfoResponse xmlns:u="urn:schemas-upnp-org:service:ConnectionManager:1">
                  <SourceProtocolInfo>http-get:*:text/plain:*</SourceProtocolInfo>
                  <SinkProtocolInfo>
                    http-get:*:video/mp4:*,
                    "http-get:*:video/x-matroska:DLNA.ORG_PN=MATROSKA;DLNA.ORG_OP=01",
                    http-get:*:audio/mpeg:DLNA.ORG_PN=MP3,
                    http-get:*:video/mp4:*,
                    malformed,
                    ,
                    http-get:*:video/webm
                  </SinkProtocolInfo>
                </u:GetProtocolInfoResponse>
              </s:Body>
            </s:Envelope>
        """.trimIndent()

        val info = DlnaXmlParser.parseSinkProtocolInfo(xml)

        assertEquals(
            listOf("video/mp4", "video/x-matroska", "audio/mpeg", "video/webm"),
            info.map { it.mimeType },
        )
        assertEquals(
            DlnaProtocolInfo(
                protocol = "http-get",
                network = "*",
                contentFormat = "video/x-matroska",
                additionalInfo = "DLNA.ORG_PN=MATROSKA;DLNA.ORG_OP=01",
            ),
            info[1],
        )
    }

    @Test
    fun `parseSinkProtocolInfo reads the standard ConnectionManager Sink output argument`() {
        val xml = """
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
              <s:Body>
                <u:GetProtocolInfoResponse xmlns:u="urn:schemas-upnp-org:service:ConnectionManager:1">
                  <Source>http-get:*:video/mp4:*</Source>
                  <Sink>http-get:*:video/mp4:*,http-get:*:audio/mpeg:DLNA.ORG_PN=MP3</Sink>
                </u:GetProtocolInfoResponse>
              </s:Body>
            </s:Envelope>
        """.trimIndent()

        val info = DlnaXmlParser.parseSinkProtocolInfo(xml)

        assertEquals(listOf("video/mp4", "audio/mpeg"), info.map { it.mimeType })
        assertEquals("DLNA.ORG_PN=MP3", info[1].additionalInfo)
    }

    @Test
    fun `parseSinkProtocolInfo tolerates absent or broken XML without inventing capabilities`() {
        assertTrue(DlnaXmlParser.parseSinkProtocolInfo("<broken").isEmpty())
        assertTrue(
            DlnaXmlParser.parseSinkProtocolInfo(
                "<GetProtocolInfoResponse><SinkProtocolInfo></SinkProtocolInfo></GetProtocolInfoResponse>",
            ).isEmpty(),
        )
    }

    @Test
    fun `GetProtocolInfo SOAP uses ConnectionManager service action and no arguments`() {
        val soap = DlnaXmlParser.buildGetProtocolInfoSoap()

        assertTrue(soap.contains("<u:GetProtocolInfo"))
        assertTrue(soap.contains(DlnaXmlParser.CONNECTION_MANAGER_SERVICE))
    }
}
